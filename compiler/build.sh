#!/bin/bash
# Builds the ZKotlin compiler (zkotlinc) with Kotlin/Native into compiler/build/ (debug build;
# set ZKOTLIN_KN_FLAGS=-opt for an optimized compiler binary, with deprecated NEWKOTLIN_KN_FLAGS
# as a fallback). Warnings are errors (-Werror).
#
# ZKOTLIN_KN_TARGET=<Kotlin/Native target> builds the compiler for another machine, into
# compiler/build/<target>/zkotlinc.kexe. That is the only way to get one for Linux arm64 (linux_arm64):
# Kotlin/Native runs on macOS and on Linux x86_64, not on Linux arm64.
set -e
cd "$(dirname "$0")"
# Kotlin/Native for the host (KONANC overrides; KN_VERSION picks the release under ~/.konan).
KN_VERSION=${KN_VERSION:-2.4.21}
case "$(uname -s)" in Darwin) kn_os=macos;; Linux) kn_os=linux;; *) echo "unsupported host OS: $(uname -s)" >&2; exit 1;; esac
case "$(uname -m)" in arm64|aarch64) kn_arch=aarch64;; x86_64|amd64) kn_arch=x86_64;; *) echo "unsupported host CPU: $(uname -m)" >&2; exit 1;; esac
if [ "$kn_os-$kn_arch" = linux-aarch64 ] && [ -z "${KONANC:-}" ]; then
  echo "Kotlin/Native has no Linux arm64 host distribution. Build the compiler on macOS or Linux x86_64 with" >&2
  echo "ZKOTLIN_KN_TARGET=linux_arm64 compiler/build.sh and copy compiler/build/linux_arm64/zkotlinc.kexe to" >&2
  echo "compiler/build/zkotlinc.kexe on this machine (docs/toolchain.md)." >&2
  exit 1
fi
KN=${KONANC:-$HOME/.konan/kotlin-native-prebuilt-$kn_os-$kn_arch-$KN_VERSION/bin/kotlinc-native}
[ -x "$KN" ] || { echo "Kotlin/Native not found: $KN (install kotlin-native-prebuilt-$kn_os-$kn_arch-$KN_VERSION into ~/.konan or set KONANC)" >&2; exit 1; }
target=${ZKOTLIN_KN_TARGET:-}
case "$target" in *[!a-z0-9_]*) echo "ZKOTLIN_KN_TARGET must be a Kotlin/Native target name such as linux_arm64, got '$target'" >&2; exit 1;; esac
# A cross build has its own directory: the interop library is built per target as well.
if [ -n "$target" ]; then out=build/$target; tflag="-target $target"; else out=build; tflag=; fi
mkdir -p "$out"
# interop/kxproc.def: posix_spawn and the environment block for the driver's process runner (src/driver/Process.kt);
# rebuilt when the .def changes. CINTEROP overrides the cinterop next to kotlinc-native.
case "$KN" in */*) CINTEROP=${CINTEROP:-$(dirname "$KN")/cinterop};; *) CINTEROP=${CINTEROP:-cinterop};; esac
if [ ! -f "$out/kxproc.klib" ] || [ interop/kxproc.def -nt "$out/kxproc.klib" ]; then
  "$CINTEROP" -def interop/kxproc.def $tflag -o "$out/kxproc" >/dev/null
fi
"$KN" $(find src -name "*.kt" | sort) -l "$out/kxproc.klib" $tflag -e zkotlin.main -Werror ${ZKOTLIN_KN_FLAGS:-${NEWKOTLIN_KN_FLAGS:-}} -o "$out/zkotlinc"
echo "built compiler/$out/zkotlinc.kexe"
