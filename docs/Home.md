---
title: ZKotlin documentation
tags:
  - zkotlin
  - moc
---

# ZKotlin documentation

Map of the documentation in this repository. The repository root is the vault; notes link to each
other with relative Markdown links, so they work the same in Obsidian and on GitHub.

## Start here

- [Overview](Overview.md): what ZKotlin is, what works today, which other projects it depends on.
- [Architecture](Architecture.md): the components of the repository and how a program flows through
  them for each target.
- [Modules](Modules.md): one section per directory, with entry points.
- [Build](Build.md): toolchain versions, build and test commands, what CI runs.

## Using the compiler

- [Using `zkotlinc`](usage.md): every option, environment variable and exit code; the Wasm target.
- [Allocator, LLVM opt and garbage collector](toolchain.md): how tools are found, collector choices,
  supported platforms.
- [JVM target](jvm.md): `--target jvm`, an executable jar.
- [JavaScript target](js-target.md): `--target=js`, one JavaScript file for node.
- [Experimental .NET target](../compiler/docs/dotnet.md): `--target dotnet`, a managed PE assembly.
- [ARC mode](../compiler/docs/arc.md): `--memory=arc`, ownership rules, weak references, the C ABI.
- [FFI](../compiler/docs/ffi.md): `external fun`, `--link` and the `kxbindgen` binding generator.

## Compiler internals

- [Compiler architecture map](../compiler/docs/ARCHITECTURE.md): pipeline, key data structures, where
  each language feature is implemented, how to add a feature.
- [Borrowed field-read locals](../compiler/docs/borrowed-field-locals.md): when a local read from a
  field skips retain and release.
- [Constraint solver plan](../compiler/docs/constraint-solver-plan.md): type-constraint solving for
  generic calls and builder inference.
- [.NET support policy](../compiler/docs/dotnet-support.md): supported subset, versions, files to ship, licenses, limits and rollback.
- [CLR managed memory ABI](../compiler/docs/dotnet-memory.md): the runtime boundary of the .NET target.
- [Native GC integration](../native/gc/README.md) and its [provenance](../native/gc/PROVENANCE.md):
  the pinned pyrlyn/zgc package.
- [ARC runtime](../compiler/runtime/arc/README.md): layout of `compiler/runtime/arc`.

## Testing

- [Upstream compatibility](upstream-compatibility.md) covers matched cases, targets and remaining gaps.
- [Testing](testing.md): golden, leak, GC, ARC and upstream tests.
- [Upstream Kotlin tests](../compiler/tests/upstream/README.md): how tests are imported from
  JetBrains/kotlin and re-run.
- [zpit design](../zpit/DESIGN.md) and [zpit README](../zpit/README.md): mutation testing on the
  emitted LLVM IR.
- [Mutation testing](../mutation/README.md): mutants of the C runtime and of the compiler on the JVM.
- [Review notes (2026-12-27)](review/2026-12-27-review-notes.md): remarks from a code review.

## Benchmarks

- [Benchmarks](benchmarks.md): how to run the in-repo suite and where each committed result lives.
- [Charts specification](benchmarks/CHARTS.md): the charts drawn for the Kotlin/Native comparison.
- [Running the benchmarks with zbmk](benchmarks/ZBMK.md).
- [ZKotlin vs Kotlin/Native harness](../bench/vs_kn/README.md).
- [Equal-conditions results table](../bench/table.md).

## Status and plans

- [STATUS](../STATUS.md): benchmark cases and the supported language subset, feature by feature.
- [Plan](PLAN.md): what is done, current numbers, remaining work.
- [What Ktor and Room need](KTOR_ROOM.md): analysis of the compiler features those libraries depend on.

## Root files

- [README](../README.md): introduction, published benchmark comparison, quick start.
- [AGENTS.md](../AGENTS.md): contribution rules.
- [Logo](../brand/README.md).
- [LICENSE](../LICENSE) and [NOTICE](../NOTICE).
