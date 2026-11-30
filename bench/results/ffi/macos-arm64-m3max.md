# FFI call benchmark: ZKotlin `external fun` vs Kotlin/Native cinterop

Harness: `bench/ffi/run.sh` (RUNS=5, MANY=1000). Same C object (`clang -O2`, no LTO, so neither side can inline the callee), 100M calls per case, warm-up, median of interleaved runs. Checksums must match.

Measured at `3bd312b13dc63361d8af3fc26920b41fe18297ff` (`cursor/kxbindgen-kotlin-a334`) on 2026-11-30 at 16:49 EET (Europe/Kiev). Wall time of the script: 30.62 s.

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

## Results

check: `5000499949500000 2.0 4096 49950000000` (identical)

| metric         | ZKotlin | K/N     | KX/KN |
|----------------|--------:|--------:|------:|
| add_ns         |   0.855 |   1.445 |  0.59 |
| scale_ns       |   1.139 |   1.444 |  0.79 |
| bigptr_ns      |   1.589 |   2.500 |  0.64 |
| many_ns        |   0.836 |   1.433 |  0.58 |
| rss_mib        |   2.406 |   6.719 |  0.36 |
| size_kib       | 164.828 | 743.383 |  0.22 |
| start_ms       |   5.872 |   6.057 |  0.97 |
| start_rss_mib  |   2.375 |   6.328 |  0.38 |
| start_size_kib | 113.320 | 482.094 |  0.24 |
| compile_ms     |    1399 |   14003 |  0.10 |

`compile_ms` for Kotlin/Native is cinterop plus `kotlinc-native`. Lower KX/KN is faster or smaller for ZKotlin.
