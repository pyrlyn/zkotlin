# FFI call benchmark: ZKotlin `external fun` vs Kotlin/Native cinterop

Harness: `bench/ffi/run.sh` (RUNS=5, MANY=1000). Same C object (`clang -O2`, no LTO, so neither side can inline the callee), 100M calls per case (10M for `bigptr`, `pt`, `cb` and `str`), warm-up, median of interleaved runs. Checksums must match.

Measured at `8470ade` plus the bench sources in this commit, on 2026-11-30 at 18:58 EET (Europe/Kiev). Wall time of the script: 40.18 s.

## Machine

- Apple M3 Max, 16 CPUs, 64 GiB RAM
- macOS 27.0.1 (Darwin 27.0.0, arm64)

## Toolchain

- ZKotlin `zkotlinc` from this tree, default `--gc` epoch and `--alloc mimalloc` (Homebrew mimalloc 3.6.0)
- Zig 0.17.1 (mise)
- C objects: conda clang 23.1.4 (mise `conda:clang` latest, `Target: arm64-apple-darwin27.0.0`), `-O2`, no LTO
- ZKotlin compile/link: Apple clang 21.0.0 (`/usr/bin/clang`, the default when `NK_CC` is unset) and LLVM opt 21.1.8 (repo `mise.toml` `conda:llvm-tools` 21)
- Kotlin/Native 2.4.21 `-opt` and `cinterop` (`~/.konan/kotlin-native-prebuilt-macos-aarch64-2.4.21`)
- Java Temurin 21.0.12, Python 3.14.7 (harness)

`ld` warned that `libgc-epoch.a` was built for macOS 27.0.1 and linked for 27.0. Warning only; the run completed and the checksums matched.

New cases (same C object, shared loop body):

- `pt`: small struct (`fb_pt`) passed by pointer, `fb_pt_dot_p`
- `cb`: `fb_apply(staticCFunction(::fb_inc), …)` (synchronous callback)
- `str`: `fb_strlen` on a 26-byte literal. ZKotlin passes a borrowed NUL-terminated `String`; Kotlin/Native goes through `memScoped { s.cstr }` on each call

By-value structs (kxbindgen's C shim) are not in this harness: they would not be a fair `external fun` vs cinterop comparison.

## Results

check: `5000499949500000 2.0 4096 49950000000 39 10000000 260000000` (identical)

| metric         | ZKotlin | K/N      | KX/KN |
|----------------|--------:|---------:|------:|
| add_ns         |   0.854 |    1.446 |  0.59 |
| scale_ns       |   1.140 |    1.441 |  0.79 |
| bigptr_ns      |   1.573 |    2.508 |  0.63 |
| many_ns        |   0.685 |    1.445 |  0.47 |
| pt_ns          |   0.852 |    1.452 |  0.59 |
| cb_ns          |   1.136 |    4.124 |  0.28 |
| str_ns         |   2.284 |  158.281 |  0.01 |
| rss_mib        |   2.422 |   15.875 |  0.15 |
| size_kib       | 165.047 |  747.992 |  0.22 |
| start_ms       |   5.501 |    5.847 |  0.94 |
| start_rss_mib  |   2.375 |    6.359 |  0.37 |
| start_size_kib | 113.508 |  482.094 |  0.24 |
| compile_ms     |    1414 |    15214 |  0.09 |

`compile_ms` for Kotlin/Native is cinterop plus `kotlinc-native`. Lower KX/KN is faster or smaller for ZKotlin.

`str_ns` is not a like-for-like marshalling comparison: ZKotlin borrows the existing String bytes; cinterop allocates a C string in an arena on every call. `cb_ns` is a C function-pointer call through `staticCFunction` on both sides.
