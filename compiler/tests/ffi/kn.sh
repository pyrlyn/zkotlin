#!/bin/bash
# Compile and run kxbindgen --kn bindings with stock Kotlin/Native.
# Skips when kotlinc-native is not installed. A failed compile or a wrong result is a failure.
set -u
root="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$root"
KN=""
if [ -n "${KN_HOME:-}" ] && [ -x "$KN_HOME/bin/kotlinc-native" ]; then
  KN="$KN_HOME/bin/kotlinc-native"
elif command -v kotlinc-native >/dev/null 2>&1; then
  KN=$(command -v kotlinc-native)
else
  for c in "$HOME"/.konan/kotlin-native-prebuilt-*/bin/kotlinc-native; do
    if [ -x "$c" ]; then KN=$c; break; fi
  done
fi
if [ -z "$KN" ]; then
  echo "SKIP kxbindgen-kn: kotlinc-native not found"
  exit 0
fi
CC=${CC:-clang}
fail=0
tmp=$(mktemp -d)
kt=(compiler/tools/kxbindgen)
check() {
  if [ "$2" = "$3" ]; then echo "PASS $1"; else echo "FAIL $1: expected '$3', got '$2'"; fail=1; fi
}
run_one() { # label header main expected c-source
  local label=$1 header=$2 main=$3 expect=$4 csrc=$5
  if ! "${kt[@]}" "$header" --kn -o "$tmp/$label.kt" >"$tmp/$label.gen"; then
    echo "FAIL kn-$label: generator"; cat "$tmp/$label.gen"; fail=1; return
  fi
  cat "$tmp/$label.kt" "$main" > "$tmp/$label.all.kt"
  if ! "$CC" -c "$csrc" -o "$tmp/$label.o" 2>"$tmp/$label.cc"; then
    echo "FAIL kn-$label: cc: $(cat "$tmp/$label.cc")"; fail=1; return
  fi
  if ! "$KN" -opt "$tmp/$label.all.kt" -linker-option "$tmp/$label.o" -o "$tmp/$label" >"$tmp/$label.kn" 2>&1; then
    echo "FAIL kn-$label: kotlinc-native: $(cat "$tmp/$label.kn")"; fail=1; return
  fi
  local exe="$tmp/$label"
  [ -x "$exe.kexe" ] && exe="$exe.kexe"
  check "kn-$label" "$("$exe" 2>&1)" "$(cat "$expect")"
}
run_one gen_demo compiler/tests/ffi/gen_demo.h compiler/tests/ffi/gen_demo.main.kt compiler/tests/ffi/gen_demo.out compiler/tests/ffi/gen_demo.c
run_one edge compiler/tests/ffi/fixtures/edge.h compiler/tests/ffi/fixtures/edge.main.kt compiler/tests/ffi/fixtures/edge.out compiler/tests/ffi/fixtures/edge.c
rm -rf "$tmp"
exit "$fail"
