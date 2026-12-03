# ZKotlin vs Kotlin/Native

Python harness (standard library only) for the comparison in [`docs/benchmarks/`](../../docs/benchmarks/).

```
# After compiler/build.sh, bin/zkotlinc --gc-libs-only, and data/words.txt (python3 bench/gen_data.py).
python3 bench/vs_kn/run.py \
  --zkotlinc compiler/build/zkotlinc.kexe \
  --kn-cmd kotlinc-native \
  --kn-version 2.5.0 --zk-kn-version 2.4.21 \
  --strip llvm-strip --work-dir /path/to/work \
  --out docs/benchmarks/results.json

# Optional: rerun only the workloads that need another collector, then merge.
python3 bench/vs_kn/run.py ... --zk-only --zk-name zkotlin-perceus --zk-flags "--gc perceus" \
  --only bigheap cycles lru --out docs/benchmarks/results-perceus.json

python3 bench/vs_kn/report.py docs/benchmarks/results.json docs/benchmarks/results-perceus.json
```

`run.py` is Linux-only: it reads `/proc/<pid>/status` and can load `vmhwm.c` (an `LD_PRELOAD` shim that writes the
benchmark process's own `VmHWM` at exit, so the runner's RSS is not counted). One compile warm-up and three timed
compiles, one run warm-up and five timed runs, toolchains interleaved. See the environment block in the README.
