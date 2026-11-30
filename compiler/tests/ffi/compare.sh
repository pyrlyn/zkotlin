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
one() {
  local h=$1 base
  base=$(basename "$h" .h)
  if ! "${py[@]}" "$h" --link libdemo.c -o "$tmp/$base.py.kt" >"$tmp/$base.py.log"; then
    echo "FAIL compare $base: python generator"; cat "$tmp/$base.py.log"; fail=1; return
  fi
  if ! "${kt[@]}" "$h" --link libdemo.c -o "$tmp/$base.kt.kt" >"$tmp/$base.kt.log"; then
    echo "FAIL compare $base: kotlin generator"; cat "$tmp/$base.kt.log"; fail=1; return
  fi
  if diff -u <(norm "$tmp/$base.py.kt") <(norm "$tmp/$base.kt.kt") >"$tmp/$base.diff"; then
    echo "PASS compare $base"
  else
    echo "FAIL compare $base"
    cat "$tmp/$base.diff"
    fail=1
  fi
}
one compiler/tests/ffi/gen_demo.h
for h in compiler/tests/ffi/fixtures/*.h; do
  one "$h"
done
rm -rf "$tmp"
exit "$fail"
