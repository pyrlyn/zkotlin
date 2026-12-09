# ARC mode (`--memory=arc`)

`zkotlinc main.kt -o main --memory=arc` compiles Kotlin to a native executable whose memory is managed by
automatic reference counting alone: no tracing collector, no cycle collector, no collector thread, no JVM or VM.
An object is destroyed by the release that drops its last strong reference, on the thread that runs the program.

The collector modes (`--gc=epoch`, `perceus`, `incremental`, `compact`, `rc`) are unchanged and remain the
default. ARC is a separate mode with its own runtime; it does not go through the pyrlyn/zgc collectors, and
nothing Kotlin-specific was added to them.

## Why a separate mode

`--gc=rc` already counts references without a collector, but it is a collector slot with the collector left out:

| | `--gc=rc` | `--memory=arc` |
| --- | --- | --- |
| Cycles | Leak silently | Reported at compile time (`--arc-cycles`), never collected |
| Weak references | None | `WeakReference<T>`, zeroed when the object dies |
| Objects held by C | Raw pointers, no lifetime contract | `StableRef<T>` / `zk_arc_handle`, counted |
| Other threads | Undefined | Handles and weak handles are thread-safe; objects stay on their thread |
| C ABI | `kxgc.h` (collector interface, for the runtime) | `zkarc.h`, versioned, for user code |
| Runtime | pyrlyn/zgc `rc` collector (Zig or C) | `compiler/runtime/arc` (Zig), in this repository |

## Pipeline

```
Kotlin -> Lexer -> Parser -> Generics -> NativeBackend (arcMode) -> ArcOpt -> LLVM opt -> clang
                                                                                           |
                                          runtime.c + libzkarc.a (compiler/runtime/arc) ---+
```

- **Lowering** (`NativeBackend`, `NativeRc.kt`, `NativeArc.kt`): the same ownership-aware code generation as
  the collector modes, with every class on the plain counting path. No class is traced, no object carries
  collector state, and the header's upper bits are free for the control-block bit.
- **ArcOpt** (`ArcOpt.kt`): a separate pass over the finished IR that removes retain/release pairs which cancel
  out. `--arc-opt=off` skips it; `--arc-opt=report` prints what it removed.
- **Runtime** (`compiler/runtime/arc`, Zig 0.17.1): `libzkarc.a` implements the allocation interface `runtime.c`
  expects (`kxgc.h`, with every collector entry a no-op) and the ARC ABI (`include/zkarc.h`). `runtime.c`
  (strings, arrays, lists, maps, exceptions, coroutines) is shared with the other modes.

## Ownership rules

These are the rules the generated code follows. They are the existing Perceus-style conventions of the native
backend; ARC mode keeps them and adds the weak and handle cases.

| Position | Rule |
| --- | --- |
| Parameter | Borrowed. The caller keeps the argument alive for the call; the callee retains only to store or return it. |
| Return value | Owned (+1). The caller releases it or moves it on. |
| Field, array or collection element | Owns one reference. Storing retains the new value and releases the old one. |
| Local | Owns its value, and is released right after its **last use**, not at the end of its scope. |
| Last use | Moved: passing or storing a local at its last use transfers its reference instead of retain + release. |
| Field read into a local | Borrowed while the compiler can see that nothing in between can overwrite the field; otherwise retained. |
| Lambda capture | The closure object owns one reference to every captured reference, released when the closure dies. |
| Exception | The thrown object is owned by the unwinding; every frame it leaves releases its live locals first. |
| `WeakReference<T>` | Owns a weak reference. `get()` returns an owned strong reference or `null`. |
| `StableRef<T>` | Owns one strong handle reference until `dispose()`. `get()` returns an owned strong reference. |
| Copy (`val b = a`) | A second owner: retained, unless one of the two is at its last use (then it is a move). |

Release at last use is observable through a weak reference:

```kotlin
val node = Node(1)
val weak = WeakReference(node)   // last use of `node`
println(weak.get() == null)      // true: the object is already destroyed
```

Name the object after the point where it has to be alive (`println(node.id)`) to keep it until then.

