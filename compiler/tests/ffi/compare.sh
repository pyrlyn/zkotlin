#!/bin/bash
# Diff the Python reference and the Kotlin kxbindgen on the FFI headers.
# The first line names the tool; that one token is the only allowed difference.
set -u
root="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$root"
py=(python3 compiler/tools/kxbindgen.py)
kt=(compiler/tools/kxbindgen)
fail=0
tmp=$(mktemp -d)
norm() { sed '1s/kxbindgen\.kt/kxbindgen.py/' "$1"; }
diff_one() {
  local label=$1 pyf=$2 ktf=$3
  if diff -u <(norm "$pyf") <(norm "$ktf") >"$tmp/$label.diff"; then
    echo "PASS compare $label"
  else
    echo "FAIL compare $label"
    cat "$tmp/$label.diff"
    fail=1
  fi
}
one() {
  local h=$1 base
  base=$(basename "$h" .h)
  if ! "${py[@]}" "$h" --link libdemo.c -o "$tmp/$base.py.kt" >"$tmp/$base.py.log"; then
    echo "FAIL compare $base: python generator"; cat "$tmp/$base.py.log"; fail=1; return
  fi
  if ! "${kt[@]}" "$h" --link libdemo.c -o "$tmp/$base.kt.kt" >"$tmp/$base.kt.log"; then
    echo "FAIL compare $base: kotlin generator"; cat "$tmp/$base.kt.log"; fail=1; return
  fi
  diff_one "$base" "$tmp/$base.py.kt" "$tmp/$base.kt.kt"
  if ! "${py[@]}" "$h" --kn --link libdemo.c -o "$tmp/$base.py.kn.kt" >"$tmp/$base.py.kn.log"; then
    echo "FAIL compare $base kn: python generator"; cat "$tmp/$base.py.kn.log"; fail=1; return
  fi
  if ! "${kt[@]}" "$h" --kn --link libdemo.c -o "$tmp/$base.kt.kn.kt" >"$tmp/$base.kt.kn.log"; then
    echo "FAIL compare $base kn: kotlin generator"; cat "$tmp/$base.kt.kn.log"; fail=1; return
  fi
  diff_one "$base kn" "$tmp/$base.py.kn.kt" "$tmp/$base.kt.kn.kt"
}
one compiler/tests/ffi/gen_demo.h
for h in compiler/tests/ffi/fixtures/*.h; do
  one "$h"
done
rm -rf "$tmp"
exit "$fail"
