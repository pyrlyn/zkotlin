---
title: Experimental .NET target
tags:
  - zkotlin
  - reference
---

# Experimental .NET target

What is supported, which files to ship and how to roll back: [support policy](dotnet-support.md).

Roadmap [#253](https://github.com/pyrlyn/zkotlin/issues/253), first slice [CLR01 / #254](https://github.com/pyrlyn/zkotlin/issues/254).

The frontend and all type checking are the existing ZKotlin compiler. Like the JVM and JS
backends, .NET consumes LLVM IR emitted from the shared pipeline rather than duplicating a Kotlin
parser. This is initially the unlinked program IR, not all of the C runtime and collector IR.
The compiler lowers a strict reachable scalar subset into CIL instructions; the package-free
SDK BCL utility uses `System.Reflection.Metadata` to serialize ECMA-335 method bodies, signatures,
type/method definitions, managed entry point, CLI metadata and a PE image. The generated program
does not require the assembler, LLVM, or the native ZKotlin runtime at run time. This is direct
CIL output, not C# source translation or a native executable in a wrapper.

## Build and run

Install/use the stock .NET 10 SDK on PATH for the compiler's assembly step. The SDK resolves only
its local framework packs; the utility has no NuGet dependencies and its NuGet.Config clears remote
sources. No ilasm is required (not installed with the tested SDK). The program requires an installed
.NET 10 runtime. Existing Kotlin/Native compiler bootstrap requirements are unchanged.

```sh
bin/zkotlinc --target dotnet compiler/tests/dotnet/scalar.kt -o ./scalar.dll
dotnet ./scalar.dll
```

The output, `scalar.runtimeconfig.json`, `scalar.deps.json` and `scalar.pdb` must all have unused paths.
The compiler creates each file exclusively. Temporary assembler project/build artifacts are private to the
invocation and disposed after completion. Publication is not a production
transaction across a crash; failure before publication (including unsupported lowering) creates no
DLL, sidecar or PDB. If a concurrent writer claims the DLL pathname between exclusive publication
of the sidecars and DLL, the newly created sidecars are deliberately retained rather than deleting
a public pathname that may have been replaced. `-S` still emits the shared LLVM IR rather than CIL. Native collector/linking,
`--minify` and optimization-tool options are not supported in this first CLR lane. Debug locations are the
Portable PDB described under CLR11.
`bin/zkotlinc` bypasses native GC setup for the dotnet target.
A newline is U+000A via `Console.Write(char)` on every host. `Console.WriteLine` would follow
`Environment.NewLine`, so the same program would print CR LF on Windows and LF on Unix.
The entry point and the initializer set `Console.OutputEncoding` to UTF-8 before any print, so
non-ASCII text does not follow the host code page. That encoding's preamble is empty.

## Compatibility matrix

`compiler/tests/dotnet/matrix.py` prints one verdict per case, prefixed by the host:

`PASS`, `UNSUPPORTED` (the compiler rejected the program and published nothing), `MISCOMPILE`
(stdout, exit, or acceptance disagreed with the verdict), or `CRASH` (the compiler or the runtime
aborted, or the PE/CLI metadata is invalid). The expected verdicts are `compiler/tests/dotnet/matrix.txt`.
Upstream box tests are read only; a `main` that prints `box()` is added on a temporary copy.

Linux x86_64, Linux arm64, and macOS arm64 compile and execute the matrix. macOS x86_64 executes
the arm64-produced assemblies with the x64 runtime under Rosetta. Windows x86_64 executes the
assemblies produced on Linux x86_64. A missing `dotnet` fails the job. An unsupported host is
`UNSUPPORTED` and a failure, not a skipped pass.

`compiler/tests/dotnet/pecheck.py` checks the DOS and PE headers, the CLI runtime header, the
IL-only flag, and the BSJB metadata root. A program assembly must name an entry point.

## Initial support and conservative boundary

- Executable entry calls source global initializer and `k.main()` in order. Only `Unit` no-argument
  main is supported. The native leak-check/argv wrapper is not translated.
- CLR01: reachable scalar integer SSA, nonescaping entry-block scalar allocas, direct calls,
  arithmetic and comparisons, conditional/unconditional branches, return, and static UTF-8
  print literals / signed integer print / newline.
- CLR02: scalar integer bit patterns (i1/i8/i16/i32/i64), signed/unsigned comparisons, casts,
  shifts and guarded division/remainder; scalar Float/Double arithmetic and all LLVM floating
  comparisons, integer-to-float and Float/Double casts, and frontend saturating conversions to
  32/64-bit signed or unsigned integers. Float formatting itself is not implemented yet.
- Phi values are copied on predecessor edges through distinct scratch locals (including parallel
  cycles); select and sparse switches preserve the edge semantics. Every label/transfer has an
  empty CLI evaluation stack. The assembler validates instruction stack types and computes the
  actual per-method maxstack. No native references enter managed locals.
- The frontend's exact arithmetic-zero error guard throws a managed System.ArithmeticException
  with message "/ by zero". This is not yet general Kotlin exception handling, catch matching or
  native error-output equivalence. The frontend's signed MIN/-1 overflow guard remains intact.
- CLR03's first slices materialize directly used defined scalar globals as private static CLI
  fields, and support a checked logical heap pointer subset via the managed runtime helper.
  Constant definitions are initialized before the Kotlin initialization routine (which may call
  scalar functions with side effects); direct mutable global loads/stores are supported.
  Explicit `rt_alloc` / `rt_free`, scalar/ptr memory loads and stores, signed checked GEP,
  null/equality, pointer select/phi and direct calls are supported on the logical heap.
  Memory-bearing programs additionally require the `ZKotlin.Runtime.<hash>.dll` they name as a
  sidecar. The logical handle does not represent a host address. Reachable aggregate and
  address-taken scalar globals share one rooted logical allocation with typed direct aliases;
  initializers and constant pointer relocations are installed before source initialization and
  constants are frozen against writes. Address-taken, aggregate and dynamic stack
  allocas use checked rooted frame allocations and a private CLI finally region
  for normal return/exception cleanup (not general Kotlin EH). Undefined externals, writes to
  constants, arbitrary integer/pointer casts, atomic and volatile
  accesses, closures, managed object
  graph, native FFI and other runtime functions are **not** yet supported.
  Prelude exception records are supported; custom exception classes are not.
- CLR04 first slice supports all frontend primitive array kinds on the same checked logical
  memory ABI: the native-compatible refcount/length/elements header, alias retain/release,
  zero-length/zero-fill, indexing/iteration/assignment and bounds guards. Invalid source array
  indices throw a managed IndexOutOfRangeException with index and length, and negative sizes
  throw ArgumentException. A program that contains `try` catches those failures
  instead; see CLR05.
- CLR04 string slice follows the native frontend's UTF-8 C-string representation, not
  stock Kotlin's UTF-16 length/indexing. Supports static/owned strings, null, retain/release,
  byte length/index, native hash/comparison, substring, interpolation/concat and StringBuilder
  with integer/unsigned/boolean/char/Float/Double append and raw byte output. The
  Float/Double formatting follows the native formatter's exact half-even midpoint contract,
  including signed zero, infinities, NaN, subnormals and notation boundaries; 20,026
  deterministic bit-pattern outputs match the independent native C formatter byte-for-byte. Embedded NUL terminates the
  C-string contract, while builder length counts its bytes. Invalid source String literal
  surrogates retain frontend replacement bytes; Char append/print retains native raw UTF-8
  surrogate bytes. See [string compatibility details](dotnet-memory.md).
- CLR04 reference/packed-vararg slice uses the frontend's List ABI for scalar element slots
  and nullable String references. The backend permits only a one-use local SSA bridge from
  a pointer to a List add/set slot and vice versa from List get/set; arbitrary pointer/integer
  conversion still fails. The managed runtime separates scalar/String List kinds, validates
  live references, transfers ownership on add/set, borrows on get, and releases owned
  elements on the final list release. Source `Array<Int>`, `Array<String>`, `Array<String?>`,
  empty arrays, vararg/spread, mutation and aliasing match stock JVM and native on the
  differential fixture. Bounds are real managed failures. CLR08 extends the same ABI to
  object, nested-list and map elements.
- CLR05 keeps the terminal projection for programs that do not contain `try`: explicit
  standard exception names, arithmetic and null guards, and dynamic panic still become
  BCL exceptions and end the process. A program that contains `try` opts into checked
  exception records automatically. There is no separate flag and no way to turn the
  records on for another target. `--target dotnet` is the switch; other targets ignore
  the record ABI and keep native vtable objects.
- Each prelude exception is four little-endian 64-bit words: refcount, class id, owned
  message handle, owned cause handle. `CancellationException`, `TimeoutCancellationException` and
  `ClosedReceiveChannelException` are the same record, under `IllegalStateException`. `KxFlowAbort` adds one word, the tag
  `take` and `first` compare. `throw` stores the record in `@rt_exc`. `catch`
  selects with a class-id walk, not a CLI catch handler, so a host failure (out of memory,
  a bad logical pointer) is not source-catchable. `finally`, and `return` / `break` /
  `continue` that leave a `try`, run the frontend's cleanup CFG. Private CLI finally
  regions stay limited to logical stack frames.
- After global initialization and after `main`, the entry calls `k.uncaught` when that
  function exists. It clears `@rt_exc` and only then performs the real CLR throw, copying
  the message first and releasing the record and its cause chain. Message and cause fields
  are immutable. Custom `Throwable` subclasses fail closed at compile time. Uncaught BCL
  type names differ from the Kotlin names (`IllegalStateException` becomes
  `InvalidOperationException`). A null message stays a null CLR message, not the wording
  the CLR would invent for `new Exception()`.
- CLR06 replaces the native vtable word with a class id for `--target dotnet`. Constructors,
  field layout, static initialization, objects, companion objects, data classes, enums and
  unboxed value classes use that record. A virtual or interface call compares the id and
  calls the concrete method directly. `===` on class instances compares the logical handles.
  Boxing is checked with `is` and `as`; `Any === Any` stays rejected, the same as the native
  frontend. The assembly lists each class as an empty public type;
  the instance is not a CLI object and the assembly has no PInvoke. There is no separate switch:
  `--target dotnet` enables the record ABI and every other target keeps vtables.
- Cycles between class records are not collected. Custom exception classes stay rejected.
- CLR07 keeps the shared frontend's monomorphization. There is no CLI generic and no
  target-specific frontend copy. `Box<T>` becomes a concrete class such as `Box$Int`, and a
  generic function is one instance per call. Closures are classes named `$Lam...` that
  implement the function-type interface; a captured `var` is a `$Ref$T` box. A function-typed
  call, a SAM wrapper (`Adder$Sam`) and a callable reference (`::f`, `String::length`,
  `"hi"::plus`, recorded as `$PRef...`) compare the class id and call the concrete method,
  the same way a virtual call does. On an earlier pass the dispatch table can be empty,
  because those classes are discovered while the call is compiled; that pass is discarded.
  Constructing a class with an unimplemented method is a compile error.
  A finished program that reaches a call with no implementor panics. `inline` / `reified`
  `is` and `as` are the concrete checks of the instance. Metadata type names may start with `$`.
- CLR08 keeps the frontend's List, HashSet, Map and range classes. There is no separate
  collection runtime and no C library linked into the process. Scalar lists stay raw slots.
  A reference list's kind is chosen by the element release callback: strings, class records,
  nested lists, or maps. Add and set transfer ownership; get is borrowed; a shared list
  (refcount above one) does not release its elements. The final release of an object list
  or of object map values calls `@reld.Any`, which the entry installs before global init.
  Maps are insertion-ordered. Keys are Int, Long, Char, or String; string keys are retained
  and compared by content. A missing `get` throws, and `getOrDefault` is the defaulting
  operation. Iteration walks entry positions and skips holes left by `remove`, so later
  indices of surviving entries stay put. Enum `values()` and `entries` are the object list
  `E$values`. Ranges are the ordinary prelude classes. `@Serializable` encoding and the
  collector's list/map traversal are not part of this slice; a cycle through a collection
  is not collected. See the [managed memory ABI design](dotnet-memory.md).
- CLR09 keeps the presplit LLVM coroutine the native backend already emits. `ClrCoroutines` splits
  it into one logical-heap frame and a resume function before CIL lowering. The frame holds the
  state, a done flag, the parameters and any value that must survive a suspend. `llvm.coro.resume`,
  `llvm.coro.destroy` and `llvm.coro.done` become direct calls; destroy is the sized free. This is
  not a `System.Threading.Tasks.Task` and not an OS thread. The kotlinx scheduler stays
  single-threaded: cancellation resumes the coroutine so its own `catch` and `finally` run, and
  `delay` advances a virtual clock. An atomic or volatile load or store is the plain access.
  Compare-exchange, an atomic read-modify-write and a fence stay rejected. The frame is not a
  second garbage collector; retain and release in the IR stay as they are.
- CLR10 publishes the program as assembly `ZKotlinProgram` 1.0.0.0. Reachable public top-level functions
  become static methods on `Program` (`ZKotlin.Program` if Kotlin defines a class named `Program`).
  The type initializer sets up globals once, even when a C# caller invokes an export before `Main`.
  Overloads share the Kotlin name and must have distinct CLI parameter types. The compiler rejects
  ambiguous exports, including methods differing only by return type. Private and internal
  functions and compiler helpers stay assembly-visible. `external fun
  System_Math_Abs` and `System_Math_AbsLong` are MemberRefs to `System.Math.Abs` on `System.Runtime`
  10.0.0.0; any other external function is rejected and no PInvoke is emitted. The module id is a
  hash of the CIL, so a program that does not use the private memory runtime publishes byte-identical
  DLL, runtimeconfig and `deps.json` on a second compile. The manifest names `Microsoft.NETCore.App`
  10.0.0 and, when memory is used, the private runtime assembly. The host still launches from the
  DLL and runtimeconfig alone. A memory program's private runtime is named after its sources and the
  SDK version, so those images are byte-identical as well (CLR14).
  The translation rejects any unsupported reachable instruction or incompatible operand instead of
  silently emitting invalid code. Wider standard-library formatting is not established; no performance
  claims are made yet.
- CLR11 writes a Portable PDB beside the DLL. The shared frontend's line tables are bound after
  coroutine splitting: a `loc` directive records the Kotlin line at an instruction boundary, a
  parameter named in the IR becomes a CLI parameter name, and a source-named scalar local becomes
  a method-wide local in the PDB. A line of 0 is a hidden sequence point, used for compiler and
  library code that has no location in the user's file. The document checksum is SHA-256 of the
  source bytes and the PDB content id is a hash of the PDB blobs. The COFF timestamp is zero. The
  debug-directory timestamp is that content id's stamp, not the clock: a zero stamp makes the runtime
  omit source lines. A scalar program's DLL and PDB are byte-identical on a second compile.
  The CodeView entry names the published PDB file, not an absolute path. Invalid debug metadata
  (a dangling location, a line outside 1..0xFEEFEE, a path that does not match the source, a
  checksum that is not 32 bytes) fails the compile and publishes nothing. SourceLink is omitted:
  the published files must not embed a repository URL or commit id. A throw that the lowering
  emits at the user instruction (division by zero, a bounds check, a throw in a program with no
  `try`) keeps that instruction's sequence point. A program that contains `try` still rethrows
  from the shared uncaught path, so that stack trace does not name the original line.

The shared LLVM parser historically only consumed linked/optimized IR on JVM; raw program IR
includes external globals with no initializer. The parser now tracks the current global's
external linkage directly instead of guessing from preceding tokens. Existing optimized-JVM
regression tests still gate integration.

## Validation

`compiler/tests/dotnet/run.sh` compiles Kotlin fixtures through the actual driver, launches the
managed DLL with dotnet, checks scalar, CFG, numeric, scalar globals, explicit heap, pointer globals, all primitive array kinds, strings/Unicode/raw bytes, floating formatting, reference arrays/varargs, arithmetic-zero cases, source try/catch/finally, class dispatch, monomorphized generics, closures, SAM and callable references, lists, sets, maps, ranges and enum values, and single-threaded coroutines (yield, virtual delay, cancellation, a value live across suspend) against the native stdout, validates independent sidecar publication and clean-directory execution, and requires unsupported
native calls and custom exception classes to fail without a DLL/sidecar. The interop fixture checks public overload exports, a second export, assembly-only compiler methods, `System.Math.Abs` member refs, framework assembly identity 10.0.0.0 with token `b03f5f7f11d50a3a`, a C# caller, a rejected external signature, and byte-identical DLL, runtimeconfig, dependency manifest and Portable PDB. The debug fixture checks a sequence point, a parameter, a local, the source checksum, a non-zero debug-directory timestamp, the absence of SourceLink, and a stack trace that names the Kotlin file and line. An invalid document checksum or a sequence point with no following instruction publishes neither DLL nor PDB. The class fixture and the generics fixture are also checked with `System.Reflection.Metadata`: the Kotlin type names are present (including `$Lam`, `$Ref` and `$PRef` classes), those types have no fields or methods, a second compile prints the same names, and the assembly has no PInvoke. A reduced set of unmodified upstream box tests is copied, given a temporary `main`, and must print `OK`. The success fixture
is also compiled with the native backend (`--alloc malloc`) and the two stdouts must match.
The compiler CI lanes install .NET 10 and run the tests on Linux x86_64, Linux arm64, macOS arm64,
macOS x86_64, and Windows x86_64 without skipping unavailable CLR execution. The JVM testing lane separately uses .NET 10 to
execute raw LLVM cyclic-phi, sparse-switch/select and floating predicate fixtures as real managed PE.
Full native/JS/JVM/Wasm/upstream regressions remain required before merge.

### Historical CLR01 proof

On macOS arm64, .NET SDK 10.0.403 compiled the BCL assembly utility offline (0 warnings,
0 errors). A preexisting ZKotlin compiler binary (SHA-256
`06a9b71ef02c576784162e2c3f451f88399fb561347365fc9eb3e1246e2a5fde`; its checkout HEAD
`55eaa997c1c9d17d68666cef9d29b64a904be0b7`) emitted the fixture's raw LLVM with `-S`.
The new Kotlin `CilBackend` and shared `LlvmIr` parser were compiled separately with
Kotlin/JVM 2.4.21, passed that IR through the new CIL writer and produced a 2,560-byte managed
PE/CLI DLL. Stock .NET executed it: `OK`, `20`, `2147483647`, `-9223372036854775808`.
Complete stdout matched a separate stock Kotlin/JVM 2.4.21 compilation. The array fixture
failed with `dotnet: unsupported scalar type ptr` before producing a CIL stream or DLL.

The integrated K/N CLI and all four compiler CI jobs were later verified on the final CLR01 PR
[#268](https://github.com/pyrlyn/zkotlin/pull/268) ([CI](https://github.com/pyrlyn/zkotlin/actions/runs/47163223546));
CLR01 was merged and #254 closed. CLR02 was also merged in [#269](https://github.com/pyrlyn/zkotlin/pull/269)
([CI](https://github.com/pyrlyn/zkotlin/actions/runs/47228340189)); #255 is closed. CLR03 was merged
in [#270](https://github.com/pyrlyn/zkotlin/pull/270) ([CI](https://github.com/pyrlyn/zkotlin/actions/runs/47267788670)); #256 closed. CLR04 was merged in [#271](https://github.com/pyrlyn/zkotlin/pull/271); #257 is closed. CLR05 was merged in [#279](https://github.com/pyrlyn/zkotlin/pull/279); #258 is closed. CLR06 was merged in [#280](https://github.com/pyrlyn/zkotlin/pull/280); #259 is closed. CLR07 was merged in [#283](https://github.com/pyrlyn/zkotlin/pull/283); #260 is closed. CLR08 was merged in [#284](https://github.com/pyrlyn/zkotlin/pull/284); #261 is closed. CLR09 was merged in [#285](https://github.com/pyrlyn/zkotlin/pull/285); #262 is closed. The roadmap #253 remains open. CLR10 was merged in [#286](https://github.com/pyrlyn/zkotlin/pull/286); #263 is closed. CLR11 was merged in [#291](https://github.com/pyrlyn/zkotlin/pull/291). CLR12 was merged in [#292](https://github.com/pyrlyn/zkotlin/pull/292); #265 is closed. CLR13 (#266) and CLR14 (#267) stay open until their pull requests are merged.

## Measurements

`compiler/tests/dotnet/bench.py` repeats the same two workloads, `scalar` and `list`, and
alternates the CLR, a C# equivalent, the JVM, native, and JS. Each trial records the SHA-256
of the source it compiled. `ZKOTLIN_CLR_PHASES=1` makes the compiler print `frontend_ns`,
`lower_ns`, `assemble_ns`, and `link_ns` on stderr. Those lines are absent unless the variable
is set, and they do not change the assembly.

CLR and C# entries are called twice in one process. A full GC runs before each call and is
outside the timed interval. The first call is cold: it includes the type initializer and JIT.
The second is warm. The
host records allocated bytes, collection counts, and the working set. JVM, native, and JS
times are the whole process. RSS is the peak `VmHWM` sampled while the process is alive.
Artifact bytes include the program, its sidecars, a private runtime DLL when one is published,
and the size of the installed `Microsoft.NETCore.App` 10.0 directory. The script prints every
sample's min, median, max, and spread. It does not rank the targets. JS needs LLVM opt 22 and
node; when either is absent the trial is `toolchain`, which is recorded and is not a pass.
`--rounds` must be at least 2.

## Stages

The roadmap tracks 14 cards with dependencies, acceptance tests and evidence:

- CLR01 executable PE/CIL scalar slice (#254); CLR02 typed eval-stack/CFG/SSA lowering (#255).
- CLR03 pointer/runtime ABI and managed memory (#256); CLR04 arrays and strings (#257);
  CLR05 exceptions (#258).
- CLR06 object/dispatch (#259); CLR07 generics/closures (#260); CLR08 stdlib/collections (#261).
- CLR09 coroutines/concurrency (#262); CLR10 CLR interop/assemblies (#263); CLR11 Portable PDB (#264).
- CLR12 CI/compatibility (#265); CLR13 reproducible speed/size/memory (#266);
  CLR14 release support and hardening (#267).

Do not assume CLR managed objects match the existing LLVM C heap/runtime: measure an explicit
compatibility lane and design rooting/layout barriers before adopting CLR GC. Prefer shared IR
lowering compatible with existing frontend and diagnostics. Benchmark equal checked workloads,
separating compilation, CLR cold startup and warm JIT, distribution dependencies, and peak RSS.
A task closes only after the implementation is actually merged, not when a PR or test becomes green.
