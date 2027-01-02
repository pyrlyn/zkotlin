---
title: Modules
tags:
  - zkotlin
  - module
---

# Modules

One section per top-level part of the repository: what it is for, where to start reading, and what
it depends on. How the parts work together is in [Architecture](Architecture.md).

## `compiler/src`: the compiler

Kotlin sources of `zkotlinc`, package `zkotlin`, built with Kotlin/Native by
[`compiler/build.sh`](../compiler/build.sh).

| Path | Purpose |
| --- | --- |
| [`Pipeline.kt`](../compiler/src/Pipeline.kt) | `compileToIr`: source text to LLVM IR. The entry point shared by the driver and the JVM build. |
| [`CompilationContext.kt`](../compiler/src/CompilationContext.kt) | Mutable state owned by one compilation. The pipeline is single-threaded. |
| [`frontend/`](../compiler/src/frontend) | `Lexer.kt`, `Parser.kt` (AST in `Ast.kt`, types in `Types.kt`), `Prelude.kt` and `Kotlinx.kt` (library code in Kotlin, merged when used), `ArgumentOrder.kt` (source order of named arguments), `Uses.kt` (last-use analysis), `CombinedBindings.kt` (combined binding files). |
| [`backend/Backend.kt`](../compiler/src/backend/Backend.kt) | The `Target` enum: `native`, `js`, `wasm`, `jvm`, `dotnet`. |
| [`backend/native/`](../compiler/src/backend/native) | `NativeBackend.kt` (type checking and IR emission), `Generics.kt` (monomorphization), `StarProjections.kt` and `StarTypes.kt` (`Box<*>`), `LinkedTypeParams.kt` (type parameters of nested generic calls), `SettledFunctions.kt` (functions that later generation passes skip), `NativeRc.kt`, `NativeArc.kt` and `ArcOpt.kt` (reference counting and ARC), `NativeCoroutines.kt`, `NativeDebug.kt`, `LlvmTarget.kt` and the Wasm-specific passes. |
| [`backend/js/`](../compiler/src/backend/js) | `LlParser.kt`, `JsGen.kt`, `JsBackend.kt`: LLVM IR to JavaScript. |
| [`backend/jvm/`](../compiler/src/backend/jvm) | `LlvmIr.kt` (IR parser, shared with the .NET backend), `JvmBackend.kt`, `LoopOutline.kt`, `ClassFile.kt`. |
| [`backend/dotnet/`](../compiler/src/backend/dotnet) | `ClrCoroutines.kt`, `CilBackend.kt`, `CilDebug.kt`: LLVM IR to CIL. |
| [`driver/`](../compiler/src/driver) | `Main.kt` (command line and the native and Wasm link), `Toolchain.kt` (tool discovery), `Process.kt` (spawning tools), `JsDriver.kt`, `JvmLink.kt`, `DotnetLink.kt`. |

Depends on: Kotlin/Native to build; at run time on clang, LLVM `opt`, and per target on Zig, Java or
the .NET SDK ([Build](Build.md)). Detailed map:
[compiler architecture](../compiler/docs/ARCHITECTURE.md).

## `compiler/runtime`: runtimes of compiled programs

| Path | Purpose |
| --- | --- |
| [`runtime.c`](../compiler/runtime/runtime.c), [`kxfmt.h`](../compiler/runtime/kxfmt.h) | The C runtime linked into every native, Wasm, JS and JVM program (`rt_*`: strings, lists, maps, printing) and its number formatting. |
| [`arc/`](../compiler/runtime/arc) | The ARC runtime in Zig, with the C ABI header `include/zkarc.h`. See its [README](../compiler/runtime/arc/README.md) and [arc.md](../compiler/docs/arc.md). |
| [`js/`](../compiler/runtime/js) | `libc.c` and `runtime.js` for `--target=js`. |
| [`jvm/`](../compiler/runtime/jvm) | `libc.c` and `KxRt.java` for `--target jvm`. |
| [`dotnet/`](../compiler/runtime/dotnet) | `CilAssembler`, the .NET utility that writes the PE image and PDB, and `memory/`, the managed runtime library (memory, strings, lists, maps, exceptions, formatting). |

## `compiler/interop` and `compiler/tools`

- [`interop/kxproc.def`](../compiler/interop/kxproc.def): cinterop definition for `posix_spawn`,
  used by the driver's process runner.
