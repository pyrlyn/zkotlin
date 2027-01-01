---
title: Testing
tags:
  - zkotlin
  - guide
---

# Testing

Nothing here is optional at runtime: the checks below are always on. There is no flag to disable them.

```
compiler/build.sh                            # compiler/build/zkotlinc.kexe (needs Kotlin/Native 2.4.21)
compiler/test.sh                             # golden tests, benchmark checksums, leak tests, GC tests
python3 compiler/tests/upstream/run.py       # kept upstream Kotlin tests (unmodified)
compiler/tests/ffi/compare.sh                # kxbindgen Kotlin port against kxbindgen.py
compiler/tests/runtime/run.sh                # runtime.c number formatting and lists; runtime.js (node) and KxRt.java (java 21+)
compiler/tests/arc/run.sh                    # --memory=arc (also run by compiler/test.sh); ARC_GROUPS selects groups
```

`compiler/test.sh` needs Zig 0.17.1 (the pinned zgc package), an `opt` not newer than `clang` (`NK_OPT` / `NK_CC`),
and mimalloc for the default allocator (`ZKOTLIN_MIMALLOC_DIR` or pkg-config). Pass `NKC=` to reuse a built compiler.

Golden files are `compiler/tests/<name>.kt` with `<name>.out`. A program that should fail to compile is a
`lit_err` case in `compiler/test.sh` (bad hex/binary literals and a floating exponent with no digits).
Upstream tests in `compiler/tests/upstream` stay byte-for-byte unmodified.

ARC tests live in `compiler/tests/arc`: `kt` (ownership, unwinding, weak references), `opt` (the retain/release
pass), `cycles` (diagnostics and what stays live), `abi` (C and threads), plus the Zig tests of the runtime in
`compiler/runtime/arc/src/tests.zig`. The suite also runs every golden and leak test under `--memory=arc`; the
ones that leak by design are listed in `compiler/tests/arc/known-cycles.txt`. Groups and what each proves:
[arc.md](../compiler/docs/arc.md#tests).

Benchmark checksums inside `compiler/test.sh` cover the cases listed in `STATUS.md` (`sum`, `alloc`,
`recursion`, `file`, `strings`, and the rest of that block). Timed runs are `cd bench && ./nkbench.sh <case>`
(see [benchmarks.md](benchmarks.md)).
