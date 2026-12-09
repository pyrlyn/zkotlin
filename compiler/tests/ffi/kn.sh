#!/bin/bash
# Compile and run kxbindgen --kn bindings with stock Kotlin/Native.
# Skips when kotlinc-native is not installed, unless KN_STRICT=1 or GITHUB_ACTIONS
# is set: then Kotlin/Native $KN_VERSION (default 2.4.21) is required and a missing
# or different toolchain is a failure. A failed compile or a wrong result is a failure.
set -u
root="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$root"
# KN_HOME overrides. Otherwise use KN_VERSION (default 2.4.21, same pin as compiler/build.sh)
# under ~/.konan. A glob of every prebuilt would pick the oldest install first.
KN=""
KN_VERSION=${KN_VERSION:-2.4.21}
STRICT=0
if [ "${KN_STRICT:-}" = 1 ] || [ -n "${GITHUB_ACTIONS:-}" ]; then STRICT=1; fi
# Kotlin/Native is not distributed for a Linux arm64 host, so there is nothing to require there; KN_HOME still
# names one if it ever exists.
if [ "$(uname -s)-$(uname -m)" = Linux-aarch64 ] && [ -z "${KN_HOME:-}" ]; then
  echo "SKIP kxbindgen-kn: Kotlin/Native has no Linux arm64 host distribution"
  exit 0
fi
if [ -n "${KN_HOME:-}" ] && [ -x "$KN_HOME/bin/kotlinc-native" ]; then
  KN="$KN_HOME/bin/kotlinc-native"
else
  case "$(uname -s)" in Darwin) kn_os=macos;; Linux) kn_os=linux;; *) kn_os="";; esac
  case "$(uname -m)" in arm64|aarch64) kn_arch=aarch64;; x86_64|amd64) kn_arch=x86_64;; *) kn_arch="";; esac
  if [ -n "$kn_os" ] && [ -n "$kn_arch" ]; then
    cand="$HOME/.konan/kotlin-native-prebuilt-$kn_os-$kn_arch-$KN_VERSION/bin/kotlinc-native"
    [ -x "$cand" ] && KN=$cand
  fi
  if [ "$STRICT" != 1 ]; then
    if [ -z "$KN" ] && command -v kotlinc-native >/dev/null 2>&1; then
      KN=$(command -v kotlinc-native)
    fi
    if [ -z "$KN" ]; then
      for c in "$HOME"/.konan/kotlin-native-prebuilt-*/bin/kotlinc-native; do
        if [ -x "$c" ]; then KN=$c; break; fi
      done
    fi
  fi
fi
if [ -z "$KN" ]; then
  if [ "$STRICT" = 1 ]; then
    echo "FAIL kxbindgen-kn: Kotlin/Native $KN_VERSION not found (required in CI)"
    exit 1
  fi
  echo "SKIP kxbindgen-kn: kotlinc-native not found"
  exit 0
fi
CC=${CC:-clang}
fail=0
tmp=compiler/build/kn-tmp
rm -rf "$tmp"
mkdir -p "$tmp"
export TMPDIR="$tmp"
kt=(compiler/tools/kxbindgen)
check() {
  if [ "$2" = "$3" ]; then echo "PASS $1"; else echo "FAIL $1: expected '$3', got '$2'"; fail=1; fi
}
flags_of() {
  local f="${1%.h}.flags"
  if [ -f "$f" ]; then cat "$f"; fi
}
run_one() { # label header main expected c-source [gen-flag]
  local label=$1 header=$2 main=$3 expect=$4 csrc=$5
  local gen=${6:---kn}
  local flags; flags=$(flags_of "$header")
  if ! "${kt[@]}" "$header" $gen $flags -o "$tmp/$label.kt" >"$tmp/$label.gen"; then
    echo "FAIL kn-$label: generator"; cat "$tmp/$label.gen"; fail=1; return
  fi
  cat "$tmp/$label.kt" "$main" > "$tmp/$label.all.kt"
  if ! "$CC" -c "$csrc" -o "$tmp/$label.o" 2>"$tmp/$label.cc"; then
    echo "FAIL kn-$label: cc: $(cat "$tmp/$label.cc")"; fail=1; return
  fi
  local link=(-linker-option "$tmp/$label.o")
  if [ -f "$tmp/$label.shim.c" ]; then
    if ! "$CC" -c "$tmp/$label.shim.c" -o "$tmp/$label.shim.o" 2>"$tmp/$label.shim.cc"; then
      echo "FAIL kn-$label: shim cc: $(cat "$tmp/$label.shim.cc")"; fail=1; return
    fi
    link+=(-linker-option "$tmp/$label.shim.o")
  fi
  if ! "$KN" -opt "$tmp/$label.all.kt" "${link[@]}" -o "$tmp/$label" >"$tmp/$label.kn" 2>&1; then
    echo "FAIL kn-$label: kotlinc-native: $(cat "$tmp/$label.kn")"; fail=1; return
  fi
  local exe="$tmp/$label"
  [ -x "$exe.kexe" ] && exe="$exe.kexe"
  check "kn-$label" "$("$exe" 2>&1)" "$(cat "$expect")"
}
run_one gen_demo compiler/tests/ffi/gen_demo.h compiler/tests/ffi/gen_demo.main.kt compiler/tests/ffi/gen_demo.out compiler/tests/ffi/gen_demo.c
for h in compiler/tests/ffi/fixtures/*.h; do
  base=$(basename "$h" .h)
  run_one "$base" "$h" "${h%.h}.main.kt" "${h%.h}.out" "${h%.h}.c"
done
# One shared combined file, compiled by kotlinc-native as-is (//@zk lines are comments).
run_one combined-mode compiler/tests/ffi/fixtures/combined.h \
  compiler/tests/ffi/fixtures/combined.main.kt compiler/tests/ffi/fixtures/combined.out \
  compiler/tests/ffi/fixtures/combined.c --combined
rm -rf "$tmp"
exit "$fail"
