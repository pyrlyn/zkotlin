# CLR03 managed memory ABI (design and staged implementation)

This is the runtime boundary of the .NET target, tracked by #256. CLR01/02
emit real PE/CLI assemblies and use typed CLI locals for nonescaping scalars.
The JVM backend translates the linked LLVM runtime and uses Unsafe/native
addresses; copying that architecture literally into CLR would bypass managed
bounds/lifetime checks and CLR's roots. It also assumes a C allocator and
host ABI. Keep the existing native/JVM/JS/Wasm lanes unchanged.

## Chosen representation, subject to measured validation

1. **Direct nonescaping scalar storage.** Represent nonescaping entry scalar
   allocas as typed CLI locals and direct defined scalar globals as static
   fields. A scalar global's module initializer is installed before the
   Kotlin global-init routine, which runs once before main. Reject writes
   to constants, externals and unsupported initializer forms. Field identity
   is private to the generated module. The reachable-global prepass classifies
   an address-taken scalar into the logical lane rather than exposing a
   pseudo-native address to a direct field.
2. **Checked logical pointer lane.** Represent runtime memory with managed
   byte arrays rather than a host address, and retain a separate allocation
   identity and byte offset in a 64-bit handle. An allocation's payload starts
   at offset zero. Reserve handle zero for null, never reuse allocation IDs
   while a stale pointer could survive, limit array and offset sizes to the
   actual CLR array/index limits. Pointer addition preserves ID and performs
   checked signed offset arithmetic; a one-past offset is representable but
   cannot be dereferenced. Do not accept arbitrary int-to-pointer as host
   memory. Equality compares logical handles; ordering/subtraction across
   unrelated allocations needs an explicit semantics gate, not integer
   ordering of allocation IDs.
3. **Data layout.** Initially only the compiler's 64-bit little-endian
   AArch64/x86-64 layout is covered (the existing shared LLVM layout helpers
   use 8-byte pointers, scalar alignments 1/2/4/8, explicit struct padding
   and packed layouts). Validate layout/triple and overflow on aggregate
   size/offset computations. Define byte-order explicitly, independent of
   CLR host endianness. Enforce allocation-local bounds for every read/write
   of N bytes; do not permit arithmetic to cross allocation identity.
4. **Lifetime and rooting.** Each live allocation owns a managed byte array
   rooted by a managed allocation table. A free operation frees only a live
   base handle, removes its strong reference, and invalidates every stale
   handle; an interior pointer cannot free its owner. Managed references
   are never stored as unmanaged addresses. A stack region has frame
   lifetime and is reclaimed at return (including exceptional unwind once
   general EH is supported). Existing scalar direct allocas remain CLI
   locals when their address cannot escape. Pointer fields contain only
   logical handles; the table roots allocations by the modeled runtime
   lifetime, independently of managed physical relocation. Interop and
   concurrency remain separate stages, not silently emulated.
5. **Heap model.** Begin with the small allocation/free and scalar
   load/store/GEP subset, then compare per-object byte arrays with a bounded
   arena + object table. The latter must retain allocation-specific
   checks and invalidation. Measure deterministic checksums, wall time,
   allocation/GC bytes and retained memory under mixed tiny/large objects
   and churn. The current choice favors safety and testability over
   speculative speed. No claim of replacing ZGC or the C runtime until
   actual comparative evidence.
6. **Deployment.** Preserve stock CLR execution, no NativeMemory, Unsafe,
   P/Invoke or custom loader. Prefer embedded CIL helper methods if the
   metadata remains tractable; a managed package-free helper assembly is
   acceptable only with a documented, collision-safe publication and
   resolution contract and repeatable clean-directory execution. Do not
   overwrite a shared unversioned runtime sidecar or require system
   installation. Evaluate the extra artifact and startup cost explicitly.

## Validation gates

- Golden source: mutable and immutable scalar globals, side-effect order of
  initializers, zero/nonzero module definitions, all scalar widths/casts,
  recursive and direct calls. Raw LLVM: external/const/address escape
  rejection.
- Allocation: independent objects, null, one-past pointers, boundary and
  overflow, signed offsets, little-endian scalar and pointer payloads,
  packed/aligned aggregate layout, invalid free/double free, read/write
  after free, frame lifetime, exception exit/unwind semantics. Real CLR
  execution, deterministic reference oracle and metadata validation.
- Run actual frontend driver and raw IR on Linux CI and full existing
  compiler regression lanes. Keep unsupported managed-reference Kotlin
  operations fail-closed with function/IR location. CLR04 strings/arrays,
  CLR05 general exception handling, and later object graph/GC semantics
  remain separate issues. Close CLR03 only after the agreed memory
  representation is implemented, measured, verified, and merged.


## Heap prototype deployment

The first runnable heap subset uses a BCL-only managed runtime sidecar, not a native
library. The generated DLL references an assembly named `ZKotlin.Runtime.<token>`
from its private compilation directory. The runtime DLL with exactly that name
is published exclusively alongside the program and runtimeconfig; no global
runtime installation, P/Invoke, deps file, custom loader or overwrite of an
existing helper is required. Scalar-only programs still have exactly two files.
Copy the program DLL, matching runtimeconfig and its runtime sidecar together.
The private name is collision-checked by exclusive publication; a failed later
publication may retain an already-created sidecar, never remove a pathname that
could have been replaced by another process.

