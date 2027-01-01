---
title: Build and test
tags:
  - zkotlin
  - guide
---

# Build and test

How to build the compiler, run the tests, and what CI checks. Tool discovery, allocator and
collector choices and the per-platform details are in [toolchain.md](toolchain.md); the test suites
are described in [testing.md](testing.md).

## Toolchain

| Tool | Version | Needed for | Where it is set |
| --- | --- | --- | --- |
| Kotlin/Native (`kotlinc-native`) | 2.4.21 | Building the compiler | `KN_VERSION` in [`compiler/build.sh`](../compiler/build.sh) |
| clang and LLVM `opt` | Same LLVM major; `opt` not newer than clang | Compiling programs | [`mise.toml`](../mise.toml) installs `conda:llvm-tools` and `conda:clang`; see [toolchain.md](toolchain.md) |
| Zig | 0.17.1 | Collector archives, the ARC runtime, the Wasm and JS targets, zpit | Checked by [`bin/zkotlinc`](../bin/zkotlinc); [`zpit/mise.toml`](../zpit/mise.toml) |
| mimalloc | Any installed `libmimalloc` | The default allocator (`--alloc mimalloc`) | Found as described in [toolchain.md](toolchain.md) |
| Java | 21+ | `--target jvm`, `mutation/jvm` | [jvm.md](jvm.md) |
| .NET SDK | 10 | `--target dotnet` | [dotnet.md](../compiler/docs/dotnet.md#build-and-run) |
| node | Not pinned | Running `--target=js` and `--target=wasm` output in tests | [usage.md](usage.md#wasm-target) |
| Python 3 | Not pinned | Upstream test runner, benchmark and docs scripts | |

Run `mise install` in the repository root to get the pinned LLVM tools. Supported hosts are macOS
arm64, Linux x86_64 and Linux arm64; see [Platforms](toolchain.md#platforms).

## Build

```sh
./build.sh                                   # compiler/build/zkotlinc.kexe (calls compiler/build.sh)
ZKOTLIN_KN_FLAGS=-opt compiler/build.sh      # optimized compiler binary (the default is a debug build)
ZKOTLIN_KN_TARGET=linux_arm64 compiler/build.sh   # cross-build: compiler/build/linux_arm64/zkotlinc.kexe
```

`compiler/build.sh` looks for Kotlin/Native under `~/.konan/kotlin-native-prebuilt-<os>-<arch>-<version>`
(`KONANC` overrides the compiler path) and builds with `-Werror`.

[`bin/zkotlinc`](../bin/zkotlinc) builds the compiler on first use and prepares the collector
archives itself. To do those steps by hand:

```sh
native/gc/ensure_pkg.sh                      # materialize the pinned pyrlyn/zgc package
( cd native/gc/zig && zig build gc-libs )    # libgc-<name>.a for the host
( cd compiler/runtime/arc && zig build )     # libzkarc.a and libzkarc-lc.a for --memory=arc
```

## Test

```sh
compiler/test.sh                             # golden tests, benchmark checksums, leak, ARC and GC tests
python3 compiler/tests/upstream/run.py       # kept upstream Kotlin tests
compiler/tests/wasm/run.sh                   # golden tests on --target=wasm (also size.sh, perf.sh)
compiler/tests/runtime/run.sh                # runtime.c number formatting and lists; runtime.js (node) and KxRt.java (java 21+)
compiler/tests/arc/run.sh                    # --memory=arc; must print ARC ALL PASSED
compiler/tests/dotnet/run.sh                 # .NET target golden and rejection tests
python3 compiler/tests/dotnet/matrix.py      # .NET compatibility matrix
python3 scripts/test_docs.py                 # relative links in the contributor documents
( cd zpit && zig build test ) && zpit/ci.sh  # zpit unit tests and its score gate
```

`compiler/test.sh` prints `ALL PASSED` on success. It skips the JVM part when `java` is not on
`PATH`, the JS parts when `node` is missing, and the ARC suite when Zig is not 0.17.1. `NKC=<path>`
reuses an already built compiler. The regression checklist for a compiler change is in
[How to add a feature](../compiler/docs/ARCHITECTURE.md#how-to-add-a-feature); the ARC rules are in
[AGENTS.md](../AGENTS.md).

There is no separate lint step for the Kotlin sources: the compiler is built with `-Werror`. Zig
formatting of zpit is checked with `zig fmt --check src build.zig` in `zpit/`.

## Benchmark tasks

[`mise.toml`](../mise.toml) defines `mise run bench`, `bench-charts`, `bench-validate` and
`bench-smoke`, all wrappers around [`scripts/zbmk_bench.py`](../scripts/zbmk_bench.py). See
[ZBMK.md](benchmarks/ZBMK.md) and [benchmarks.md](benchmarks.md).

## Continuous integration

Two workflows, both triggered by pull requests and pushes to `main` that touch their paths. A pull
request starts them once, when it is opened, reopened or marked ready for review; drafts and later
pushes start nothing. Comment `/ci` or `run ci` on the pull request to run both for the last commit,
whatever files it changes. A failed job stops the rest of its run.

[`compiler.yml`](../.github/workflows/compiler.yml) (paths: `compiler/**`, `native/gc/**`,
`bench/gc`, `bench/wasm/**`, the launchers, `mutation/**`) runs the Linux jobs first, then macOS and
Windows:

| Job | Runner | What it runs |
| --- | --- | --- |
| `test` | `macos-26` | Builds the collectors and the compiler, `compiler/test.sh`, the Wasm golden, size and performance tests, the runtime tests, the upstream tests (also under `--leak-check` against a baseline) and the .NET matrix, including a macOS x64 run. |
| `kn` | `macos-26` | `compiler/tests/ffi/kn.sh`: binding-generator output compiled with stock Kotlin/Native. |
| `linux` | `ubuntu-26.04` | `compiler/test.sh`, the .NET golden tests and matrix, the upstream tests. |
| `linux-arm64-compiler` | `ubuntu-26.04` | Cross-builds the compiler for `linux_arm64`. |
| `linux-arm64` | `ubuntu-26.04-arm` | Runs that compiler: `compiler/test.sh` and the .NET matrix. |
| `mutation-jvm` | `ubuntu-26.04` | Selected Gradle tests of `mutation/jvm`. |
| `dotnet-windows` | `windows-2025` | Executes the assemblies built by the `linux` job. |

[`zpit.yml`](../.github/workflows/zpit.yml) (paths: `zpit/**`): Zig formatting check, then
`zig build test` and `zpit/ci.sh`, on `ubuntu-26.04`.

Changes under `docs/` alone match neither path filter and start no workflow. The notes in
`compiler/docs` are under `compiler/**`, so changing them starts `compiler.yml`.
