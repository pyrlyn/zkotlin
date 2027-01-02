---
title: "ZKotlin compiler: architecture map for contributors"
tags:
  - zkotlin
  - architecture
---

# ZKotlin compiler: architecture map for contributors

A short map of `zkotlinc` so a feature can be added without re-reading the whole compiler. Function names are
given instead of line numbers (they drift). See [native GC integration](../../native/gc/README.md) for the pinned
collector package and build instructions.
The ARC mode (`--memory=arc`: reference counting without a collector, weak references, the handle ABI) is
documented in [`arc.md`](arc.md), including the comparison with Apple ARC, Kotlin/JVM, Kotlin/Native, and the
`--gc` collectors. Collector status for Polar Quest is in [`docs/PLAN.md`](../../docs/PLAN.md).

## Pipeline

```
src/driver/Main.kt        compileToIr(src) = compileGenerics(withAny(src, withPrelude(src, Parser(Lexer(src).lex()).program())))
                          (src = withSerializable(src) first: generated @Serializable serializers)
  frontend/Lexer.kt       tokens (K.ID / K.OP / K.NL / literals / EOF), each with a line
  frontend/Parser.kt      recursive descent -> AST (frontend/Ast.kt) AND most desugaring
  frontend/ArgumentOrder.kt  calls with named arguments: receiver and arguments in temporaries, in source order
  frontend/Kotlinx.kt     kotlinx library subsets written in Kotlin, merged like the prelude: coroutines (runBlocking,
                          launch/async, Job, Channel, Flow on a single-threaded scheduler; suspend functions are
                          LLVM coroutines, see NativeBackend.genCoroutine/awaitCall) and serialization (Json,
                          JsonElement, KSerializer; withSerializable generates serializers for @Serializable classes)
  frontend/Prelude.kt     library code written in Kotlin (ranges/progressions, exceptions, Pair, Comparable, list
                          helpers, `Any` boxing); merged only when the source uses it (regex triggers)
  backend/native/Generics.kt  rewriteStatics, boxCapturedVars, monomorphization of generic classes/interfaces
  backend/native/NativeBackend.kt  type checking + LLVM IR text emission (one big class)
  frontend/Uses.kt        last-use analysis for Perceus RC (drop after last use, moves)
then: opt (lto-pre-link<O3>) -> clang -O3 -flto with runtime/runtime.c + gc/<name>/gc.c (+ mimalloc)
--target=wasm: same pipeline; backend/native/LlvmTarget.kt switches triple/data layout, libc size_t/long types
                          (LIBC_SIGS, NativeBackend.libcCall), the entry symbol and pointer-size offsets; linked by
                          `zig cc -target wasm32-wasi` with the perceus collector (no threads; Zig archive built for
                          wasm32-wasi into native/gc/zig/zig-out/wasm32-wasi/lib) and wasi-libc malloc
driver/Process.kt           tools (clang, opt, llvm-link, zig cc, javac, jar, minifiers) run from argv via posix_spawnp
                          (compiler/interop/kxproc.def, cinterop in build.sh); no shell, Kotlin globbing and file ops
--target jvm (driver/JvmLink.kt): clang -emit-llvm of runtime.c + gc.c + runtime/jvm/libc.c, llvm-link, opt O2
  backend/jvm/LlvmIr.kt     LLVM IR text parser
  backend/jvm/JvmBackend.kt LLVM IR -> JVM bytecode (class Main; memory through Unsafe, see docs/jvm.md)
  backend/jvm/LoopOutline.kt  outlines loops nested 2+ deep into methods (HotSpot OSR compiles nests poorly)
  backend/jvm/ClassFile.kt  class file writer (version 49: verified by type inference, no stack map frames)
  runtime/jvm/KxRt.java     libc/libm subset on the JVM; jar = launcher + Main + KxRt
--target=js (driver/JsDriver.kt): all for wasm32 (LlvmTarget.JS32; runtime.c and runtime/js/libc.c by
  `zig cc -target wasm32-wasi`): llvm-link runtime.c IR + libc.c IR + program IR + Zig wasm32 libgc-<gc>.bc
  -> opt (internalize, scalarizer, O3, no vectorizing) -> backend/js: LlParser.kt (LLVM IR text) -> JsGen.kt
  (one JS function per LLVM function, structured control flow, i64 as two int32 words) -> JsBackend.kt
  (runtime/js/runtime.js, only the parts used, + code + data segment) = one .js file for node
--target=dotnet (experimental scalar slice): shared frontend -> unlinked native LLVM program IR ->
  shared backend/jvm/LlvmIr.kt parser -> backend/dotnet/ClrCoroutines.kt splits presplit LLVM coroutines
  into heap frames (not CLR tasks) -> backend/dotnet/CilBackend.kt -> CIL instruction stream -> package-free
  runtime/dotnet/CilAssembler (System.Reflection.Metadata; stock .NET SDK 10) -> managed PE DLL + runtimeconfig + deps.json + Portable PDB (sequence points, parameter and local names; no SourceLink).
  Native pointers, collector and C runtime are not linked. Prelude exceptions are four-word records. Classes are refcount-and-id records with direct calls chosen by the id. Generic classes, closures and callable references use that same record after the shared frontend monomorphizes them. Lists, sets, maps and ranges use the managed sidecar; object elements are released by the class-id release, not by a native callback. Top-level functions are public static exports; approved external functions are framework MemberRefs, never PInvoke. Reachable unsupported instructions fail closed. `compiler/tests/dotnet/matrix.py` records PASS, UNSUPPORTED, MISCOMPILE, or CRASH on each supported host. `compiler/tests/dotnet/bench.py` records compile phases, process time, cold and warm in-process calls, RSS, allocation, and artifact bytes for the same sources on the CLR, a C# equivalent, and the JVM, native, and JS targets.
  See [CLR roadmap](https://github.com/pyrlyn/zkotlin/issues/253) and [CLR notes](dotnet.md).
```

