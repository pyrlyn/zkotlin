#!/bin/bash
# Diff the Python reference and the Kotlin kxbindgen on the FFI headers.
# The first line names the tool; that one token is the only allowed difference
# (also on the first line of a generated .shim.c). Feature flags come from
# <header>.flags when present. A shim is compared when either generator writes one.
set -u
root="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$root"
py=(python3 compiler/tools/kxbindgen.py)
kt=(compiler/tools/kxbindgen)
fail=0
tmp=compiler/build/compare-tmp
rm -rf "$tmp"
mkdir -p "$tmp/py" "$tmp/kt"
norm() { sed -e '1s/kxbindgen\.kt/kxbindgen.py/' "$1"; }
flags_of() {
  local f="${1%.h}.flags"
  if [ -f "$f" ]; then cat "$f"; fi
}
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
  local h=$1 base flags
  base=$(basename "$h" .h)
  flags=$(flags_of "$h")
  if ! "${py[@]}" "$h" --link libdemo.c $flags -o "$tmp/py/$base.kt" >"$tmp/py/$base.log"; then
    echo "FAIL compare $base: python generator"; cat "$tmp/py/$base.log"; fail=1; return
  fi
  if ! "${kt[@]}" "$h" --link libdemo.c $flags -o "$tmp/kt/$base.kt" >"$tmp/kt/$base.log"; then
    echo "FAIL compare $base: kotlin generator"; cat "$tmp/kt/$base.log"; fail=1; return
  fi
  diff_one "$base" "$tmp/py/$base.kt" "$tmp/kt/$base.kt"
  if [ -f "$tmp/py/$base.shim.c" ] || [ -f "$tmp/kt/$base.shim.c" ]; then
    if [ ! -f "$tmp/py/$base.shim.c" ] || [ ! -f "$tmp/kt/$base.shim.c" ]; then
      echo "FAIL compare $base shim: one generator did not write a shim"
      fail=1
    else
      diff_one "$base shim" "$tmp/py/$base.shim.c" "$tmp/kt/$base.shim.c"
    fi
  fi
  if ! "${py[@]}" "$h" --kn --link libdemo.c $flags -o "$tmp/py/$base.kn.kt" >"$tmp/py/$base.kn.log"; then
    echo "FAIL compare $base kn: python generator"; cat "$tmp/py/$base.kn.log"; fail=1; return
  fi
  if ! "${kt[@]}" "$h" --kn --link libdemo.c $flags -o "$tmp/kt/$base.kn.kt" >"$tmp/kt/$base.kn.log"; then
    echo "FAIL compare $base kn: kotlin generator"; cat "$tmp/kt/$base.kn.log"; fail=1; return
  fi
  diff_one "$base kn" "$tmp/py/$base.kn.kt" "$tmp/kt/$base.kn.kt"
  if [ -f "$tmp/py/$base.kn.shim.c" ] || [ -f "$tmp/kt/$base.kn.shim.c" ]; then
    if [ ! -f "$tmp/py/$base.kn.shim.c" ] || [ ! -f "$tmp/kt/$base.kn.shim.c" ]; then
      echo "FAIL compare $base kn shim: one generator did not write a shim"
      fail=1
    else
      diff_one "$base kn shim" "$tmp/py/$base.kn.shim.c" "$tmp/kt/$base.kn.shim.c"
    fi
  fi
}
one compiler/tests/ffi/gen_demo.h
for h in compiler/tests/ffi/fixtures/*.h; do
  one "$h"
done
rm -rf "$tmp"
exit "$fail"
