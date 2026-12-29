<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg">
    <img src="assets/logo.svg" alt="zkotlin logo" width="96" height="96">
  </picture>
</p>

<h1><picture><source media="(prefers-color-scheme: dark)" srcset="brand/logo-dark.svg"><img src="brand/logo.svg" width="32" height="32" alt="" align="absmiddle"></picture> ZKotlin</h1>

ZKotlin compiler: a Kotlin -> LLVM native compiler (`zkotlinc`), written in Kotlin (Kotlin/Native),
with a Perceus-style reference-counting runtime. Moved from `listepo/mini-bench` with history.

- `compiler/`: the ZKotlin compiler (sources, C runtime, tests, upstream Kotlin tests).
- `bench/`: all benchmarks (Rust / Zig / Kotlin Native / ZKotlin compiler), scripts and committed results.
- `bin/zkotlinc`: launcher (builds the compiler on first use).


## Benchmarks

ZKotlin (`zkotlinc` at `origin/main`) versus stock [Kotlin/Native 2.5.0](https://github.com/JetBrains/kotlin/releases/tag/v2.5.0) on the same 17 Kotlin sources under [`bench/`](bench/). On the 14 workloads where the default collector finished, ZKotlin's median run time is a **0.43× geometric mean** of Kotlin/Native (range 0.12×–0.98×, never slower) and peak RSS is a **0.47× geometric mean**. Stripped binaries are about **0.35×** the size. Three workloads (`bigheap`, `cycles`, `lru`) crash with the default `epoch` GC on this Linux aarch64 VM; `--gc perceus` runs them, and those results are shown separately.

The final charts are [`overview`](docs/benchmarks/charts/overview.svg), [`run-time`](docs/benchmarks/charts/run-time.svg), [`run-time-ratio`](docs/benchmarks/charts/run-time-ratio.svg), [`peak-rss`](docs/benchmarks/charts/peak-rss.svg) and [`binary-size`](docs/benchmarks/charts/binary-size.svg). Lower than 1.0 means ZKotlin is faster or leaner. `bigheap`, `cycles` and `lru` use `--gc perceus` (the default `epoch` collector crashed) and are excluded from the n=14 geometric means. Compile time is not charted: Kotlin/Native ran under Rosetta 2, so those times are not comparable.

![Geometric mean of ZKotlin / Kotlin/Native median ratios](docs/benchmarks/charts/overview.svg)

![Run time, ZKotlin vs Kotlin/Native 2.5.0](docs/benchmarks/charts/run-time.svg)

![Run-time ratio, ZKotlin / Kotlin/Native](docs/benchmarks/charts/run-time-ratio.svg)

![Peak RSS, ZKotlin vs Kotlin/Native 2.5.0](docs/benchmarks/charts/peak-rss.svg)

![Stripped binary size, ZKotlin vs Kotlin/Native 2.5.0](docs/benchmarks/charts/binary-size.svg)

Machine-readable data: [`docs/benchmarks/results.json`](docs/benchmarks/results.json), [`docs/benchmarks/summary.csv`](docs/benchmarks/summary.csv) (median, min, max, run count, units). The harness is [`bench/vs_kn/`](bench/vs_kn/). The same compiled binaries can also be run with [zbmk](https://github.com/pyrlyn/zbmk) and drawn with [pyrlyn-charts](https://github.com/pyrlyn/benchcharts); see [docs/benchmarks/ZBMK.md](docs/benchmarks/ZBMK.md).

### Run time and peak memory

Median of 5 runs after one warm-up. Run time is the `nanos=` region the program itself prints. Peak RSS is the process's own `VmHWM`, not the runner's. Throughput is 1 / run time. Ratios are ZKotlin / Kotlin/Native (lower is better except throughput).

| Workload | ZKotlin (ms) | KN 2.5.0 (ms) | Run ratio | ZKotlin peak (MiB) | KN peak (MiB) | RSS ratio |
|---|---:|---:|---:|---:|---:|---:|
| sum | 4.118 | 6.691 | 0.62× | 2.32 | 2.93 | 0.79× |
| alloc | 82.937 | 324.792 | 0.26× | 10.51 | 35.48 | 0.30× |
| closures | 115.379 | 733.363 | 0.16× | 44.69 | 227.88 | 0.20× |
| dispatch | 106.875 | 146.310 | 0.73× | 2.39 | 4.82 | 0.50× |
| file | 62.080 | 131.937 | 0.47× | 52.33 | 53.34 | 0.98× |
| free | 59.387 | 184.919 | 0.32× | 13.32 | 51.31 | 0.26× |
| hashmap | 154.021 | 288.137 | 0.53× | 54.18 | 160.86 | 0.34× |
| matmul | 16.266 | 133.382 | 0.12× | 3.81 | 4.31 | 0.88× |
| nbody | 74.668 | 162.116 | 0.46× | 2.33 | 11.48 | 0.20× |
| recursion | 6.635 | 6.776 | 0.98× | 2.32 | 2.80 | 0.83× |
| refpass | 166.960 | 172.329 | 0.97× | 2.39 | 4.07 | 0.59× |
| sort | 66.290 | 96.228 | 0.69× | 9.92 | 10.43 | 0.95× |
| strings | 39.422 | 141.402 | 0.28× | 33.87 | 71.57 | 0.47× |
| trees | 113.974 | 257.847 | 0.44× | 10.31 | 30.11 | 0.34× |
| bigheap | — (epoch crash) | 86.174 | — | — | 72.20 | — |
| cycles | — (epoch crash) | 34.269 | — | — | 11.22 | — |
| lru | — (epoch crash) | 200.818 | — | — | 16.45 | — |

`--gc perceus` on the three crashes (same sources, same VM, not the default and not in the geometric means above):

| Workload | Perceus (ms) | KN 2.5.0 (ms) | Run ratio | Perceus peak (MiB) | KN peak (MiB) | RSS ratio |
|---|---:|---:|---:|---:|---:|---:|
| bigheap | 111.514 | 86.174 | 1.29× | 64.45 | 72.20 | 0.89× |
| cycles | 46.053 | 34.269 | 1.34× | 3.02 | 11.22 | 0.27× |
| lru | 90.635 | 200.818 | 0.45× | 27.69 | 16.45 | 1.68× |

Checksums matched Kotlin/Native on every workload that produced one, including the three perceus runs.

### Compile time and binary size

`zkotlinc` compiled each case in 0.37–0.46 s (about 107 MiB peak). `kotlinc-native -opt` took 17.8–23.0 s (about 700–800 MiB peak). **These compile times are not a fair compiler-vs-compiler comparison:** Kotlin/Native 2.5.0 has no linux-aarch64 host prebuilt, so the stock compiler ran as linux-x86_64 under Rosetta 2 and cross-compiled to `linux_arm64`. `zkotlinc` itself is a native aarch64 binary. The run-time numbers above are fair: both tools emitted native aarch64 executables, and those binaries ran natively.

Stripped default-`epoch` ZKotlin binaries are 135 464–135 592 bytes versus 372 312–394 808 bytes for Kotlin/Native (geometric mean 0.35×). (Perceus binaries are smaller still, because they link a different collector; do not fold those sizes into the default comparison.)

### Environment

- **Machine:** Lima VM `zjit-bench`, 2 vCPU, 4 GiB RAM, 12 GiB disk, `vz`, Ubuntu 26.04 LTS aarch64 (Linux 7.0.0-28-generic), on Apple Silicon. Nothing else heavy ran on the VM during the measurement. The VM was stopped afterwards, not deleted.
- **ZKotlin:** `zkotlinc` from `origin/main` (`91b8621`), built with **Kotlin/Native 2.4.21** (the version [`compiler/build.sh`](compiler/build.sh) pins via `KN_VERSION`). Defaults: clang `-O3 -flto`, mimalloc, `--gc-runtime=zig`, default collector `epoch`. The 2.4.21 pin is only how the compiler itself is bootstrapped; it is not the baseline.
- **Baseline:** stock JetBrains **Kotlin/Native 2.5.0** (stable [GitHub release](https://github.com/JetBrains/kotlin/releases/tag/v2.5.0) of 2026-12-02, also listed on kotlinlang.org), `kotlinc-native -opt -target linux_arm64`. The compiler binary is the official linux-x86_64 prebuilt, running under Rosetta 2.
- **Tools in the VM:** Ubuntu clang / LLVM `opt` 21.1.8, official Zig 0.17.1, pinned [pyrlyn/zgc](https://github.com/pyrlyn/zgc) `5180e36`.
- **Method:** one discarded compile warm-up and 3 timed compiles; one discarded run warm-up and 5 timed runs; the two toolchains interleaved each repetition; median reported, min and max kept in the CSV. Peak RSS is `VmHWM` written at exit by [`bench/vs_kn/vmhwm.c`](bench/vs_kn/vmhwm.c) (`LD_PRELOAD`). Average RSS is the mean of `VmRSS` samples from `/proc/<pid>/status` every 2 ms. Compile peak RSS is GNU `time` `%M` (largest process in the compiler's tree).
- **Sources:** [`bench/kotlin/Main.kt`](bench/kotlin/Main.kt) (`sum`) and [`bench/cases/*/kotlin/Main.kt`](bench/cases/).

### Conclusions

- On every workload the default collector finished, ZKotlin was as fast as or faster than Kotlin/Native 2.5.0, with the largest gaps on `matmul` (0.12×), `closures` (0.16×) and `alloc` (0.26×). `recursion` and `refpass` are essentially tied (0.98× and 0.97×).
- Peak memory is also lower or almost even (geometric mean 0.47×). The closest are `file` (0.98×) and `sort` (0.95×); `closures` and `nbody` use about one fifth of Kotlin/Native's peak.
- The default `epoch` collector is not usable on this Linux aarch64 kernel for heaps that land outside its page bitmap (`bigheap`, `cycles`, `lru`). That is the bug [zgc #26](https://github.com/pyrlyn/zgc/pull/26) fixed; this measurement used zgc `5180e36`, which predates the fix. The pin has since moved to a zgc commit that includes it ([native/gc/PROVENANCE.md](native/gc/PROVENANCE.md)); these numbers were not re-measured. `--gc perceus` runs those three: faster than Kotlin/Native on `lru` (0.45×) but slower on `bigheap` (1.29×) and `cycles` (1.34×), and it used more peak RSS than Kotlin/Native on `lru` (1.68×).

### Caveats

- Compile-time ratios (~0.02× wall clock) overstate ZKotlin's advantage because Kotlin/Native ran under Rosetta 2. Do not quote them as a native-vs-native compiler benchmark.
- GC pause times were not measured: neither toolchain prints them without an instrumented build.
- This is the in-repo microbenchmark suite, not a ZKotlin application. Several Kotlin/Native runs are noisy (`alloc` 316–510 ms, `lru` 198–260 ms); the CSV keeps the full min/max.
- The `file` case reads a generated 50 MiB `bench/data/words.txt`. Average RSS for very short runs (`sum` is a few milliseconds) is a small number of samples.
- `#244` and `#245` (ZGC environment-variable renames) were left untouched and were not part of this comparison.

## Requirements (macOS)

Kotlin/Native `kotlinc-native` 2.4.21 on PATH, Xcode command line tools, `brew install mimalloc`, and `mise install`
in the repo root (LLVM `opt` and matching `clang` from `mise.toml`).

Linux x86_64 and Linux arm64 are supported too (arm64 with a cross-built compiler, and for now with
`--memory=arc` only); the exact toolchain of every platform is in [docs/toolchain.md](docs/toolchain.md#platforms).

## Quick start

```
./build.sh                                   # -> compiler/build/zkotlinc.kexe
printf 'fun main() {\n    println("Hello from ZKotlin")\n}\n' > /tmp/hello.kt
bin/zkotlinc /tmp/hello.kt -o /tmp/hello   # works from any directory
/tmp/hello                                   # Hello from ZKotlin
```

## ARC mode

```
bin/zkotlinc main.kt -o main --memory=arc
```

`--memory=arc` manages memory by automatic reference counting alone: no tracing or cycle collector, no collector
thread. An object is destroyed by the release that drops its last reference. The collector modes stay the default.

- Reference cycles are never freed. The compiler warns about classes that can form one (`--arc-cycles=warn`,
  `error` or `allow`); break them with `WeakReference<T>`. `--leak-check` reports what is still live at exit.
- `StableRef<T>` hands an object to C for as long as C holds it; `zkarc.h` is the C side (handles and weak handles,
  safe to retain and release from any thread).
- `--arc-opt=off` turns off the pass that removes redundant retain/release pairs; `--arc-opt=report` prints its counts.

```kotlin
class Node(val name: String) {
    val children = ArrayList<Node>()
    var parent: WeakReference<Node>? = null      // a strong link here would be a cycle
}
```

Rules, the C ABI, threads, platforms and limits: [compiler/docs/arc.md](compiler/docs/arc.md). Measurements against
`--gc=rc` and `--gc=epoch`: [bench/results/arc](bench/results/arc).

## Documentation

- [Documentation map](docs/Home.md): every note, grouped by purpose.
- [Usage](docs/usage.md): every `zkotlinc` option, environment variable and exit code.
- [ARC mode](compiler/docs/arc.md): `--memory=arc`, ownership rules, weak references, cycles, the C ABI.
- [Experimental .NET scalar target](compiler/docs/dotnet.md): managed CIL/PE output and tracked roadmap.
- [Allocator, LLVM opt and GC](docs/toolchain.md): how mimalloc, `opt` and `clang` are found; GC choices.
- [Testing](docs/testing.md): golden, leak, GC and upstream tests.
- [Benchmarks](#benchmarks): ZKotlin vs Kotlin/Native 2.5.0 (this README). How to rerun the suite: [docs/benchmarks.md](docs/benchmarks.md).
- [Architecture](compiler/docs/ARCHITECTURE.md): pipeline, key files, how to add a feature (start here to contribute).
- [GC](native/gc/README.md), [STATUS.md](STATUS.md), [bench/table.md](bench/table.md), feature roadmap [#22](https://github.com/pyrlyn/zkotlin/issues/22).
- GC is a pinned [pyrlyn/zgc](https://github.com/pyrlyn/zgc) package (`zgc` in [`native/gc/build.zig.zon`](native/gc/build.zig.zon), zgc#41 `2093b2e`, which includes the Linux aarch64 address fix; default `--gc-runtime=zig`). No git submodule and no vendored collector sources. See [`native/gc/README.md`](native/gc/README.md).

## License

ZKotlin is licensed under the [Apache License 2.0](LICENSE) (Copyright 2026 pyrlyn). The collectors
come from [pyrlyn/zgc](https://github.com/pyrlyn/zgc), also under Apache License 2.0; see
[`native/gc/PROVENANCE.md`](native/gc/PROVENANCE.md#license).
