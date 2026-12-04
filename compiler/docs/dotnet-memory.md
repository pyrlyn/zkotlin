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
closed. Address-taken stack storage remains pending.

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

