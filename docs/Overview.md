---
title: Overview
tags:
  - zkotlin
  - overview
---

# Overview

ZKotlin is a compiler for Kotlin, `zkotlinc`. It reads one Kotlin source file, emits LLVM IR as
text and turns that IR into a program for the chosen target. The compiler itself is written in
Kotlin and built with Kotlin/Native. The repository also holds the runtimes the compiled programs
link, the test suites, mutation-testing tools and the benchmarks that compare ZKotlin with other
toolchains.

Users of the compiler start from [usage.md](usage.md). Contributors start from the
[compiler architecture map](../compiler/docs/ARCHITECTURE.md) and [AGENTS.md](../AGENTS.md).

## What works today

**Targets** (`--target`, defined in [`compiler/src/backend/Backend.kt`](../compiler/src/backend/Backend.kt)):

| Target | Output | Details |
| --- | --- | --- |
| `native` (default) | Native executable, linked by clang | [usage.md](usage.md), [toolchain.md](toolchain.md) |
| `wasm` | `.wasm` module for wasm32-wasi | [usage.md](usage.md#wasm-target) |
| `js` | One JavaScript file for node | [js-target.md](js-target.md) |
| `jvm` | Executable jar, needs Java 21+ | [jvm.md](jvm.md) |
| `dotnet` | Managed PE assembly, experimental scalar subset | [dotnet.md](../compiler/docs/dotnet.md) |

**Memory management** (`--memory`):

- `gc` (default): a collector chosen with `--gc`. `epoch` is the default; `perceus`, `incremental`,
  `compact` and `rc` are selectable. The collectors are not in this tree: they come from a pinned
  [pyrlyn/zgc](https://github.com/pyrlyn/zgc) package ([native GC integration](../native/gc/README.md)).
- `arc`: automatic reference counting with its own Zig runtime and no collector, native target
  only. Reference cycles are never freed; the compiler reports classes that can form one.
  See [arc.md](../compiler/docs/arc.md).

**Language and library.** The supported Kotlin subset is listed feature by feature in
[STATUS.md](../STATUS.md) and summarized in [PLAN.md](PLAN.md). Library code is compiled into the
program from Kotlin sources inside the compiler: a prelude
([`Prelude.kt`](../compiler/src/frontend/Prelude.kt)) and subsets of kotlinx.coroutines
([`Kotlinx.kt`](../compiler/src/frontend/Kotlinx.kt)) and kotlinx.serialization
([`Serialization.kt`](../compiler/src/frontend/Serialization.kt)). Coroutines run on a single-threaded
scheduler.

**C interop.** `external fun` declarations call C; `--link` adds linker inputs, and `kxbindgen`
generates bindings from a C header. See [ffi.md](../compiler/docs/ffi.md).

**Platforms.** The compiler runs on macOS arm64, Linux x86_64 and Linux arm64 (the arm64 compiler
binary is cross-built, because Kotlin/Native has no Linux arm64 host). macOS x86_64 and Windows are
not supported as hosts. The table with the toolchain of each platform is in
[toolchain.md](toolchain.md#platforms).

## Limits

- One input file per compile: a second input file is a usage error
  ([`parseArgs` in `Main.kt`](../compiler/src/driver/Main.kt)). There is no multi-module compilation
  and no `expect`/`actual`; [KTOR_ROOM.md](KTOR_ROOM.md) lists what larger libraries would need.
- Strings are UTF-8 and are indexed by bytes, not UTF-16 code units
  ([usage.md](usage.md#language-notes)).
- The `.NET` target is an experimental slice with its own compatibility matrix; unsupported
  reachable instructions fail the compile.
- Remaining and blocked work is tracked in [PLAN.md](PLAN.md) and in the roadmap issue
  [#22](https://github.com/pyrlyn/zkotlin/issues/22).

## Related projects

- [pyrlyn/zgc](https://github.com/pyrlyn/zgc): the garbage collectors, pinned by commit and content
  hash in [`native/gc/build.zig.zon`](../native/gc/build.zig.zon). Required for every `--memory=gc`
  build; `--memory=arc` links no zgc code but still uses its header.
- [pyrlyn/zbmk](https://github.com/pyrlyn/zbmk) and
  [pyrlyn/benchcharts](https://github.com/pyrlyn/benchcharts): optional benchmark runner and chart
  drawer, pinned in [`scripts/zbmk_bench.py`](../scripts/zbmk_bench.py). See
  [ZBMK.md](benchmarks/ZBMK.md).
- Upstream tests are imported from [JetBrains/kotlin](https://github.com/JetBrains/kotlin) at a
  pinned commit and kept unmodified ([upstream tests](../compiler/tests/upstream/README.md)).

## License

Apache License 2.0, see [LICENSE](../LICENSE).