There is no separate typed IR: the parser produces an AST, desugars it into a smaller AST, and the backend type-checks
while emitting IR.

## Key data structures (`frontend/Ast.kt`, `frontend/Types.kt`)

- Expressions `E` (`NameE`, `CallE`, `MemberE`, `LambdaE`, `IfE`, `WhenE`, `TryE`, `IsE`, `AsE`, `UnE`, `BinE`, ...),
  statements `S` (`VarS`, `AssignS`, `ForS`, `WhileS`, `RetS`, `ExprS`, `JumpS`), `Block` (also lambda bodies:
  `params`, `paramTypes`).
- Declarations: `FunD` (name, params, ret, body/exprBody, typeParams, `recv` for extensions), `ClassD` (fields,
  ctorParams, inits, supers, superArgs, typeParams, enumEntries, isValue, superTypeArgs), `InterfaceD`, `Program`.
- Backend types `Ty`: primitives, `Str`, `Arr`, `ListTy`, `MapTy`, `Cls`, `Iface`, `RawPtr`. Function types are
  interfaces named `$Fn...` (see `fnTy` / `fnSig` in NativeBackend). `R.(P) -> T` is `$FnR` (receiver first); every
  closure implements both `$Fn` and `$FnR` (`twinFn`), so the two are interchangeable at run time.
  `context(C) R.(P) -> T` is the plain `$Fn` with the context values first (Parser's `CtxRecvFnTypes`).

## Where features live (copy these patterns)

| feature | how it is implemented |
|---|---|
| top-level decls | `Parser.program()` dispatch on the first token; unknown -> "unexpected top-level token" |
| class bodies | `Parser.classDecl` / `classBody` / `members`; secondary ctors lowered by `lowerSecondaries` |
| nested classes | parsed in class bodies, hoisted to top level with mangled names (`hoisted`, `resolveNested`; outer access through `outer$`) |
| local declarations | `Parser.localDecl` -> `LocalDeclS`; `liftLocals` hoists non-capturing local functions (top level, or a method of the enclosing class) and local classes/objects/interfaces, and turns capturing local functions into lambda `val`s; a hoisted function is renamed away from a top-level property of its name, and calls it cannot take (`FunD.takesArgs`) stay on the property |
| objects / companions | `objectDecl`; lazy singletons via generated `$init$N` / `$get$N` and globals `$o$N` (end of `program()`) |
| extensions | `function()` reads `Recv.` receivers; `resolveExtensions` turns them into functions/methods; member extensions -> `mext$f` (`memberExt`; `$this_ext` is the extension receiver, tried before the dispatch receiver in `genNamedCall`; companion ones found by `companionMext` through `NestedClasses`); local operator extensions are lifted by `liftLocals` under their own name |
| property accessors | `getter` / `accessors` -> hidden `$prop$x` methods |
| delegation `by` | class delegation: `Parser.superList` adds a hidden field `$by$I`, `implementIfaceProps` the forwarders; delegated properties: `Parser.delegated` (field/global `$dg$x` = `d.$provideDelegate(thisRef, null)`, accessors call `getValue`/`setValue`); the backend resolves `$provideDelegate` and property-reference `getValue`/`setValue` in `method`, and types an untyped delegated `var`'s setter from its getter (`GETTER_TYPE` in `inferReturnTypes`) |
| enums | `classDecl(isEnum = true)`, `enumGlobals`, statics rewritten by `rewriteStatics` (Generics.kt) |
| data classes | `Parser.dataClass` generates equals/hashCode/toString/componentN/copy as AST |
| destructuring | `val (a, b)` / `val [a, b]` / `[val a, var b]`, `for ([i, v] in ...)` and lambda `{ [a, b] -> }` lowered in `Parser.stmt` / `block(lambda = true)` to a `$dN` temp plus `componentN` locals (`destructEntries`, `destructVars`; `_` skipped, `` `_` `` is a real name); by name, the locals read properties: always in the full form `(val a, var x = b)`, and in the short form of a program that renames in one (`val (x = b)`, `nameBasedShortForms` in Destructuring.kt, like `-Xname-based-destructuring=complete`); `for` over a class `rangeTo` uses its `iterator()` (`genFor`) |
| typed loop variable | `for (x: T in xs)` lowered in `Parser.stmt` to a loop over a `$dN` temp whose body starts with `val x: T = $dN` |
| multi-index | `a[i, j]` parses to `a.get(i, j)` (`multiIdx`); `a[i, j] op= v` -> `multiIndexAssign`; `a[i, j]++` / `++a[i, j]` as expressions: `onceRecv` + `assign` via `multiIndexGet`; `set(vararg k, value)` takes the last argument as value (`packVararg`) |
| generics | classes/interfaces monomorphized in `compileGenerics` (`Box<Int>` -> `Box$Int`, `Subst`); generic functions per call in `genGenericCall`; instances discovered via `NeedInstance` / `NeedClass` / `NeedIface` exceptions that restart codegen |
| `do` loops | the condition sees what the body declares: `NativeBackend.genBlockBody` generates it in the scope of the body (`DoCond`); a `continue` releases the other locals and keeps those that the condition reads; rewrites copy it as the last statement of the body (`doScope`, `doLoop`) |
| lambdas / closures | `NativeBackend.genLambda`: free vars from `Uses`, captured values become fields of a generated class `$LamN` implementing `$Fn...`; captured `var`s are boxed into `$Ref<T>` by `boxCapturedVars`, which resolves every use to the nearest declaration, so a parameter, loop variable or local of the same name keeps its own value; a captured `Int?` keeps a nullable field (`capRef`) |
| fun interfaces / SAM | `Parser.samLower`: wrapper class `I$Sam` holding the function value; lambda literals wrapped in the parser, other function values in `NativeBackend.samConvert` (from `coerce`), lambdas whose parameter type is only known per receiver typed by `samSig`; function-type supers via `Parser.fnSuperDecl` + `Generics.ensure` |
| callable refs `::f` | `genRef` / `genRef0` (UnE "::"); type arguments of a type-name receiver (`Array<String>::f`) in `RefTypeArgs`; generic members take their parameter types from the expected type (`refExpected`) |
| `Unit` as a value | no value in results (`Ty.Unit`), a constant `i1` where it is stored (`Ty.UnitV`), and as `Any` or `Unit?` the static object `@rt_unit_sentinel`, which is never freed (`unitObject`); `is Unit` and `=== Unit` compare pointers |
| arrays | primitive arrays are `Ty.Arr` (`rt_arr_new`: length, then elements), `Array<T>` is `Ty.ListTy`; constructors and `xArrayOf` in `genNamedCall` (`initLoop`, `initByValue` for `XArray(n, f)`, `spreadBlock` for `*xs` mixed with items, also in `packVararg`); more API in `Prelude.kt` (`ARRAY_EXT`, `ARRAY_MORE`) |
| function-type supertypes | `class C : (Int) -> Int`, `object O : Int.() -> String`, `interface I : (String) -> String`: `Parser.fnSuper` records `$Fn`/`$FnR` with its type arguments; `classSupers` resolves them (with the twin); an interface gets an abstract `invoke` |
| anonymous functions | `fun R.(p) = ...` in `primary()` is declared as a function `$afN` (local, or top level outside bodies) and used as `R::$afN`; with `context(...)` the reference takes the context values first; `l@ fun` labels its `return@l` |
| calls | `genCall` -> `genNamedCall` (functions, constructors, built-ins) / `method` (receiver calls) / `invokeFn` (function values); default and named args `normalize`, varargs `packVararg`; named arguments with side effects are stored in source order first (`callInSourceOrder` in the parser, `superInit` for the super call of a class) |
| type checks | `isCheck`, `genAs`, smart casts `smartCasts` / `applyCasts` |
| star projections | `StarProjections.kt`: `starParams` makes `fun f(b: Box<*>)` generic over the star (compiled per instance); `starArgs` fills the stars of a cast, check or local variable from the static type of the value. Everywhere else (a result, a property, a list of different boxes, a cast from `Any`) `Box<*>` is a type of its own, `StarTypes.kt`: an interface `Star$$Box` that every `Box<T>` of the program implements with forwarding methods `$star$m`, whose results of the type `T` are `Any?`. It has the members that take no `T`; a result type that the declaration leaves out comes from the instances (`needStarMember`). `G<*, Int>` outside parameters and casts is an error |
| linked type parameters | `LinkedTypeParams.kt`: in `take(src())` with `fun <X> take(g: G<X>)` and `fun <Y : Any> src(): G<Y>` only the call ties X to Y. Both take the types that the other arguments or the expected type give, or else the narrowest declared bound; `genGenericCall` and the builder inference ask for them with `withLinkedTypes` |
| exceptions | `genTry`, `throwValue`, `unwind` (no C++ EH; status checked after calls in `afterCall`) |
| return type inference | `inferReturnTypes` (expression bodies, retried with the untyped properties until all have a type); when it is stuck, `cause` finds the first real error, or the recursive declaration -> "needs an explicit return type" |
| stdlib methods | built-in methods on String/List/Map/arrays are hand-written cases in `method`, `listLambda`, `genNamedCall`; or Kotlin code in `Prelude.kt` (preferred for new API when performance is not critical) |
| contracts | `contract { }` of `kotlin.contracts` is no part of the body (`Parser.functionBlock`): `returns...() implies c` is kept by the line of the function (`Contracts`) and `contractCasts` puts the arguments of a call into `c`, for `smartCasts`; `callsInPlace` is skipped |
| runtime | `runtime/runtime.c` (`rt_*`: strings, lists, maps, printing); memory manager behind `native/gc/c/zgc.h` |

## Strings, shifts, and literals

Strings are UTF-8 C strings. `length`, `s[i]`, and `for (c in s)` count and yield bytes, not UTF-16 code
units. `hashCode` is the Kotlin UTF-16 hash (`rt_str_hash`); `compareTo` is bytewise for non-ASCII
(`rt_str_cmp`). This is not a switch: there is no flag to select UTF-16 indexing. `s[i]` outside
`0 until length` throws `IndexOutOfBoundsException` when the program uses exceptions, and otherwise calls
`rt_oob` (the same path as an array index).

`shl` / `shr` / `ushr` keep the value's width. `UInt` and `ULong` shifts are logical; `Int.shr` / `Long.shr`
are arithmetic; `ushr` is logical. The count is masked with 31 or 63 (`INT_SHIFT_MASK`, `LONG_SHIFT_MASK`).

Numeric literals that are not valid (`0xGG`, `0b102`, `0b`, `1.0e`) are a `CompileError`. A signed integer literal must fit in
`Long` even with an explicit `L` suffix. Unsigned literals may use the full `ULong` range. Underscores must
separate digits within the same part of a number (`1.0e1_0` is valid, `1.0e_1` and `0x_FF` are errors).
A call argument list needs a comma between arguments
(`println(1 _0)` is an error, not a second argument). `print` and `println` take at most one argument.
A character literal requires one character or escape followed by a closing quote. A missing quote or an
unescaped line break is a compile error on the opening line.
A `${...}` template skips nested `/* */` comments, so a `}` inside one does not end the template.
Each template must contain exactly one expression. Extra tokens such as the second number in `${1 2}` are a
compile error. Template expressions recognize the enclosing file's `infix` functions, including in raw and nested strings.

A combined binding file (`//@zk` / `// kx:kn-begin`) may use CRLF; the `\r` is stripped before the markers
are matched. See [ffi.md](ffi.md) for kxbindgen (`--strings` follows a typedef of `const char *`).

## How to add a feature

1. Reproduce: pick a failing upstream test from `compiler/tests/upstream/manifest.json` (status `UNSUPPORTED`, field
   `detail` holds the first error). Run it directly:
   `compiler/build/zkotlinc.kexe /tmp/t.kt -o /tmp/t && /tmp/t` (box tests need a `main` calling `box()`;
   `run.py` adds it - see `DRIVER` in `compiler/tests/upstream/run.py`).
2. Prefer desugaring in `Parser.kt` (or a rewrite pass like `rewriteStatics`) into constructs the backend already
   supports; touch NativeBackend only when a new runtime representation is needed.
3. Add a golden test `compiler/tests/<feature>.kt` + `.out` (own test; upstream tests are never modified).
4. If the feature allocates, add a leak test in `compiler/tests/leaks/` or make sure existing ones cover it.
5. Regression (all must hold before merging):
   - `compiler/build.sh && compiler/test.sh` -> `ALL PASSED` (golden, bench checksums, leak count, ASan, macOS `leaks`, GC tests);
   - `python3 compiler/tests/upstream/import.py --no-fetch --jobs 8` -> PASS must not drop, MISCOMPILE and
     COMPILER_CRASH must not grow (counts printed at the end, stored in `manifest.json`; newly passing upstream tests
     are copied into `compiler/tests/upstream/{box,native}` - commit them with the manifest);
   - `cd bench && ./nkbench.sh <name>` -> within noise of main (one result file per benchmark in `bench/results/nk/<case>.json`).
     The published Kotlin/Native comparison can also be rerun with zbmk: [`docs/benchmarks/ZBMK.md`](../../docs/benchmarks/ZBMK.md).
6. One feature per PR, branched from fresh `main`; PR body: `Closes #N`, tests newly passing, new totals.

## Ranking what to do next

`compiler/tests/upstream/report.py` summarizes the manifest. The roadmap issue [#22](https://github.com/pyrlyn/zkotlin/issues/22) (label `upstream-feature`) ranks
missing features by the number of UNSUPPORTED upstream tests whose first error they cause. Counts are lower bounds:
a test may hit a second missing feature after the first one is fixed.
