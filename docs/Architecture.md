---
title: Architecture
tags:
  - zkotlin
  - architecture
---

# Architecture

This note describes the repository as a whole: which components exist and how a program moves
through them. The inside of the compiler (data structures, where each language feature lives, how
to add one) is in the [compiler architecture map](../compiler/docs/ARCHITECTURE.md) and is not
repeated here.

## Components

| Component | Where | Role |
| --- | --- | --- |
| Launcher | [`bin/zkotlinc`](../bin/zkotlinc) | Builds the compiler on first use, materializes the zgc pin, builds the collector or ARC archives the options need, then runs the compiler. |
| Driver | [`compiler/src/driver`](../compiler/src/driver) | Command line, tool discovery, and the per-target link steps. |
| Frontend | [`compiler/src/frontend`](../compiler/src/frontend) | Lexer, parser with most desugaring, prelude and kotlinx subsets, last-use analysis. |
| Native backend | [`compiler/src/backend/native`](../compiler/src/backend/native) | Monomorphization, type checking and LLVM IR text emission; reference-counting and ARC code generation. |
| Managed backends | [`compiler/src/backend/js`](../compiler/src/backend/js), [`jvm`](../compiler/src/backend/jvm), [`dotnet`](../compiler/src/backend/dotnet) | Translate LLVM IR to JavaScript, JVM bytecode or CIL. |
| Runtimes | [`compiler/runtime`](../compiler/runtime) | `runtime.c` for compiled programs, the ARC runtime (Zig), and the support code of the js, jvm and dotnet targets. |
| Collectors | [`native/gc`](../native/gc) | Pin of the pyrlyn/zgc package and the scripts that materialize and build it. |

## Flow of one compile

```mermaid
flowchart TD
    src[Kotlin source file] --> pipe["compileToIr (Pipeline.kt)<br/>Lexer, Parser, prelude and kotlinx merge,<br/>Generics, NativeBackend"]
    pipe --> ir[LLVM IR text]
    ir --> native["native: opt, then clang<br/>+ runtime.c + collector or ARC runtime"]
    ir --> wasm["wasm: same IR for wasm32-wasi,<br/>linked by zig cc"]
    ir --> js["js: llvm-link + opt,<br/>LlParser, JsGen, JsBackend"]
    ir --> jvm["jvm: llvm-link + opt,<br/>LlvmIr, JvmBackend, ClassFile"]
    ir --> clr["dotnet: LlvmIr, ClrCoroutines,<br/>CilBackend, CilAssembler"]
    native --> exe[native executable]
    wasm --> mod[.wasm module]
    js --> jsf[one .js file for node]
    jvm --> jar[executable jar]
    clr --> dll[managed DLL + PDB]
```

1. **Source to IR.** [`compileToIr`](../compiler/src/Pipeline.kt) lexes the source, applies token-level
   rewrites (`suspend fun main`, `@Serializable` serializers), parses, merges the parts of the prelude
   and the kotlinx subsets the program uses, monomorphizes generics and generates LLVM IR. There is
   no separate typed IR: the parser desugars into a smaller AST and the backend type-checks while
   it emits IR.
2. **Native.** The driver runs LLVM `opt` on the IR and links with clang: `runtime.c`, the selected
   collector (a Zig archive `libgc-<name>.a` by default, or the C sources with `--gc-runtime=c`) and
   the allocator. With `--memory=arc` the ARC runtime archive is linked instead of a collector.
3. **Wasm.** The same backend emits IR for wasm32-wasi
   ([`LlvmTarget.kt`](../compiler/src/backend/native/LlvmTarget.kt)); `zig cc -target wasm32-wasi`
   links it with `runtime.c` and a collector built for that target.
4. **JS.** The program IR, `runtime.c`, a small libc and the collector's wasm32 bitcode are linked
   and optimized as LLVM IR, then translated to one JavaScript file
   ([js-target.md](js-target.md)).
5. **JVM.** The runtime and the C collector are compiled to LLVM IR, linked with the program and
   optimized; the result is translated to JVM bytecode and packed into a jar with its runtime class
   ([jvm.md](jvm.md)).
6. **.NET.** The unlinked program IR is lowered to CIL and assembled by a small .NET utility. The
   native runtime and collectors are not linked ([dotnet.md](../compiler/docs/dotnet.md)).

## Memory management

Two modes exist side by side, chosen per build:

- **Collectors** (`--memory=gc`): the generated code counts references and calls into a collector
  from pyrlyn/zgc behind `zgc.h`. [`Uses.kt`](../compiler/src/frontend/Uses.kt) computes last uses so
  references are dropped after their last use.
- **ARC** (`--memory=arc`): [`NativeArc.kt`](../compiler/src/backend/native/NativeArc.kt) and
  [`ArcOpt.kt`](../compiler/src/backend/native/ArcOpt.kt) generate and optimize retain/release
  code against the runtime in [`compiler/runtime/arc`](../compiler/runtime/arc). Its C header
  `zkarc.h` is a versioned ABI.

## Design decisions

- **Every target starts from the same LLVM IR.** The managed targets parse the IR the native
  pipeline emits instead of having their own Kotlin frontend, so programs behave the same across
  targets ([`Backend.kt`](../compiler/src/backend/Backend.kt), [js-target.md](js-target.md)).
- **Desugar in the parser first.** A new feature is preferably lowered to constructs the backend
  already supports ([how to add a feature](../compiler/docs/ARCHITECTURE.md#how-to-add-a-feature)).
- **The pipeline lives outside `driver/`.** [`Pipeline.kt`](../compiler/src/Pipeline.kt) is kept
  out of the driver so the JVM build in [`mutation/jvm`](../mutation/jvm), which leaves `driver/`
  out, compiles exactly the pipeline the native driver runs.
- **External tools are started without a shell.** The driver spawns clang, `opt` and the other tools
  from an argument vector ([`Process.kt`](../compiler/src/driver/Process.kt)), so paths and values
  with spaces or shell characters reach them literally.
- **Collectors are a pinned Zig package, not a submodule or vendored sources.** The reasons are in
  [PROVENANCE.md](../native/gc/PROVENANCE.md).
- **ARC is separate from the collectors.** It has its own runtime and adds nothing Kotlin-specific
  to zgc ([arc.md](../compiler/docs/arc.md#why-a-separate-mode)).
