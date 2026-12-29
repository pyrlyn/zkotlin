---
title: Review notes (2026-12-27)
tags:
  - zkotlin
  - research
---

# Review notes (2026-12-27)

Remarks from a read-through of `main` at `7a0cce92`. They are not wrong results in the compiler's own output;
the bugs that were found go in a separate pull request (the `--target jvm` libc functions in `KxRt.java`).

Covered: the ARC runtime (`compiler/runtime/arc/src/arc.zig`, `zkarc.h`), the C runtime (`runtime.c`, `kxfmt.h`),
the JVM runtime (`compiler/runtime/jvm/KxRt.java`), the JavaScript runtime (`compiler/runtime/js/runtime.js`), the
.NET number formatting (`LogicalFormatting.cs`), the less common standard-library functions (`MoreFuns.kt`), the
process driver (`compiler/src/driver/Process.kt`, `JvmLink.kt`) and the upstream test scripts
(`compiler/tests/upstream/run.py`, `import.py`). The code generators (`NativeBackend.kt` and the front end) were
only sampled.

## Runtime

### `KxRt.malloc` takes a size of 2^63 or more as a small block

`compiler/runtime/jvm/KxRt.java:95`: a `size_t` from C arrives as a signed `long`, so `malloc(SIZE_MAX)` (or any
size from 2^63) passes `n <= SMALL - 8` and indexes the free-list array with a huge class: the program dies with an
`ArrayIndexOutOfBoundsException` instead of getting `NULL`. Suggest `if (n < 0) return 0;` first (and the same in
`realloc`).

### `fopen(..., "a")` in the JVM runtime appends only once

`KxRt.java:252`: append mode seeks to the end when the file is opened. C's append mode writes every `fwrite` at
the end of the file, also after an `fseek`. The JavaScript runtime gets this right through the OS. Suggest keeping
an append flag per handle and seeking to the end before each write.

### `%a` in both printf implementations does not print what C prints

`KxRt.java:487` prints `0x1.0p+0` for 1.0 (C: `0x1p+0`); `compiler/runtime/js/runtime.js:323` prints
`x.toString(16)`, `1.8` for 1.5, with no `0x` and no exponent. Nothing in the runtime uses `%a` today; C linked with
`--link` could. Either implement it from the bits of the double or drop `a`/`A` so the gap is visible.

### `strtod` reads no hexadecimal floats

`KxRt.java:331` (`floatPrefix`) and `runtime.js:185` (`_strtod`) stop at `0x1p3` after the `0`. C99's `strtod`
reads it as 8.0. Worth a line in [JVM target](../jvm.md) and [JavaScript target](../js-target.md) if it stays.

### `runtime.c` lists use allocations that are never checked

`compiler/runtime/runtime.c:423` (`rt_list_new`, `malloc`) and `:443` (`rt_list_add`, `rt_gc_mem_realloc`) use the
result without a check, while the StringBuilder goes through `must_alloc`/`must_realloc` and panics with
`OutOfMemoryError`. Under `--memory=arc`, `rt_gc_mem_realloc` is `realloc`, which can return `NULL`; the next store
then writes through a null pointer. Suggest the same `must_*` helpers there.

### `rt_str_cmp` orders by UTF-8 bytes, Kotlin by UTF-16 units

`runtime.c:255` says so in its comment, but the result differs from Kotlin for real programs that sort text: a
character above U+FFFF sorts after U+E000..U+FFFF here and before them in Kotlin (surrogates are D800..DFFF), and
when one string is a prefix of the other the result is the difference in bytes, not in chars. A test in
`compiler/tests` that pins the current behaviour would at least make the gap explicit.

## Standard library

### `asReversed()` and `toSortedMap()` return copies

`compiler/src/frontend/MoreFuns.kt:16`: Kotlin's `MutableList.asReversed()` is a live view; here it is a reversed
copy, so `list.asReversed()[0] = x` changes nothing and no error says so. `MoreFuns.kt:42`: `toSortedMap()` returns
a `HashMap` that is sorted only until the next `put`. Both compile and run with a different result from Kotlin.
Suggest rejecting writes through `asReversed()` at compile time (or implementing the view), and documenting
`toSortedMap()` as a snapshot in [STATUS](../../STATUS.md).

## Tests and scripts

### No unit tests for the JavaScript runtime's helpers

`runtime.js` re-implements printf, `strtod` and Kotlin's number formatting (`_kfmt`, `_strtof`) with its own tie
rules. Only golden programs cover them. `kxfmt.h` has `compiler/tests/runtime/fmt_test.c`; a node script that feeds
the same random doubles and floats to `_kfmt` and compares with `fmt_test`'s output would cover the JavaScript
copy the same way.

### `run.py --baseline` counts improvements as regressions

`compiler/tests/upstream/run.py:202`: the help says the run fails only when a test is worse than its baseline
entry, but the check is `known.get(k) != st`, so a test that moves from `COMPILER_CRASH` to `UNSUPPORTED` fails the
job too. Either rank the statuses or reword the help.

### `import.py --update` fails on an exclude list without a header

`compiler/tests/upstream/import.py:120`: `max(...)` over the header lines raises `ValueError` when an
`exclude-*.txt` has no comment, blank or directory line. All three have one today; `default=-1` would remove the
trap.