Stack allocation of non-escaping objects and in-place reuse of a unique object (FBIP) work as in the other modes.
Neither can be seen through a weak reference: taking one makes the object escape, so it is not a stack object,
and the reuse check reads the whole header word, so an object with a control block is released normally (its
weak references are cleared) and the new object gets fresh memory (`compiler/tests/arc/kt/weak_reuse.kt`).
`WeakReference` and `StableRef` take class instances only; strings, arrays and collections are rejected at
compile time.

### The optimization pass

Lowering already avoids most counting (borrowed parameters, moves at last use). `ArcOpt` removes what is left
and provable: `retain(x) ... release(x)` with nothing in between that can release a reference or read a count.
Between the two, `x` is held twice, so dropping both changes no count at any instruction that can observe one.
The window is closed by any call other than a retain (a call may release anything), by a release of another
value (it may destroy an object that holds `x`), and by any `i64` load or store (it may touch a count word).

The retain and the release may be in different basic blocks. The pass runs two forward analyses over the
function's blocks, both of the kind "true on every path into the block":

1. What each local slot whose address never escapes holds. A load of a slot with known content is that value
   under another name, and so is a `phi` whose incoming values are all one value: `x` is matched by value.
2. Which retains are open (executed, window not closed). A release of the same value closes the newest one.

A retain is removed only if every path from it reaches such a release with the retain still open. A retain that
is open where a window ends (a call, a `ret`, an edge into a block that another path enters without it) stays,
and so do its releases, which then close the windows of other retains; the analysis repeats until nothing more
is lost that way. `if (c) retain(x) else retain(x)` followed by one release is handled by treating the retains
of the branches as one group. A function whose block layout the pass does not recognise is optimized one block
at a time.

Not removed: a retain that is released on some paths and kept on others (that needs moving a count, not
cancelling one), and anything across a call.

It is checked three ways: `compiler/tests/arc/opt` pins the exact numbers removed, within a block and across
blocks, and contains pairs that must stay (a call in between drops the only other reference, on one path only in
`blocks.kt`; the AddressSanitizer run would see the use-after-free); every Kotlin fixture runs with the pass on
and off and must print the same; and the whole golden suite runs with it on.

Measured on the 335 programs in `compiler/tests`, `compiler/tests/leaks` and `bench/kotlin`: 236 of 4,727
retains removed (5.0%), in 42 programs; 19 of them have their release in another block, in 4 programs. Working
across blocks therefore adds little (216 were removed inside single blocks): the pass is small because the
lowering leaves little to remove. LLVM cannot remove these itself, since only the language knows a held count is
not zero.

## Object layout and the control block

```
word 0   bits 0-31  strong count        bit 32  CB_BIT: the object has a control block
word 1   vtable (KxVTab: rel, trav, relo, freemem, cyclic; then the method slots)
word 2+  fields
```

An object that never gets a weak reference or a handle pays nothing: its release is an inline decrement and a
compare of the low 32 bits. The first `WeakReference` or `StableRef` creates a **control block** in a side table
keyed by the object's address and sets `CB_BIT`. From then on, reaching zero calls `zk_arc_on_zero`, which
clears the weak references (or keeps the object, if a strong handle holds it) before the destructor runs.

The control block holds two atomic counts: strong handles and weak references. `zk_arc_handle` and `zk_arc_weak`
both point to it. It outlives the object until the last weak reference is gone, so a weak reference to a dead
object reads `null` instead of freed memory, also when the address has been reused by a new object (which gets
its own block).

## Weak references and cycles

ARC never frees a reference cycle, and this mode never turns a cycle collector on. Two tools replace it.

**`WeakReference<T>`** (API of `kotlin.native.ref.WeakReference`: `get()`, `value`, `clear()`). The object's
death clears it before any field is released, so a destructor chain never sees a half-dead object through a weak
reference. Typical uses are in `compiler/tests/arc/kt`: parent links in a tree, `prev` links in a doubly linked
list, observer lists, a closure that must not keep its owner alive.

**Compile-time diagnostics.** The compiler knows which classes can reach themselves through a mutable link, and
reports each such group:

```
main.kt: warning: Parent, Child can form a reference cycle (links: Parent.children). --memory=arc never frees a
cycle: hold one link in a WeakReference or set it to null when done (--arc-cycles=allow hides this)
```

