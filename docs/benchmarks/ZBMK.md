---
title: Running the ZKotlin benchmarks with zbmk
tags:
  - zkotlin
  - guide
---

# Running the ZKotlin benchmarks with zbmk

The published charts at the top of the [README](../../README.md) still come from
[`bench/vs_kn/`](../../bench/vs_kn/) and
[`charts/zkotlin_charts.py`](charts/zkotlin_charts.py), measured on the Lima VM
described in the README. This document is the **zbmk** path: the same compiled
binaries are run by [zbmk](https://github.com/pyrlyn/zbmk) and the JSON report is
drawn by [pyrlyn-charts](https://github.com/pyrlyn/benchcharts).

zbmk is not released as a tagged install yet, so this repository pins git revision
`985d0db469eb583807146893c127b0f641b2f8ae` and installs it into `.tools/bin` (gitignored). pyrlyn-charts is pinned
to `185ae4578c3ce4db594e1494c71e60ecb1d8e8eb` (the merge commit of pyrlyn/benchcharts#1). **TODO:** switch both
pins to `v0.1.0` once those tags exist. The pins live in
[`scripts/zbmk_bench.py`](../../scripts/zbmk_bench.py).

## How it works

- [`suites/vs-kotlin-native.toml`](../../suites/vs-kotlin-native.toml) runs the 17
  Kotlin workloads. Fourteen use the default `epoch` collector (`zkotlin` vs
  `kotlin-native`). `bigheap`, `cycles` and `lru` use `--gc perceus`
  (`zkotlin-perceus` vs `kotlin-native`), matching the published report.
- Binaries are looked up as `$ZBMK_BIN_DIR/{toolchain}.{workload}`, defaulting to
  `.tools/vs-kn/`. That is the naming `bench/vs_kn/run.py` uses in `--work-dir`.
- Compile time is intentionally not a zbmk case: when Kotlin/Native has to run
  under Rosetta 2 the compile times are not comparable (see the README).
- [`suites/smoke.toml`](../../suites/smoke.toml) is a tiny portable `/bin/sh` loop
  used only to check that zbmk and pyrlyn-charts are wired up.
- `mise run bench` runs the suite and copies the JSON report to
  [`zbmk-report.json`](zbmk-report.json). `mise run bench-charts` draws SVG into
  [`charts/`](charts/) with `--ours zkotlin`.

## Run

```sh
# 1. Compile the binaries with the existing harness (Linux is how the
#    published numbers were taken). Point --work-dir at a writable directory.
python3 bench/vs_kn/run.py \
  --zkotlinc compiler/build/zkotlinc.kexe \
  --kn-cmd kotlinc-native \
  --kn-version 2.5.0 --zk-kn-version 2.4.21 \
  --work-dir .tools/vs-kn --out /tmp/vs-kn-results.json
python3 bench/vs_kn/run.py --zk-only --zk-name zkotlin-perceus \
  --zk-flags "--gc perceus" --only bigheap cycles lru \
  --zkotlinc compiler/build/zkotlinc.kexe --kn-cmd kotlinc-native \
  --kn-version 2.5.0 --zk-kn-version 2.4.21 \
  --work-dir .tools/vs-kn --out /tmp/vs-kn-perceus.json

# 2. Run the compiled binaries under zbmk and draw charts
export ZBMK_BIN_DIR="$PWD/.tools/vs-kn"
mise run bench
mise run bench-charts
```

If the binaries already exist in another work directory, set `ZBMK_BIN_DIR` to
that path and skip the compiles. Set `ZBMK_BIN` to a zbmk executable of the
pinned revision to skip `cargo install`.

## Disable

The existing `bench/vs_kn/` path is unchanged and remains the source of the
README charts until a VM campaign using zbmk is committed. To skip zbmk, do not
run the `bench` / `bench-charts` tasks. To run only ZKotlin, pass
`-- --runtime zkotlin`. A missing binary makes that one case fail (the wrapper
is the runtime program, so zbmk cannot mark the runtime unavailable in
advance). To take a runtime out of the suite file, set `status = "unavailable"`
on it.

## Test

```sh
python3 -m unittest discover -s scripts -p 'test_zbmk*.py'
python3 scripts/zbmk_bench.py validate
python3 scripts/zbmk_bench.py smoke
```

`validate` only parses the suite files. `smoke` does not need compiled Kotlin
binaries and does not overwrite published data.

## Limitations

- Official numbers on the Lima VM have not been re-collected with zbmk in this
  change; do not treat a local `mise run bench` as a replacement for
  `docs/benchmarks/results.json`.
- zbmk measures process wall time and `wait4` peak RSS. The published harness
  also records the program's own `nanos=` region, `VmHWM` via `LD_PRELOAD`,
  average RSS from `/proc`, checksums, and compile time. `zkotlin_charts.py`
  still reads that richer `results.json`.
- GitHub Actions in the pyrlyn organisation is blocked by billing; no new CI
  job is added.