The implemented heap subset uses exact runtime calls `rt_alloc(i64)` and
`rt_free(ptr,i64)`; the latter verifies the allocation size. Logical handles
remain a distinct type in the CIL protocol and use Int64 metadata storage.
Checked GEP uses signed indices, explicit struct/array layout and checked
multiplication/addition before the allocation-local offset check. Scalar loads
and stores use explicit little-endian bytes; pointer memory stores contain only
logical handles. Null is distinct from undef/poison in the CLR IR reader;
pointer equality, select/phi and direct calls retain typed handles. Atomic and
volatile accesses, int-to-pointer/ptr-to-int and unrecognized externals fail
closed.

## Logical globals and relocation

A reachable prepass selects exactly one representation per global. A defined,
direct-only scalar remains a CLR scalar field. If an address is observed or
the storage is aggregate/ptr-valued, the field instead holds a rooted logical
allocation. Direct reads and accesses through aliases use that same object.
Before calling the source global initializer, the entry first allocates every
reachable logical global (so forward/cyclic references are valid), initializes
typed scalar/array/struct/byte contents and relocates global or constant GEP
pointers, then freezes constant globals. Their bytes are permanently rooted
for program lifetime; even interior aliases cannot mutate frozen storage and
heap free rejects global identities. Static print shortcuts reject literals
whose addresses are otherwise observed, avoiding stale compile-time text.
Function addresses/vtables, arbitrary pointer conversions and unsupported
initializer expressions remain fail-closed.

## Logical stack frames

A per-function prepass keeps entry-block scalar allocas in direct CLI locals
only if every use is a matching direct load/store. Aggregates, counted/nonentry
allocas or observed addresses instead allocate checked logical stack objects.
The generated method enters a managed frame before its LLVM blocks; all
normal returns save their result and leave a private CLI try/finally region.
The finally handler drops all frame roots in LIFO order, including on managed
exceptions. A returned or otherwise escaped stack handle becomes stale;
dereference fails rather than aliasing a later frame. Nested calls preserve
their caller's allocations. This private lifetime region is not general
Kotlin catch/throw/EH translation; that is CLR05.

Verified raw CLR tests include recursive/dynamic stack allocation, stale
returned pointer rejection, real PEReader metadata confirming two finally
regions, and reflection invocation that catches the actual nested exception
then independently observes zero live frame/allocation roots.

## Measured heap selection

The production implementation remains per-object managed byte arrays. A
package-free test-only bounded arena candidate uses the same logical identity,
allocation-specific bounds, zero initialization and checked churn operations,
but a coalescing free list in a fixed managed byte array. The benchmark
compares that *candidate*, not a generalized optimized allocator or ZGC.

Run from the repository root:

```sh
dotnet run --project compiler/tests/dotnet/memory/MemoryTests.csproj -c Release -- --bench
```

Apple M3 Max arm64, .NET SDK 10.0.403, Release, host load averages about 3,
no concurrent compiler workloads. Two independent process runs; each scenario
warms both candidates with three full workloads, then five paired alternating
100,000-operation runs. Every replacement checks zero bytes and first/last
words; all checksums match within each scenario and across both processes.
Timing includes allocation-table/array construction, checked allocation/free,
read/write and deterministic slot selection, excludes post-loop forced GC and
final cleanup. Allocated bytes use the current-thread managed counter; retained
bytes are `GC.GetTotalMemory(true)` deltas (not RSS). Ranges and medians are
milliseconds; collection counts by generation avoid double-counting a full
collection as a single event.

| Scenario / candidate | Session A median (range), ms | Session B median (range), ms | Allocated bytes | Live retained bytes | Empty retained bytes | Gen0/1/2 |
|---|---:|---:|---:|---:|---:|---:|
| Tiny / objects | 6.375 (6.290–6.795) | 6.475 (6.439–6.660) | 10,129,904 | 17,840 | 2,680 | 1/0/0 |
| Tiny / 64 KiB arena | 10.903 (10.624–11.155) | 10.999 (10.928–11.212) | 72,400 | 142,576 | 141,016 | 0/0/0 |
| Mixed / objects | 14.829 (14.335–14.929) | 15.229 (14.640–17.819) | 319,565,672 | 1,446,944 | 12,184 | 38/19/0 |
| Mixed / 8 MiB arena | 15.555 (15.302–15.991) | 16.621 (15.601–17.616) | 8,419,352 | 8,438,920 | 8,432,800 | 0/0/0 |

Tiny: 64 live slots, 8–128-byte sizes, checksum `1431c50eef45a8cc`. Mixed:
256 slots, 8–16,384-byte sizes, checksum `519e6f8bedb8614c`. The arena greatly
reduces cumulative managed allocation/GC in this workload, but holds much
more memory after free; the simple object lane is faster in the tiny
scenario and comparable in the mixed one. Prefer per-object default for
bounded live/idle retention and simple lifetime checks. Investigate optional
pooling or arena improvements later only with workload-specific evidence.
No production throughput, native allocator or cross-platform claim.

## CLR04 primitive array representation

The frontend returns a pointer to `{ i64 length; elements... }` with a
reference-count header at offset -8. The managed allocator creates one
checked logical allocation for that whole layout and returns its interior
length handle. Element byte sizes 1/2/4/8 are validated before checked
allocation, and all bytes start at zero. The existing LLVM GEP/loads/stores
access the length and element storage, without a native pointer. Reference
count operations require the exact array payload and allocation kind; the
last release removes its identity and any stale alias fails. Null retain/
release are harmless. Generic raw heap free cannot free a typed array.

All twelve primitive array kinds are exercised by the same Kotlin source
golden (including native frontend representations of Short and unsigned
narrow arrays). The local CLR output matched independent stock Kotlin/JVM
for all 15 lines, including alias mutation, wrapping, size, iteration and
Unicode Char code. Generated dynamic bounds guards retain the frontend's
index/length message; general Kotlin EH remains a later milestone.
