---
title: STATUS
tags:
  - zkotlin
  - reference
---

# STATUS

## Rows
- Rust (rustc/cargo, opt-level 3), Zig 0.16 (ReleaseFast), Kotlin Native 2.4.21 (`-opt`).
- ZKotlin compiler (Kotlin -> LLVM, ours): `compiler/` — zkotlinc, written in Kotlin (Kotlin/Native 2.4.21, debug build), emits LLVM IR text and links with `clang -O3 -flto` + `compiler/runtime/runtime.c`. Compiles the same `Main.kt` sources unchanged; all checksums match.
- `bench/zigjit/` is the old ZigJit participant, unused now (kept; deleting needs Ivan's yes).

## Cases (every program prints `checksum=` / `sum=` and `nanos=` for the timed kernel)
| Case | Sources | Kernel | Checksum |
|---|---|---|---|
| sum | `bench/rust/`, `bench/zig/`, `bench/kotlin/` | 1..10M, +i² if i%3==0 else -i² | -430663335525468082 |
| alloc | `bench/cases/alloc/*` | 50 rounds × 200k boxed `P(x,y)` in a list, summed | 31012435000000 |
| recursion | `bench/cases/recursion/*` | naive fib(32) + non-tail `deep(100_000)` | 5002228309 |
| file | `bench/cases/file/*` | read `bench/data/words.txt` (~50 MB, `bench/gen_data.py`), count lines/words, h=h*31+byte | 3412301833168394113 |

## Measured
Kernel time ns (in-process clock), peak RSS (`/usr/bin/time -l`), CPU % = (user+sys)/wall over 200 launches ×5 (alloc: 20). Mean of middle 3 of 5. See `bench/table.md`.

## ZKotlin compiler (`compiler/`)
- Pipeline: `src/frontend/Lexer.kt` -> `Parser.kt` (AST in `Ast.kt`, types in `Types.kt`) -> `Uses.kt` (last-use analysis for
  Perceus) -> `src/backend/native/NativeBackend.kt` (type checking + LLVM IR) -> `clang -O3 -flto` with `runtime/runtime.c`.
  Entry point `src/driver/Main.kt`; `--target=native` is the default. `--target=wasm` emits the same IR for wasm32-wasi (`backend/native/LlvmTarget.kt`, see `docs/usage.md`); vs JetBrains Kotlin/Wasm: `bench/results/wasm/README.md`. `--target=js` links the program IR, runtime.c, `runtime/js/libc.c` and the Zig GC bitcode, runs opt once and translates the LLVM IR to JavaScript (`src/backend/js`, `src/driver/JsDriver.kt`; docs/js-target.md).
  `--target=jvm` translates the optimized LLVM IR to JVM bytecode (`src/backend/jvm`, `src/driver/JvmLink.kt`, docs/jvm.md).
- Language subset: top-level functions, top-level properties (`val`/`var`/`const val`), classes with primary-constructor
  fields and methods, interfaces with virtual dispatch, val/var, if/when expressions, while, for over ranges/arrays/lists/strings,
  unlabeled `break`/`continue`, lambdas as trailing blocks for built-ins, ArrayList/HashMap/StringBuilder/arrays, string
  templates, nullable references and nullable primitives (`Int?`, boxed) with `?.` `?:` `!!`, Int/Long/unsigned/Float/Double/Boolean/Char/String.
- Destructuring: `val (a, b)`, position-based `val [a, b]` / `[val a, var b]`, in `for` headers (also over a user
  `rangeTo` whose result has `iterator()`) and lambda parameters; `componentN` members or extensions, `_` skipped.
  Name-based `(val a, var x = b)` reads properties; the short forms `val (a, x = b)` do so in a program that renames in one.
  Multi-argument indexing `a[i, j]` (get/set, compound assignment, `++`/`--` as statements and expressions, vararg
  `get`/`set`). Vararg primary-constructor properties; collection literals as parameter defaults (`xs: List<T> = []`).
- Contracts: `contract { }` has no code; `returns(...) implies ...` and `returnsNotNull() implies ...` give smart casts at the
  calls. That a `callsInPlace` lambda runs once is not checked, like other definite assignment.
- Extension properties: top-level `val`/`var` with getter and setter (extension functions `$prop$x` / `$set$x`, also
  generic `val <T> T.x` and `inline get()`) and member extension properties in class/object/interface bodies (member
  extensions `mext$$prop$x` / `mext$$set$x`; abstract without accessors in interfaces and `abstract` members).
- Member extensions: on a type parameter of the class/interface (`fun T.next(): T`, resolved after monomorphization),
  `this@f` for the extension receiver, named arguments, unqualified calls resolved on the extension receiver before the
  dispatch receiver (`fun String.loud() = uppercase()`), member extensions of the companion object of the enclosing (or
  outer) class; local extensions in methods become member extensions. Bound references to generic
  extensions whose type parameters occur only in the receiver (`list::second`). `a += b` calls `plusAssign` (member or
  extension) when there is no `plus`; operator extensions on nullable primitives (`Int?.minus`) apply to `Int?` operands.
- Local operator extensions (`operator fun Box.get(i: Int)` in a function body) are lifted under their own name and are
  visible program-wide; refused when they capture locals, have a type-parameter or library-operator receiver (`String`,
  collections), clash with another extension operator, or have a nullable primitive receiver next to lambdas (function
  types erase `Int?` parameters to `Int`).
- Delegation with `by`. Class delegation `I by expr` in classes, objects, companion objects and object expressions
  (a hidden field `$by$I` plus forwarders; in an object expression the delegate is evaluated outside the object, so
  `super.f()` there is the enclosing class's; a value class delegating to its own property uses that property; a
  delegated member hides a superclass implementation, only the class's own members win).
  Delegated properties `val`/`var x by d` (members, top level, locals, extension and member extension properties):
  untyped `var`s, `provideDelegate`, `lazy` (typed by the property), property references (`by ::x`, `by a::x`,
  `by A::x`) and extension `getValue`/`setValue` operators (also on `Any`, for primitive and String delegates).
  No `KProperty` metadata: the property argument is `null`; `Delegates.*`, map delegates and delegation to
  non-interface types (`CharSequence`, `Map`, type aliases) are unsupported.
- `where` clauses on generic functions, classes and interfaces: the first bound of each type parameter acts like an
  inline bound (generic code is monomorphized, further intersection bounds only constrain callers).
- Bridges: an override whose return representation differs from the interface method (`Int`/`String` for `Any`)
  gets a boxing bridge `@br.C.m` in the interface slot; class-typed virtual calls use the `m#narrow` slot.
- Lambdas with receiver: typed parameters (`{ x: Int -> }`), builder inference from unqualified receiver properties
  (`scoped { emit(key) }`); `r.f(x)` counts as a use of a local function value `f` in last-use analysis.
- Function types with receiver (`T.() -> R`): as supertypes of classes, objects and interfaces (`class C : String.() -> Int`);
  anonymous extension functions (`fun Int.() = this + 1`, also with `context(...)`, labels and a nullable receiver);
  extension properties on function types (`val (Int.() -> T).p`); `a?.f(1)` and `c.p(1)` for function-typed locals,
  getters and extension properties; references `A::foo`, `Outer::Inner`, `f::p` assigned to receiver types; implicit
  receivers (`with(c) { ... }`) supply context arguments. Not yet: generic member extension properties on function types,
  generic inner classes in references, invoking an object directly (`O(1)` for `operator fun invoke`).
- Locals without an initializer (`val x: T` assigned later): a variable starting at the type's zero value;
  definite assignment is not checked.
- Referential equality `===` / `!==`: pointer identity for class/interface/array/collection values, of an object
  against an `Any` value and against null, value equality for primitives; strings and two `Any` values are refused
  (interning/box caching differ).
- `Unit` as a value: as `Any` (also `===`, `is Unit`, `as Unit`), in properties, lists and varargs, `Unit.toString()`, extensions
  on `Unit`, and a Unit call in one branch of an `if` or `when` whose other branches have values (the result is an `Any`).
  Not on .NET, where `Unit` as `Any` is refused.
- Fun interfaces (`Parser.samLower`): `fun interface I` gets a wrapper class `I$Sam` around a function value; SAM
  constructors (`I { }`, `I(f)`, `::I`, also through typealiases and with type arguments read from typed lambda
  parameters), lambdas passed to fun-interface parameters, and function values that are not literals (references,
  variables, nullable values, values of interfaces extending a function type; `NativeBackend.samConvert`). A fun
  interface may extend function types (`fun interface F : () -> Int`, `fun interface G<P> : suspend (P) -> Unit`):
  the function interface (`$Fn$Int`) becomes its super. Converted callable references are refused as `Any` like the
  references themselves (Kotlin compares them structurally).
- Class literals `T::class` / `e::class` with `simpleName`, `qualifiedName`, `==` and `toString` for primitives, String,
  standard types and final user classes (static runtime class only; no `KClass<*>` types or full reflection).
- Multi-field value classes (`+FullValueClasses`): compiled like data classes (boxed, structural equals/hashCode/
  toString); recursive and self-bounded multi-field value classes are refused.
- Generic super-interfaces of interfaces (`interface B : A<String>`, `interface I2<T> : I<T>`): inherited methods are
  substituted, the instance `A$String` becomes a super of B and of implementing classes. Inherited default methods from
  a generic super-interface are still unsupported.
- Local classes and anonymous objects in generic functions may use the function's type parameters: the lifted class
  becomes generic over them and is instantiated per monomorphized function. Classes with abstract methods always dispatch virtually.
- Stdlib additions: `String.toInt/toLong/toIntOrNull/toLongOrNull`, `substring` (prelude), `List.sum()` of numeric
  lists, `HashMap`/`hashMapOf` with String keys (content-hashed, keys retained by the map; values stay primitive), computed
  `var` properties with `get()` and `set(v)` accessors.
- Arrays: primitive arrays (`IntArray`, `CharArray`, `BooleanArray`, unsigned, ...) are `{ length; elements }` blocks,
  `Array<T>` is a list. `XArray(n) { }`, `XArray(n, f)` / `Array(n, f)` with a function value (evaluated once), spreads
  mixed with items (`listOf(*a, x)`, `intArrayOf(1, *xs)`, varargs; copied into a fresh list), `emptyArray()`,
  `arrayOfNulls`, `toTypedArray()` (a copy), `fold`, `concatToString`/`toCharArray`, references through `Array<T>`
  receivers (`Array<String>::first`). Arrays compare and hash by identity; a printed array shows its contents (`[1, 2]`,
  as a data class's `toString` does; Kotlin prints `[I@hash` for a bare primitive array). Not yet: smart casts to
  `Array<*>` from `Any`, overloads on `Array<A>` / `Array<B>` receivers, calling `main(args)` from code.
- kotlinx subsets (`compiler/src/frontend/Kotlinx.kt` and `Serialization.kt`, tests `kotlinx_coroutines`, `kotlinx_serialization`):
  coroutines (`runBlocking` (also nested) and `coroutineScope`, both returning their block's value, `launch`, `async`/`await`, `Job` with cancellation
  (`cancel`, `isActive`, `CancellationException` at suspension points, children cancelled with the parent), `Channel` (all capacities, iteration, `produce`, `receiveCatching`), `select`/`selectUnbiased`,
  cold `Flow`): CPS. `suspend fun` and suspend function types (`suspend () -> T`, `suspend R.() -> T`) compile to LLVM
  switched-resume coroutines (state machines whose live locals are spilled into a heap frame by CoroSplit); a suspend
  call from a coroutine creates the callee's coroutine and awaits it. A single-threaded scheduler drives the jobs, so
  `join`/`await`/`receive`/`send`/`yield`/`delay` really suspend; `delay` is virtual time. Structured concurrency: a failing child cancels its siblings and the
  parent's body, and the failure is rethrown by `runBlocking`/`coroutineScope`/`await`; on a deadlock every suspended
  coroutine is cancelled and unwound (its frame and objects are freed) before runBlocking throws. `suspend fun main()`
  runs in a generated `runBlocking`. `supervisorScope`, `CoroutineExceptionHandler` and `launch(SupervisorJob() + handler)`
  route child failures to the handler. Low-level `kotlin.coroutines`: `Continuation`, `resume`/`resumeWithException`,
  `suspendCoroutine`, `startCoroutine`/`createCoroutine` (also with a receiver). Suspend calls are only
  allowed in suspend functions/lambdas (and in lambdas the compiler inlines, e.g. `forEach`). Serialization: `@Serializable`
  classes (Int/Long/Double/Boolean/String, nested @Serializable, sealed hierarchies, enums, `List<T>`, `Map<K, V>`, nullable) with `X.serializer()`,
  `Json.encodeToString/decodeFromString` with or without a serializer, serializers written by hand
  (`@Serializable(with = ...)`, `encodeStructure`/`decodeStructure`), `@Transient`, `@Required`, `@EncodeDefault`, `@JsonNames`,
  the settings of `Json { ... }`, open hierarchies through `SerializersModule { polymorphic(...) }`, `parseToJsonElement` and the `JsonElement` tree with its builders.
- Not yet: user generics, function types and general lambdas, inheritance from classes (open/abstract/sealed), objects and
  companions, enums, inline/value classes, extension and operator functions, default/named arguments, exceptions,
  labeled jumps. `compiler/tests/upstream/report.md` ranks the missing features by upstream test count.
- Memory: Perceus-style reference counting (drop after last use, moves, FBIP reuse, stack allocation of non-escaping
  objects), two regions (RC region for acyclic objects, tracing region for possibly cyclic ones) and a trial-deletion
  cycle collector with an adaptive root threshold. Leak tests (`compiler/tests/leaks`) check live count = 0, ASan and macOS `leaks`.
- Tests: `compiler/test.sh` (golden `compiler/tests/*.kt|.out`, benchmark checksums, leak tests);
  upstream Kotlin tests in `compiler/tests/upstream` (unmodified, JetBrains/kotlin @ cd1cb3f), 8581 candidates
  (`manifest.json`): PASS 4155, MISCOMPILE 55, COMPILER_CRASH 1, UNSUPPORTED 1331, N/A 3039 (passing ones are kept and
  re-runnable with `run.py`; `run.py --leak-check` also fails a passing test that leaks); reference tests the compiler
  does not fully pass yet: `compiler/tests/reference/fetch.py` (list in `compiler/tests/reference/list.txt`); `import.py --no-fetch` re-scans all candidates and keeps the newly passing ones.

## Resume
```
cd bench   # benchmark commands below run from bench/; compiler/ paths are ../compiler there
./build.sh                         # all cases; generates data/ if missing
ALL=1 CASES="alloc recursion file" ./run.sh && ./summarize.sh
../compiler/build.sh && ../compiler/test.sh        # build zkotlinc (debug), run compiler tests
ONLY=zkotlin ./build.sh                      # -> kllvm/<case>, kllvm/bench_kllvm (KLLVM_COMPILER overrides)
./run.sh && ./summarize.sh                     # NewKotlin rows only
../bin/zkotlinc X.kt -o X --emit-llvm --cflags "-O2"   # inspect IR / try flags
```
Then copy the NewKotlin rows into `bench/table.md`.

## Status 2026-10-29
- Cases: sum, alloc, recursion, file, strings, hashmap, sort, nbody, matmul, dispatch, closures, trees, free, refpass, cycles, lru, bigheap (Rust/Zig/Kotlin; Kotlin built by Kotlin Native and ZKotlin compiler).
- ZKotlin compiler: frontend (`compiler/src/frontend`) + compile-time backends (`compiler/src/backend/{native,js,wasm,jvm}`); `--target=native` default; `--target=wasm` reuses the native backend (see the pipeline note above); `--target=js` implemented (LLVM IR -> JS, docs/js-target.md); `--target=jvm` implemented (all golden tests and bench checksums pass; bench/jvm/run.sh).
- Allocation: mimalloc default (`--alloc mimalloc`, found via `$ZKOTLIN_MIMALLOC_DIR`, pkg-config or Homebrew; `brew install mimalloc`; clear error if missing), `--alloc malloc` (system) and `--alloc pool` optional. Leak tests: leak-count on the default build; ASan and macOS `leaks` on `--alloc malloc` builds. Benchmarks: see README.md.
- Memory manager: `native/gc/c` behind `zgc.h`, selected with `zkotlinc --gc=epoch|perceus|incremental|compact|rc`
  (default = epoch, `--gc=default` is an alias; perceus = RC + cycle collector, the pre-epoch default; compact =
  RC + small synchronous cycle collector, Zig only, the `--target=js` default). Tests: `native/gc/c/tests/zig` (`zig build ported`/`zig build gc`; legacy shell suite in `native/gc/c/tests/archive`); benchmarks: `bench/gc`.
- **GC runtime backend (local `local/gc-extract-regression`):** default `--gc-runtime=zig` links `native/gc/zig/zig-out/lib/libgc-<name>.a` (experimental Zig port @2dea030 + ZKotlin patches + `runtime_host`); `--gc-runtime=c` compiles `native/gc/c/<name>/gc.c`. Shared `compiler/runtime/runtime.c` always. Zig port parity incomplete vs C (see `native/gc/zig/docs/zig-port.md`).

- Resume: `cd bench && ./build.sh && ./round.sh && RESULTS=results/round ./summarize.sh`; `compiler/test.sh` for compiler tests; `compiler/tests/upstream/run.py` for upstream tests.

## Status 2026-11-03

In-progress items are marked as such; numbers are only those already committed or in open PRs.

- **GC (C):** all collectors but `compact` (Zig only, `native/gc/zig/src/compact.zig`) are C (`native/gc/c/{perceus,incremental,epoch,rc}/gc.c`, shared `common/*.inc`, API `zgc.h`). Pinned [pyrlyn/zgc](https://github.com/pyrlyn/zgc) package (`native/gc/build.zig.zon`, zgc `main` `bb0e481`, which includes the Linux aarch64 address fix and the collector fixes of zgc#45, #46 and #58); git submodule and vendored collector sources removed.
- **Epoch collector:** #147 (short adaptive logs) is merged: `cyclic_garbage` peak RSS 22.6 -> 4.1 MiB.
  `epoch` is the default collector (Polar Quest, #161); the old default is now `perceus`.
  GC benchmark re-run: #148 (open). Faster GC benchmark runs (build cache, parallel builds, opt-in skip of slow
  pairs): #154 (open).
- **GC targets vs the bench/gc baseline** (equal priority): `cyclic_garbage` epoch peak RSS at or below the bench/gc baseline (3.4 MiB; 4.1 MiB
  after #147); beat the bench/gc baseline on big live heaps (`huge_live_churn` / `big_live_churn`) and on `lru`. No regression
  beyond the post-#147 baseline in other categories, except up to ~5% where epoch already strongly beats the bench/gc baseline.
  Variant exploration is in progress; no results yet.
- **Zig GC regression benchmarks:** `bench/gc/zig`, PR #155 (open). Median of N runs (time from `nanos=`, peak
  RSS, max pause from `ZGC_STATS=1`); thresholds: +5% allowed where baseline/epoch >= 1.5, no regression elsewhere,
  plus a 3% noise margin; `cyclic_garbage` peak RSS must be <= 3.4 MiB and <= the bench/gc baseline in the same run (expected to
  fail until the cyclic-garbage work lands). Baselines in `baselines.zon`; refresh with `zig build update-baselines`
  after every known-good improvement, so baselines follow the latest known-good numbers.
- **GC tests in Zig:** all new GC tests are written in Zig. Porting the existing C unit tests and Kotlin GC tests
  (byte-for-byte identical output, small tolerances only for timing/floating point), new regular API tests,
  mutation tests of the GC C code and `llvm-cov` coverage: in progress (branch `test/gc-zig-port`, not pushed).
- **zpit** (formerly pitx): PIT-style mutation testing on the LLVM IR emitted by
  `zkotlinc`. Lives in `zpit/`. Works only on IR copies. Operators: `icmp-flip`, `arith-swap`,
  `const-step`, `remove-store`, `remove-call`, `br-swap`, `select-swap`, `negate` (SSA insert of
  `sub 0, %v` before a use). A runner reports caught / survived / timeout / invalid mutants; `--suite`
  kills a shared-function mutant on the first test that notices it (PIT-style prioritisation).
  `zkotlinc --emit-llvm` / `-S` emit `!DILocation` (line-tables-only). Optional `--post-opt` and a
  cached runtime/GC object for the link harness. CI: `.github/workflows/zpit.yml` runs `zpit/ci.sh`
  with a pinned-fixture score threshold. Tests use standalone IR fixtures (`cd zpit && zig build test`).
- **PIT for compiler code** (in progress, branch `mutation-tests`, not pushed): the compiler is Kotlin/Native,
  so PIT runs on a JVM build of the compiler sources against the golden tests (`mutation/jvm`); a source-level
  mutation script (`mutation/mutate.py`) covers native-only code. No scores published yet.
- **FFI** (in tree): `external fun` declarations become LLVM `declare`s; C implementations are linked with
  `--link <file.c|.o|.a|-l<lib>|-L<dir>>` (repeatable). `String` parameters are borrowed `const char *`;
  `String` / `String?` results are copied with `rt_str_from_c`. `staticCFunction(::f)` exposes a top-level
  function as a C function pointer. `main`'s `args[i]` reads `argv[i + 1]`. Tests in `compiler/tests/ffi`.
  Benchmark: `bench/ffi/run.sh` (ZKotlin vs Kotlin/Native cinterop); results in `bench/results/ffi/`. See `compiler/docs/ffi.md`.
- **FFI bindings generator**: `compiler/tools/kxbindgen` (Kotlin, compiled by zkotlinc; `kxbindgen.py` is the
  reference). One header in, one file of `external fun` / `const val` out, via clang's JSON AST. `--kn` emits
  `@SymbolName` / `COpaquePointer` for stock Kotlin/Native. Opt-in `--strings`, `--structs`, `--callbacks`
  cover `const char *`, struct views / by-value through a C shim, and synchronous callbacks; both generators
  emit the same text. Default output without those flags is unchanged.
- **ARC mode** (`--memory=arc`, `compiler/docs/arc.md`): reference counting with no collector, as a mode next to
  `--gc=...` (unchanged, still the default). Own runtime in Zig (`compiler/runtime/arc`, `libzkarc.a`) behind a
  versioned C ABI (`zkarc.h`): `WeakReference<T>`, `StableRef<T>`, thread-safe strong and weak handles, objects
  confined to the owner thread. Cycles are never collected: `--arc-cycles=warn|error|allow` reports classes that
  can form one, `--leak-check` what is left. `--arc-opt` is a separate IR pass that removes cancelling
  retain/release pairs, also across basic blocks (236 of 4,727 retains on the test corpus). Tests: `compiler/tests/arc/run.sh` (all 334
  golden and leak tests pass under ARC with the same output; 13 that build cycles on purpose leak and are listed).
  Measured against `rc` and `epoch`: `bench/results/arc/`. Not done: Kotlin threads, moving a
  count in `ArcOpt` (it only cancels pairs).