`--arc-cycles=warn` (default) prints it, `error` stops the compile, `allow` is silent. Cycles that the source
does not spell out are reported too: a lambda stored in the object it captures (`lambda.$outer`), an inner class
(`outer$`), a property delegated to `this`. Cycles inside the prelude's own classes (coroutines) are a `note`,
since the program cannot change them.

The diagnostic is about what the classes **can** do, not what the program does. A singly linked list or a tree
is reported (`Cell.next`) even when it never forms a cycle, and such a program leaks nothing
(`compiler/tests/arc/cycles/acyclic_list.kt`). In the other direction it is complete for the test corpus: every
existing test that leaks under ARC is reported (checked by the `existing` group of the test suite). It is not a
proof for arbitrary programs: a cycle through `Any`-typed storage that the analysis does not see as a class link
would be missed.

At run time `--leak-check` counts every live object at exit and exits 3 if any is left, so a cycle is visible as
live objects, not hidden. Under `--memory=arc` the report also names the classes of those objects (a closure is
`lambda`), and control blocks that were never released:

```
leak-check: class Parent live=1
leak-check: class Child live=3
leak-check: weak reference or handle live=1
leak-check: object allocated=4 peak=4 live=4
leak-check: FAIL
```

A `--leak-check` build pays for this with two words in front of every object (a list of the live ones); other
builds are unchanged. `compiler/tests/arc/cycles/*.leak` pin the report for five small cases.

13 existing tests build cycles on purpose and leak under ARC by design; they are listed in
`compiler/tests/arc/known-cycles.txt`. The other 321 end with nothing live.

## Threads

The Kotlin subset has no threads: the scheduler of coroutines is single-threaded and the runtime's state
(pending exception, allocation counters) is not synchronized. ARC mode does not change that, and it does not
make object counts atomic to pretend otherwise. The model is **owner-thread confinement**:

- An object, its fields and its count belong to the thread that runs the program (the *owner*; the generated
  `main` claims it with `zk_arc_init`). Only that thread may touch an object.
- What crosses to another thread is a **handle** (`zk_arc_handle`, strong) or a **weak handle**
  (`zk_arc_weak`). Their counts are atomic; retaining, releasing and upgrading are safe from any thread.
- An object held by a strong handle stays alive even when the owner thread has dropped all its own references.

Non-atomic counts on the owner thread are therefore not an optimization that needs a proof per object: no object
count is ever touched by two threads. The cost of crossing is paid only by objects that get a handle.

**The one deferred destruction.** If the last strong handle is released on another thread after the owner
thread dropped its own references, the object cannot be destroyed there (its destructor touches non-atomic
counts). It is queued and destroyed by the owner thread: at its next `zk_arc_drain()` (`arcDrain()` in Kotlin),
the next time it creates a handle or a weak reference, or at exit. A program that hands objects to other threads
and wants them destroyed promptly calls `arcDrain()` at a point of its choosing, such as once per event. `zk_arc_stats().deferred_destroys` counts these. Every other destruction is immediate.

## C ABI (`compiler/runtime/arc/include/zkarc.h`)

`ZKARC_ABI_VERSION` is 1; `zk_arc_abi_version()` returns the version of the linked runtime. The header is on the
include path of every `--link <file>.c`.

| Function | Thread | Meaning |
| --- | --- | --- |
| `zk_arc_init` | owner-to-be | Claims the owner thread (the generated `main` does it). |
| `zk_arc_is_owner_thread` | any | 1 on the owner thread. |
| `zk_arc_retain`, `zk_arc_release` | owner | +1 / -1 on an object. |
| `zk_arc_handle_new`, `zk_arc_handle_get` | owner | Strong handle for an object; the object behind a handle (borrowed). |
| `zk_arc_handle_retain`, `zk_arc_handle_release` | any | +1 / -1 on a strong handle. |
| `zk_arc_weak_new`, `zk_arc_weak_get` | owner | Weak handle for an object; the object with +1, or `NULL` once it is dead. |
| `zk_arc_weak_from_handle`, `zk_arc_weak_upgrade` | any | Weak handle from a strong one; strong handle from a weak one, or `NULL`. |
| `zk_arc_weak_retain`, `zk_arc_weak_release` | any | +1 / -1 on a weak handle. |
| `zk_arc_drain` | owner | Destroys objects whose last handle was released elsewhere. |
| `zk_arc_stats` | any | Counters: control blocks, weak clears, deferred destructions. |
| `zk_arc_leak_classes` | owner | `--leak-check` builds: the program's class names, for the exit report (the generated `main` calls it). |

