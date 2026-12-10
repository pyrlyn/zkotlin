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
