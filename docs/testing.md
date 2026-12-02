# Testing

Nothing here is optional at runtime: the checks below are always on. There is no flag to disable them.

```
compiler/build.sh                            # compiler/build/zkotlinc.kexe (needs Kotlin/Native 2.4.21)
compiler/test.sh                             # golden tests, benchmark checksums, leak tests, GC tests
python3 compiler/tests/upstream/run.py       # kept upstream Kotlin tests (unmodified)
compiler/tests/ffi/compare.sh                # kxbindgen Kotlin port against kxbindgen.py
compiler/tests/runtime/run.sh                # runtime.c number formatting against libc
```

`compiler/test.sh` needs Zig 0.17.1 (the pinned zgc package), an `opt` not newer than `clang` (`NK_OPT` / `NK_CC`),
and mimalloc for the default allocator (`ZKOTLIN_MIMALLOC_DIR` or pkg-config). Pass `NKC=` to reuse a built compiler.

Golden files are `compiler/tests/<name>.kt` with `<name>.out`. A program that should fail to compile is a
`lit_err` case in `compiler/test.sh` (bad hex/binary literals and a floating exponent with no digits).
Upstream tests in `compiler/tests/upstream` stay byte-for-byte unmodified.

Benchmark checksums inside `compiler/test.sh` cover the cases listed in `STATUS.md` (`sum`, `alloc`,
`recursion`, `file`, `strings`, and the rest of that block). Timed runs are `cd bench && ./nkbench.sh <case>`
(see [benchmarks.md](benchmarks.md)).