From Kotlin, `StableRef.create(x)` returns a `StableRef<T>`; `asCPointer()` is the `zk_arc_handle *` to give to
C, `pointer.asStableRef<T>().get()` turns it back, and `dispose()` releases the reference `create` made, as in
Kotlin/Native. (`stableRefOf(x)` and `StableRef<T>(pointer)` are the same two operations.) The type argument of
`asStableRef` is always written out: the subset does not infer it from the expected type. This is what stored
and asynchronous C callbacks with a `user_data` argument need (`compiler/tests/arc/abi`):

```kotlin
external fun reg_add(fn: CPointer, user: CPointer): Int

class Handler(val name: String) { var total = 0 }

fun onEvent(user: CPointer, value: Int): Int {
    val h = user.asStableRef<Handler>().get()
    h.total += value
    return h.total
}

fun register(name: String): Int {
    val ref = StableRef.create(Handler(name))
    val slot = reg_add(staticCFunction(::onEvent), ref.asCPointer())   // C retains its own handle
    ref.dispose()
    return slot
}
```

Lifetime rules for C:

- A pointer received as a `CPointer` argument is borrowed for that call. To keep it, retain a handle.
- A handle is released exactly as often as it was created or retained. A null handle is reported by the runtime
  (`zkarc: null object or handle ...`) instead of being undefined.
- C may call back into Kotlin only on the owner thread. Other threads may only use the functions marked *any*.
- `external fun`, `--link` and `staticCFunction` work as in the other modes ([ffi.md](ffi.md)).

Changing the ABI: see [AGENTS.md](../../AGENTS.md).

## What is deterministic

- An object is destroyed inside the release that drops its last strong reference, before that release returns,
  on the owner thread. There is no collector thread and no deferred queue, with the single exception above.
- A deep structure (a list of a million nodes) is released iteratively, not by recursion, but still completely
  before the outermost release returns.
- The same program, input and flags give the same sequence of allocations and destructions.
- The process has one thread unless the program's C code starts more (the binary does not import
  `pthread_create`; checked for the benchmark binaries).

Not covered: top-level properties are released at exit only under `--leak-check` (otherwise the process just
exits), and after an uncaught exception the objects of the unwound frames are still live at exit, as in every
other mode.

## Platforms and requirements

**Build time**: Zig 0.17.1 (builds `libzkarc.a`; `bin/zkotlinc` does it on first use, and it is the same Zig the
collectors need), LLVM `opt` and `clang` as for every native build, and the pyrlyn/zgc pin for the header
`kxgc.h` that `runtime.c` includes. No GCC at any point.

**Run time**: the executable needs the C library, and mimalloc's dynamic library with the default
`--alloc mimalloc` (`--alloc malloc` removes that dependency). No JVM, no GCC runtime, no Zig installation.
`--alloc pool` is not supported in ARC mode.

| Target | Runtime archive | Program |
| --- | --- | --- |
| macOS arm64 | Built and tested (16 tests, also under ThreadSanitizer) | Full suite run locally (`compiler/tests/arc/run.sh`) |
| Linux arm64 | Built and tested on the platform (16 tests, also under ThreadSanitizer) | Full suite with a cross-built compiler: CI job `linux-arm64` and `compiler/tests/linux-arm64/run.sh` (77 checks: everything but the macOS `leaks` tool) |
| Linux x86_64 | Cross-compiled (glibc and musl) | Covered by CI (`compiler/test.sh` on `ubuntu-26.04`) |
| macOS x86_64, Windows x86_64 and arm64 | Cross-compiled only | Not run: the compiler does not target them |

