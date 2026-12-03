# Experimental .NET target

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

The output and matching `scalar.runtimeconfig.json` must not already exist in this prototype:
both names are created exclusively. Temporary assembler project/build artifacts are private to the
invocation and disposed after completion. The fresh two-file publication is not a production
transaction across a crash; failure before publication (including unsupported lowering) creates no
DLL or sidecar. If a concurrent writer claims the DLL pathname between exclusive publication
of its sidecar and DLL, the newly created sidecar is deliberately retained rather than deleting
a public pathname that may have been replaced. `-S` still emits the shared LLVM IR rather than CIL. Native collector/linking,
`--minify`, optimization-tool and debug/emit options are not supported in this first CLR lane.
`bin/zkotlinc` bypasses native GC setup for the dotnet target.

## Initial support and conservative boundary

- Executable entry calls source global initializer and `k.main()` in order. Only `Unit` no-argument
  main is supported. Nontrivial global initialization is rejected; the native leak-check/argv
  wrapper is not translated.
- Reachable `Int`, `Long`, comparison-bit SSA, nonescaping entry-block scalar allocas, direct
  calls, add/sub/mul/bitwise, integer comparisons/casts, conditional/unconditional branches, return,
  and static UTF-8 print literals / signed integer print / newline.
- Each instruction leaves the CLI evaluation stack empty except temporarily for its own operands;
  typed SSA values and allocas map to CLI locals. The assembler calculates sufficient maxstack
  for the supported direct call arity. No native references enter managed locals.
- Memory, nonliteral strings, global loads/stores, escaped local pointers, heap allocations,
  arrays, floating point, division/remainder, shifts, phi/select, exceptions, closures, references,
  native FFI and runtime functions other than the explicit print surface are **not** yet supported.
  The translation rejects any unsupported reachable instruction or incompatible operand instead of
  silently emitting invalid code. Source-to-CIL debug mapping and locale-independent formatting
  are not established; no cross-runtime, cross-platform or performance claims are made yet.

The shared LLVM parser historically only consumed linked/optimized IR on JVM; raw program IR
includes external globals with no initializer. The parser now tracks the current global's
external linkage directly instead of guessing from preceding tokens. Existing optimized-JVM
regression tests still gate integration.

## Validation

`compiler/tests/dotnet/run.sh` compiles the Kotlin fixture through the actual driver, launches the
managed DLL with dotnet, checks arithmetic/loop/function/branch output including two overflow
cases, and requires unsupported arrays to fail without producing a DLL/sidecar. The Linux compiler
CI lane installs .NET 10 and runs that test without skipping unavailable CLR execution. Full
native/JS/JVM/Wasm/upstream regressions remain required before merge.

### Local proof and pending integration

On macOS arm64, .NET SDK 10.0.403 compiled the BCL assembly utility offline (0 warnings,
0 errors). A preexisting ZKotlin compiler binary (SHA-256
`06a9b71ef02c576784162e2c3f451f88399fb561347365fc9eb3e1246e2a5fde`; its checkout HEAD
`55eaa997c1c9d17d68666cef9d29b64a904be0b7`) emitted the fixture's raw LLVM with `-S`.
The new Kotlin `CilBackend` and shared `LlvmIr` parser were compiled separately with
Kotlin/JVM 2.4.21, passed that IR through the new CIL writer and produced a 2,560-byte managed
PE/CLI DLL. Stock .NET executed it: `OK`, `20`, `2147483647`, `-9223372036854775808`.
Complete stdout matched a separate stock Kotlin/JVM 2.4.21 compilation. The array fixture
failed with `dotnet: unsupported scalar type ptr` before producing a CIL stream or DLL.

This proves the actual lowering/metadata/CLR slice on real frontend IR, not a full fresh
compiler/driver build: host load was too high for a complete K/N bootstrap, so the integrated
`--target dotnet` CLI, output-path rejection test and native regressions still await CI or
a coordinated local build. Do not close the issue until merge and full validation.

## Stages

The roadmap tracks 14 open cards with dependencies, acceptance tests and evidence:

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