- [`tools/kxbindgen`](../compiler/tools/kxbindgen): launcher of the binding generator. The generator
  exists as a Python reference (`kxbindgen.py`) and a Kotlin port (`kxbindgen.kt`) compiled by
  ZKotlin; `kxspawn.c` holds the process and file helpers linked only into the generator.
  Documented in [ffi.md](../compiler/docs/ffi.md#kxbindgen).

## `compiler/tests`: test suites

Golden tests are `compiler/tests/<name>.kt` with `<name>.out`. Subdirectories hold the other suites:
`arc`, `cli`, `dotnet`, `driver`, `ffi`, `ir`, `js_gc`, `leaks`, `linux-arm64`, `perf`, `reference`,
`runtime`, `upstream` and `wasm`. [`compiler/test.sh`](../compiler/test.sh) runs most of them. See
[testing.md](testing.md) and the [upstream tests README](../compiler/tests/upstream/README.md).

## `native/gc`: collector integration

Pins [pyrlyn/zgc](https://github.com/pyrlyn/zgc) in
[`build.zig.zon`](../native/gc/build.zig.zon). [`ensure_pkg.sh`](../native/gc/ensure_pkg.sh) fetches
the package once and writes the `native/gc/zig` and `native/gc/c/<collector>` symlinks (not in git)
that the compiler and the tests expect. `build.zig` has the `prepare` and `smoke` steps. `c/tests`
and `c/bench` hold the GC tests and benchmarks that run from this repository. See the
[README](../native/gc/README.md) and [PROVENANCE.md](../native/gc/PROVENANCE.md).

Depends on: Zig 0.17.1.

## `bin`: launchers

[`bin/zkotlinc`](../bin/zkotlinc) builds the compiler on first use, prepares the collector or ARC
archives for the given options and runs `compiler/build/zkotlinc.kexe`.
`bin/zkotlinc --gc-libs-only [options]` only builds the archives. `bin/newkotlinc` is a deprecated
alias. Options are in [usage.md](usage.md).

## `bench`: benchmarks

The same workloads written in Rust, Zig and Kotlin (`bench/rust`, `bench/zig`, `bench/kotlin` for
`sum`, and `bench/cases/<case>` for the rest), build and run scripts (`build.sh`, `run.sh`,
`round.sh`, `summarize.sh`, `nkbench.sh`, `allocbench.sh`), suites for one area each (`arc`, `ffi`,
`gc`, `jvm`, `wasm`, `vs_kn`) and committed results under `bench/results`. See
[benchmarks.md](benchmarks.md) and the [results table](../bench/table.md).

## `docs/benchmarks`, `scripts`, `suites`: published comparison and zbmk

- [`docs/benchmarks/`](benchmarks): `results.json`, `summary.csv` and the charts of the ZKotlin vs
  Kotlin/Native comparison shown in the README, with the scripts that draw them.
- [`scripts/zbmk_bench.py`](../scripts/zbmk_bench.py): installs the pinned zbmk and pyrlyn-charts
  and runs the `mise` tasks `bench`, `bench-charts`, `bench-validate` and `bench-smoke`. The other
  `scripts/test_*.py` files are its unit tests, plus `test_docs.py`, which checks relative links
  in a few documents.
- [`suites/`](../suites): the zbmk suite definitions `vs-kotlin-native.toml` and `smoke.toml`.

See [ZBMK.md](benchmarks/ZBMK.md).

## `mutation`: mutation testing of the runtime and the compiler

`mutate.py` and `run-gc.sh` mutate C sources in a private copy and run the GC test suite against
it. `jvm/` is a Gradle project that compiles `compiler/src` (without `driver/`) for the JVM and
runs PIT on it. See the [README](../mutation/README.md).

Depends on: JDK 21 and Gradle for `jvm/`.

## `zpit`: mutation testing on LLVM IR

A Zig program (`zpit/src`) that mutates the LLVM IR `zkotlinc` emits, relinks and runs each mutant
and reports which mutants the tests did not notice. `run_kt.sh` applies it to a golden test;
`ci.sh` is the score gate CI runs. See the [README](../zpit/README.md) and
[DESIGN.md](../zpit/DESIGN.md).

Depends on: Zig 0.17.1 and the LLVM tools `llvm-as`, `lli` and `opt`.

## `brand`

The ZKotlin logo files and their usage notes ([README](../brand/README.md)).