`--target=wasm`, `js` and `jvm` reject `--memory=arc`.

## Limits

- **Cycles leak.** There is no collector to fall back on. The diagnostics and `--leak-check` find them; breaking
  them is the program's job. Cycles inside the coroutine library classes are among them
  (`leaks_lambdas_coroutines`).
- **No Kotlin threads.** Concurrency is available only to C code, through handles.
- **The cycle diagnostic is conservative**: it reports classes that can form a cycle, including lists and trees
  that never do.
- **`asStableRef<T>()` needs its type argument**; Kotlin/Native can infer it from the expected type.
- **ArcOpt cancels counts, it does not move them.** A retain that is released on some paths only stays, and no
  pair is removed across a call.

## Tests

`compiler/tests/arc/run.sh` (also run by `compiler/test.sh`):

| Group | What it checks |
| --- | --- |
| `runtime` | Zig tests of the runtime: counts, nested graphs, weak zeroing, handles, address reuse, a weak-upgrade race on 4 threads, a handle storm on 8; again under ThreadSanitizer. |
| `kotlin` | `kt/*.kt`: self-assignment, aliases, returning a local, field overwrite, deep graphs, early return, exceptions and `finally` on every path, closures, weak trees, lists and observers; with the pass on and off. |
| `opt` | `opt/*.kt`: the pass removes exactly the pinned pairs and keeps the ones that matter. |
| `cycles` | `cycles/*.kt`: the warning text and the objects left live, for cyclic and acyclic shapes; `--arc-cycles=error` and `allow`. |
| `abi` | `abi/*.kt` with C: stored callbacks, handles kept by C, weak upgrade from C; handles and weak handles from 8 threads, the deferred destruction and its drain. |
| `driver` | Usage errors of `--memory`, `--arc-cycles`, `--arc-opt`. |
| `sanitize` | AddressSanitizer (with LeakSanitizer on Linux) and macOS `leaks` on every fixture; ThreadSanitizer on the threads fixture. A sanitizer whose runtime cannot run an empty program with the compiler in use is skipped and reported as `SKIP` (LLVM 20 on the macOS 26 CI runners, for both). |
| `existing` | All 334 golden and leak tests under `--memory=arc`: same output, nothing live except the 13 known cycle tests, each of which must be reported at compile time. |

## Measurements

`bench/arc/run.sh` builds the same sources under `--memory=arc`, `--gc=rc` and `--gc=epoch` and reports binary
size, build time, run time, peak RSS, and the per-operation latencies and release times of
`bench/arc/latency.kt`. Full tables with the machine and the command: `bench/results/arc/`. From
`macos-arm64-m3max.md` (Apple M3 Max, median of 9 runs):

| | arc | rc | epoch |
| --- | ---: | ---: | ---: |
| Binary, `latency` (bytes) | 82,536 | 79,032 | 133,792 |
| Binary stripped (bytes) | 69,872 | 69,440 | 120,208 |
| Build, cold / repeat (ms) | 3,739 / 840 | 3,636 / 846 | 3,950 / 775 |
| `latency`: operations per second | 2,680,891 | 2,666,904 | 2,601,178 |
| `latency`: p95 / p99 / p99.9 (ns) | 542 / 667 / 1,875 | 542 / 709 / 2,666 | 542 / 750 / 4,542 |
| `latency`: peak RSS (MiB) | 60.0 | 67.2 | 67.3 |
| Drop a 2^20-node tree (ms) | 3.73 | 3.76 | 3.90 |
| Drop a 1,000,000-node list (ms) | 9.67 | 9.97 | 9.25 |
| `bigheap`: time (ms) / peak RSS (MiB) | 39.9 / 187.1 | 35.5 / 186.6 | 71.0 / 263.0 |
| `cycles` (cyclic garbage): peak RSS (MiB) | 155.9 | 140.2 | 29.6 |

What these support: ARC costs the same as `--gc=rc` in time and size (the program's counting code is the same;
the differences between the two are within the noise of this machine), and less than `epoch` in binary size and
in tail latency on this workload. What they do not support: any claim on cyclic data, where ARC leaks and
`epoch` does not (`cycles`), or on other machines and operating systems, which were not measured.
