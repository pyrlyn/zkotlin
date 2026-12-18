---
title: Benchmarks
tags:
  - zkotlin
  - reference
---

# Benchmarks

The committed ZKotlin vs stock Kotlin/Native 2.5.0 comparison lives in [`docs/benchmarks/`](benchmarks/):
[`results.json`](benchmarks/results.json), [`summary.csv`](benchmarks/summary.csv), and the final charts
[`overview`](benchmarks/charts/overview.svg), [`run-time`](benchmarks/charts/run-time.svg),
[`run-time-ratio`](benchmarks/charts/run-time-ratio.svg), [`peak-rss`](benchmarks/charts/peak-rss.svg) and
[`binary-size`](benchmarks/charts/binary-size.svg). `bigheap`, `cycles` and `lru` use `--gc perceus` and are
excluded from the n=14 geometric means. Compile time is not charted (Kotlin/Native ran under Rosetta 2).
The scripts that produced the numbers are `bench/vs_kn/`.

How to run the in-repo language-comparison suite (`bench/nkbench.sh` and friends):

```
cd bench
./build.sh && ./round.sh && RESULTS=results/round ./summarize.sh   # all languages
ONLY=zkotlin ./build.sh && ./run.sh && ./summarize.sh            # ZKotlin compiler rows only
./nkbench.sh mytest                                                 # -> bench/results/nk/mytest.txt
```

See `STATUS.md` and `bench/table.md`.

## Tooling (`bench/`)

Run from `bench/` (`cd bench`); the scripts use the in-repo compiler (`../compiler`).

All scripts: warm-up + 5 runs per case, mean of the middle 3, in ms.

- `./nkbench.sh <name> [git-ref]`: ZKotlin compiler on every case → `results/nk/<name>.txt`.
  With a ref (for example `main`) the compiler is built from that ref; without one, the working tree is used.
  `NKFLAGS="--alloc malloc" ./nkbench.sh sys` passes extra compiler flags.
- `./allocbench.sh [name]`: system malloc vs jemalloc vs mimalloc, plus Kotlin Native (`bench_kn.kexe`
  from `./build.sh`) in the same session, interleaved → `results/alloc/<name>.txt` (`case variant ms checksum`).
  jemalloc is optional: it is used if found at `$JEMALLOC_DIR` or `$(brew --prefix jemalloc)/lib`.
- `compiler/ab.sh [ref]`: working tree vs a ref, ratio per case.

Results kept in the repo:
- `bench/results/baseline-old-newkotlin.txt`: "old NewKotlin" baseline (main, malloc).
- `bench/results/alloc/sys-je-mi-2026-10-28.txt`: allocator comparison (system / jemalloc / mimalloc).
- `bench/results/alloc/mimalloc-default.txt`, `results/nk/baseline-main-session.txt`: mimalloc-default run with
  K/N and the main baseline in the same session.

The same compiled binaries can also be run with zbmk; see [ZBMK.md](benchmarks/ZBMK.md).

## Refresh on 2026-12-10

A refresh against `main` (`96f15ff`) was attempted. No measured number, date, or toolchain version in the tables below was changed. This environment is Linux x86_64. It is not either hardware class those tables name, and numbers from it were not mixed in.

There is no benchmark workflow to dispatch onto the original machines. The repository workflows are `compiler` (`macos-26`, `ubuntu-26.04`, `ubuntu-26.04-arm`), `diag-asan`, `runner-bisect`, and `zpit`. `workflow_dispatch` and the self-hosted runner list both return HTTP 403 for this token. [ZBMK.md](benchmarks/ZBMK.md) already says a local `mise run bench` must not replace `docs/benchmarks/results.json`, and that organisation Actions billing blocks a new CI job.

### Lima VM `zjit-bench`

2 vCPU, 4 GiB, Ubuntu 26.04 LTS aarch64 (Linux 7.0.0-28-generic) on Apple Silicon. Kotlin/Native 2.5.0 under Rosetta 2 for the compiler; the timed binaries are native aarch64. Harness: `bench/vs_kn/`.

- [README.md](../README.md) (the published comparison: n=14 geometric means 0.43× run time, 0.47× peak RSS, stripped binaries about 0.35×, plus the separate `--gc perceus` rows)
- [results.json](benchmarks/results.json), [summary.csv](benchmarks/summary.csv), [CHARTS.md](benchmarks/CHARTS.md), and `docs/benchmarks/charts/*.svg`
- [ZBMK.md](benchmarks/ZBMK.md) (zbmk rerun of the same binaries; the Lima numbers have not been re-collected with zbmk)

### Apple M3 Max

macOS 27.0.1, arm64, 16 cores, 64 GiB, unless a file below names a different load or date.

- [bench/table.md](../bench/table.md): Rust, Zig, Kotlin/Native 2.4.21, NewKotlin, NewKotlinPool. Run 2026-10-28. High load.
- [compiler/docs/arc.md](../compiler/docs/arc.md) Measurements, from [bench/results/arc/macos-arm64-m3max.md](../bench/results/arc/macos-arm64-m3max.md): `--memory=arc`, `--gc=rc`, `--gc=epoch`, median of 9, `RUNS=9 COLD=1 bench/arc/run.sh`
- [compiler/docs/ffi.md](../compiler/docs/ffi.md) and [bench/results/ffi/macos-arm64-m3max.md](../bench/results/ffi/macos-arm64-m3max.md): `bench/ffi/run.sh`, RUNS=5, MANY=1000
- [bench/results/wasm/README.md](../bench/results/wasm/README.md): Node on the same Mac
- [bench/results/jvm/summary.md](../bench/results/jvm/summary.md): OpenJDK 21.0.12, 2026-11-09
- [compiler/docs/dotnet-memory.md](../compiler/docs/dotnet-memory.md): .NET SDK 10.0.403
- [bench/results/gc/rerun-2026-11-03.md](../bench/results/gc/rerun-2026-11-03.md) and the collector-variant tables under `bench/results/gc/`, `bench/results/kn-epoch-cfef4ca/`, and `bench/results/gc-epoch-*/`
- [bench/gc/README.md](../bench/gc/README.md), [bench/gc/ops/README.md](../bench/gc/ops/README.md), and the copies under `native/gc/c/bench/`

The older experiment dumps under `bench/results/gc/exp/` and `bench/results/gc/merged/` are archived runs from that Mac. They were not re-run.
