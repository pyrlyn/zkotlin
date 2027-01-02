---
title: Using zkotlinc
tags:
  - zkotlin
  - guide
---

# Using `zkotlinc`

```
zkotlinc <input.kt> -o <output> [options]
```

`bin/zkotlinc` builds `compiler/build/zkotlinc.kexe` on first use, sets `ZKOTLIN_RUNTIME` to
the in-repo runtime (falling back to deprecated `NEWKOTLIN_RUNTIME` if unset), and uses the `opt`
pinned by the repo's `mise.toml` unless `NK_OPT` is set. `bin/newkotlinc` is a deprecated alias for
`bin/zkotlinc`.

## Options

| Option | Meaning |
| --- | --- |
| `-o <output>` | Output binary (or IR file with `-S`). Required. |
| `--target <t>`, `--target=<t>` | `native` (default); `wasm`: the same LLVM IR for wasm32-wasi, linked into a `.wasm` module (see [Wasm target](#wasm-target)); `js`: one JavaScript file for node (see [js-target.md](js-target.md)); `jvm`: an executable jar (see [jvm.md](jvm.md)). |
| `--runtime <file.c>` | C runtime to link. Default: `$ZKOTLIN_RUNTIME`, else `compiler/runtime/runtime.c`. |
| `--emit-llvm` | Also keep `<output>.ll`. |
| `--minify` | `--target=js`: minify the output with esbuild or bun, whichever is on `PATH` (or `NK_MINIFIER`, a path to one of them). |
| `-S` | Write only the LLVM IR to `<output>`; nothing is compiled or linked. |
| `--cc <clang>` | C compiler and linker. Default: `$NK_CC`, Apple clang at `/usr/bin/clang`, the newest mise `conda:clang`, else `clang`. A path to an executable is used as is (spaces included); anything else is split on whitespace into a command with arguments (`zig cc -target wasm32-wasi`). |
| `--cflags "<flags>"` | Optimization flags for clang, split on whitespace (no shell quoting: each word is one argument). Default: `-O3 -flto`. |
| `--opt <path>` | LLVM `opt` run on the IR before linking; see [toolchain.md](toolchain.md) for how it is found. |
| `--no-opt` | Skip the `opt` step. |
| `--leak-check` | Count live runtime objects and report at exit; the program exits 3 on a leak. With `--memory=arc` the report names the classes of the live objects. |
| `--alloc <a>` | `mimalloc` (default), `malloc` or `pool`. |
| `--gc <name>`, `--gc=<name>` | Collector: `epoch` / `perceus` / `incremental` / `compact` / `rc` (default `$ZGC` or `epoch`; for `--target=js`: `rc` when the program allocates no possibly cyclic object, else `compact`; js has no threads for `epoch`). Caps from `native/gc/c/<name>/`; `compact` exists only in Zig (`--gc-runtime=zig`). |
| `--memory <gc\|arc>`, `--memory=<m>` | Memory management. `gc` (default): the collector chosen by `--gc`. `arc`: automatic reference counting with its own runtime, no collector; native target only, `--gc` and `--gc-runtime` do not apply, `--alloc` is `mimalloc` or `malloc`. See [arc.md](../compiler/docs/arc.md). |
| `--arc-cycles <warn\|error\|allow>`, `--arc-cycles=<m>` | `--memory=arc`: classes that can form a reference cycle are reported as a warning (default), as an error that stops the compile, or not at all. |
| `--arc-opt <on\|off\|report>`, `--arc-opt=<m>` | `--memory=arc`: remove retain/release pairs that cancel out (default `on`); `report` also prints how many were removed. |
| `--gc-runtime <zig\|c>` | Collector backend (default `$ZKOTLIN_GC_RUNTIME` or `zig`). `zig` links `libgc-<name>.a`; `c` compiles `native/gc/c/<name>/gc.c`. Shared `runtime.c` always. |
| `-h`, `--help` | Print the usage text. |

## Environment

| Variable | Used for |
| --- | --- |
| `ZKOTLIN_RUNTIME` | Default `--runtime`. |
| `ZGC` | Default `--gc`. Deprecated names, read when `ZGC` is unset or empty: `ZKOTLIN_GC`, then `NEWKOTLIN_GC`. |
| `ZGC_DIR` | Caps / `zgc.h` / C `gc.c` tree (default: `native/gc/c`, filled by `native/gc/ensure_pkg.sh` from the pyrlyn/zgc pin). Deprecated names, read when `ZGC_DIR` is unset or empty: `ZKOTLIN_GC_DIR`, then `NEWKOTLIN_GC_DIR`. |
| `ZKOTLIN_GC_RUNTIME` | `zig` (default) or `c` — collector backend language. |
| `ZKOTLIN_GC_ZIG_LIB_DIR` | Directory with `libgc-<name>.a` (default: `native/gc/zig/zig-out/lib`). |
| `ZKOTLIN_GC_ZIG_WASM_LIB_DIR` | Same for `--target=wasm` and the `libgc-<name>.bc` of `--target=js` (default: `native/gc/zig/zig-out/wasm32-wasi/lib`). |
| `ZKOTLIN_ARC_LIB_DIR` | Directory with `libzkarc.a` and `libzkarc-lc.a` for `--memory=arc` (default: `compiler/runtime/arc/zig-out/lib` next to the runtime; `bin/zkotlinc` builds it there). |
| `ZKOTLIN_MIMALLOC_DIR` | Where to find `libmimalloc`. |
| `NK_CC`, `NK_OPT` | Default C compiler and `opt`. |
| `NK_WASM_CC` | C compiler and linker for `--target=wasm`, C compiler for `--target=js` (default: `zig cc -target wasm32-wasi`). |

The other `ZKOTLIN_*` variables also work under the deprecated `NEWKOTLIN_` prefix (`NEWKOTLIN_RUNTIME`,
`NEWKOTLIN_GC_RUNTIME`, `NEWKOTLIN_GC_ZIG_LIB_DIR`, `NEWKOTLIN_GC_ZIG_WASM_LIB_DIR`,
`NEWKOTLIN_MIMALLOC_DIR`, and `NEWKOTLIN_NO_BORROW_FIELD_LOCALS`) are still read when the corresponding
`ZKOTLIN_` name is unset or empty. `ZGC` and `ZGC_DIR` replace `ZKOTLIN_GC` and `ZKOTLIN_GC_DIR`, which
keep working as deprecated fallbacks (as do `NEWKOTLIN_GC` and `NEWKOTLIN_GC_DIR`). New scripts should use `ZGC`,
`ZGC_DIR` and the other `ZKOTLIN_*` names. `bin/newkotlinc` is kept as a
wrapper that execs `bin/zkotlinc`. Building the compiler itself accepts `ZKOTLIN_KN_FLAGS` (or deprecated
`NEWKOTLIN_KN_FLAGS`) for extra `kotlinc-native` flags such as `-opt`.

Tools are started from an argument vector with `posix_spawnp` (`compiler/src/driver/Process.kt`), never through a
shell: paths and values with spaces, quotes, `$`, `;` or glob characters reach them literally. The only shell the
driver involves is `sh <gc>/config.sh` (a collector's flag script) and the `sh` launcher written in front of a
`--target jvm` jar, which is part of the output program.

## Wasm target

`--target=wasm` reuses the whole native pipeline: the frontend, `NativeBackend` (with `LlvmTarget.WASM32`:
wasm32 triple and data layout, 32-bit `size_t`/`long` for libc calls, entry `__main_argc_argv`), `opt`,
`runtime.c` and a pyrlyn/zgc collector. Objects live in linear memory and are managed by the collector, not by the
engine's GC. Defaults and limits:

- `--gc perceus` (synchronous cycle collection; `incremental` and `rc` also work; `epoch` needs threads),
  `--alloc pool` (default: size-class free lists on 64 KB slabs for objects; 1.2-2x faster than wasi-libc malloc
  on allocation-heavy programs, bigheap 399 -> 200 ms) or `malloc` (wasi-libc); no `--link`.
- `--gc-runtime=zig` (default) links the Zig collectors built for wasm32-wasi:
  `native/gc/zig/zig-out/wasm32-wasi/lib/libgc-<name>.a` (or `$ZKOTLIN_GC_ZIG_WASM_LIB_DIR`), a separate prefix
  so the host archives in `zig-out/lib` stay intact. `bin/zkotlinc --target=wasm` rebuilds them like the host
  ones; `bin/zkotlinc --gc-libs-only --target=wasm [--gc ...] [--alloc ...]` only builds them. Direct
  `zkotlinc.kexe` needs them built first. `--gc-runtime=c` compiles `native/gc/c/<name>/gc.c` instead.
- Linker: `zig cc -target wasm32-wasi` (clang 21 with wasi-libc and wasm-ld), so `opt` must be LLVM 21 or older;
  links with `-s -Wl,-z,stack-size=8388608`.
- Run with any WASI preview1 host, e.g. `node bench/wasm/run.mjs main.wasm` (preopens the current directory).
- Calls in the loops of `main` to functions that loop (directly or through their callees) are not inlined into
  `main` (`WasmHotCalls.kt`): V8 has no on-stack replacement for wasm, so code inlined into `main`, which runs
  once, would stay baseline (Liftoff) code; a call gets optimized after a few calls (nbody 136 -> 52 ms).
- No printf, qsort or strtod in the runtime: numbers are formatted by `compiler/runtime/kxfmt.h` (shortest
  round-trip digits with exact big-number arithmetic, the same text as the former `snprintf`/`strtod` loop;
  `compiler/tests/runtime/run.sh` compares the two), so a module is about 12-17 KB instead of 42-46 KB.

Golden tests on wasm: `compiler/tests/wasm/run.sh` (233 of 234 pass; `coroutine_cps_core` fails because
`kxCoStart` does not keep its function value alive, a use-after-free that also crashes native builds with
`--alloc malloc --gc=perceus`; listed in `compiler/tests/wasm/known-failures.txt`, reported as XFAIL).
Module size: `compiler/tests/wasm/size.sh` checks the budgets and forbidden libc functions in
`compiler/tests/wasm/size-budget.txt`. Performance: `compiler/tests/wasm/perf.sh` compares two builds or engine
settings of a benchmark under node and checks the ratio against `compiler/tests/wasm/perf-limits.txt`. CI runs all three.

Benchmarks against JetBrains Kotlin/Wasm: `bench/wasm/build.sh && bench/wasm/run.py` (results in
`bench/results/wasm/table.md`).

## Language notes

These are always on; none of them has a flag.

- **Strings** are UTF-8. `length`, indexing and `for (c in s)` use bytes. A byte of a character outside ASCII is a
  `Char` of its own (0xDC00 + the byte), which is written back as that byte, so `substring`, `split`, `filter` or a loop
  that copies the chars of a text keep it intact. Its `code` is the byte. `s[i]` outside that range throws
  `IndexOutOfBoundsException` (or aborts through `rt_oob` when the program has no `try`). `hashCode` follows
  Kotlin's UTF-16 formula; ordering (`<` on strings) does not. See
  [ARCHITECTURE.md](../compiler/docs/ARCHITECTURE.md).
- **Shifts** on `UInt` and `ULong` are unsigned and keep 32 or 64 bits. The shift count is masked to 31 or 63 bits.
- **Views of collections** are copies: `keys`, `values` and `entries` of a map, `subList` and `asReversed` of a list
  do not follow later changes of the collection. A change written directly on the view (`m.keys.remove(k)`,
  `m.values.removeAll { }`, `xs.subList(0, 2).clear()`, `xs.subList(0, 2)[1] = x`) changes the collection itself.
  Every change through `asReversed` and every change through a variable that holds a view is a compile error, also
  `r[i] = x`, `r[i]++` and `r += x`. A view passed to a function is a plain copy there. `MutableIterator.remove()`
  and `MutableEntry.setValue()` change the collection.
- **`toSortedMap()`** returns a snapshot: a map with the entries sorted once. A later `put` of a new key goes to the
  end, not to its sorted place, and the map does not follow the one it was made from.
- **`suspend fun main`** may sit after `;` on the same line as another declaration. It runs inside `runBlocking`.

## Exit codes

`zkotlinc` exits 0 on success, 1 on a compile error, a missing tool or an unsupported target,
and 2 on a usage error or an unknown `--gc`. With `--arc-cycles=error` a possible reference cycle is a compile
error (1).

## Example

```bash
printf 'fun main() {\n    println("Hello from ZKotlin")\n}\n' > /tmp/hello.kt
bin/zkotlinc /tmp/hello.kt -o /tmp/hello --gc=rc --emit-llvm
/tmp/hello                     # Hello from ZKotlin; /tmp/hello.ll holds the IR
```
