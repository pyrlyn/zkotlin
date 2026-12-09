# Allocator, LLVM opt and garbage collector

## Allocator and LLVM opt

`zkotlinc` links [mimalloc](https://github.com/microsoft/mimalloc) by default (`--alloc mimalloc`).
The library directory is taken from `$ZKOTLIN_MIMALLOC_DIR` (or deprecated `$NEWKOTLIN_MIMALLOC_DIR`), then `pkg-config --variable=libdir mimalloc`,
then `/opt/homebrew/opt/mimalloc/lib`, `/usr/local/opt/mimalloc/lib`, `/usr/local/lib`, `/usr/lib`.
If none has `libmimalloc`, compilation fails with an error. Install with `brew install mimalloc`.

Before linking, `zkotlinc` runs LLVM `opt` on the generated IR (`lto-pre-link<O3>` with the default `-flto`,
otherwise `default<O3>`); `--no-opt` skips it. `opt` is taken from `--opt <path>`, then `$NK_OPT`, `opt` on `PATH`,
`xcrun --find opt`, `$CONDA_PREFIX/bin/opt`, `/opt/homebrew/opt/llvm/bin/opt`, `/usr/local/opt/llvm/bin/opt`,
mise `conda:llvm-tools` installs (`~/.local/share/mise/installs/conda-llvm-tools/*`, newest version), the newest
Homebrew `llvm@N`, then mise `llvm` installs. Apple's Xcode toolchain does not ship `opt`. The repo's `mise.toml`
installs `conda:llvm-tools` and `conda:clang` (both latest, same LLVM version): run `mise install` once (no shell
activation needed). The C compiler/linker is `--cc`, then `$NK_CC`, then Apple clang at `/usr/bin/clang`, then the newest mise
`conda:clang`, else `clang` on `PATH`. opt must not be newer than the C compiler's LLVM (older clangs cannot read newer IR); discovery picks
a compatible opt and rejects an incompatible explicit one. Alternatively `brew install llvm` or point `NK_OPT` /
`NK_CC` at any matching LLVM.
If none is found, compilation fails with an error.

- `--alloc malloc`: system malloc/free (used for ASan and macOS `leaks` in `compiler/tests/leaks/run.sh`).
- `--alloc pool`: built-in free-list pool.

## Garbage collector

The memory manager lives in [`native/gc/c`](../native/gc/c/README.md) behind a stable interface and is
selected per build: `--gc=epoch` (deferred RC + background cycle collection, the default; `--gc=default` is an alias),
`--gc=perceus` (RC + synchronous cycle collector, the default before epoch; formerly `--gc=default`), `--gc=rc` (no cycle collector).
GC benchmarks: [`bench/gc`](../bench/gc/README.md).

`--gc=incremental` (budgeted cycle collector steps) is also available; see [usage.md](usage.md).

## ARC runtime

`--memory=arc` links no collector. Its runtime is [`compiler/runtime/arc`](../compiler/runtime/arc/README.md)
(Zig 0.17.1, the version the collectors already need; no other dependency): `zig build` there writes
`zig-out/lib/libzkarc.a` and `libzkarc-lc.a` (`--leak-check`), and `bin/zkotlinc` runs it when `--memory=arc` is
given. `zkotlinc.kexe` called directly expects the archives to exist (`ZKOTLIN_ARC_LIB_DIR` overrides the
directory). `runtime.c` still includes `kxgc.h` from the zgc pin, so `native/gc/ensure_pkg.sh` must have run; no
zgc code is linked. See [arc.md](../compiler/docs/arc.md).

## Platforms

Where the compiler itself runs, and what each platform needs. "Run in CI" means a job of
[`compiler.yml`](../.github/workflows/compiler.yml) on a hosted runner of that platform; a platform that is
only cross-compiled is not listed as supported.

| Platform | Compiler binary | Toolchain for compiling programs | Checked |
| --- | --- | --- | --- |
| macOS arm64 | Built on the machine with Kotlin/Native 2.4.21 (`compiler/build.sh`) | Xcode command line tools, LLVM `opt` and a `clang` of the same major, Zig 0.17.1, `mimalloc` (Homebrew) | CI job `test` (`macos-26`): `compiler/test.sh`, wasm, runtime and upstream tests |
| Linux x86_64 | Built on the machine with Kotlin/Native 2.4.21 | `clang` and `opt` of the same LLVM major, Zig 0.17.1, `libmimalloc-dev` | CI job `linux` (`ubuntu-26.04`): `compiler/test.sh`, .NET and upstream tests |
| Linux arm64 | Cross-built on macOS or Linux x86_64: `ZKOTLIN_KN_TARGET=linux_arm64 compiler/build.sh`, then `compiler/build/linux_arm64/zkotlinc.kexe` is copied to `compiler/build/zkotlinc.kexe` on the arm64 machine | As Linux x86_64 | CI job `linux-arm64` (`ubuntu-26.04-arm`): the ARC suite, `compiler/tests/arc/run.sh`. The modes with a collector are **not** usable there yet, see below |

Linux, both architectures:

- **No GCC compiler.** `gcc` is never run and need not be installed: `clang` compiles and links. On Debian and
  Ubuntu the `clang` package depends on `libgcc-N-dev`, whose start files (`crtbegin.o`) and `libgcc.a` clang
  links by default; that package holds no compiler.
- **What a compiled program needs at run time**: the C library, and `libmimalloc.so` with the default
  `--alloc mimalloc` (`--alloc malloc` removes it). Checked with `ldd` on an ARC program on Linux arm64.
- **What the compiler binary needs at run time**: glibc, `libcrypt.so.1` and `libgcc_s.so.1` (the unwinder
  Kotlin/Native links its programs against). The Ubuntu 26.04 base image and the hosted runner have all three;
  nothing is installed for the compiler itself. Kotlin/Native builds it against glibc 2.25 (arm64) and 2.19
  (x86_64).
- **Sanitizer tests** need the compiler-rt runtimes (`libclang-rt-dev` on Ubuntu, a recommended package of
  `clang`). In a Docker container ThreadSanitizer also needs `--security-opt seccomp=unconfined`: it switches
  address-space randomization off for itself, and Docker's default profile forbids that. Without it the ARC
  suite reports the ThreadSanitizer checks as failed or skipped, not as passed.

Linux arm64, specifically:

- Kotlin/Native has no Linux arm64 host distribution, so `compiler/build.sh` refuses to run there and says how
  to cross-build. The cross build downloads Kotlin/Native's arm64 sysroot on first use.
- `compiler/tests/linux-arm64/run.sh [command]` reproduces the platform from macOS or Linux x86_64: it
  cross-builds the compiler, builds an Ubuntu 26.04 arm64 image with the toolchain above
  ([Dockerfile](../compiler/tests/linux-arm64/Dockerfile)) and runs the command (default: the ARC suite) in a
  container on a copy of the checkout.
- **`--gc=epoch` (the default of `--memory=gc`) does not work**: the pinned pyrlyn/zgc (`5180e36`) keeps a page
  bitmap for 47-bit addresses and stops with `epoch GC: heap address outside the page bitmap` on this
  platform's 48-bit ones, so `compiler/test.sh` fails there (151 failed checks in the container run, all the
  inspected ones with that message) and CI runs the ARC suite only. `--memory=arc` links no collector and is
  not affected.
- **Why the pin has not been moved.** [zgc#26](https://github.com/pyrlyn/zgc/pull/26) (`1688920`) fixes the
  bitmap: with it every Kotlin check of `compiler/test.sh` passes in the Linux arm64 container (817) and on
  macOS arm64 (1207). But the test that commit adds compiles a file its package does not ship
  (`artifacts/c-baseline/host/kx_runtime_host.c`), so `zig build test` of the collectors, a step of
  `compiler/test.sh`, fails on every platform. zgc repaired that together with its API rename (zgc#34), so the
  fix reaches this repository with the migration to that API; `linux-arm64` then runs `compiler/test.sh`.

Not supported: macOS x86_64 and Windows. The ARC runtime archive cross-compiles for both, but the compiler
does not run on them and nothing is tested there.

