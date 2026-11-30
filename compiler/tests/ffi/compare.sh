#!/bin/bash
# Diff the Python reference and the Kotlin kxbindgen on the FFI headers.
# The tool name (`kxbindgen.kt` vs `kxbindgen.py`) is the only allowed difference
# (rewritten globally before the diff, including inside a --combined file and on
# the first line of a generated .shim.c). Feature flags come from <header>.flags
# when present. A shim is compared when either generator writes one.
# --combined is also generated for every header: extract-zk must match the default
# file and extract-kn must match --kn, byte-for-byte, for both tools, and the two
# combined files must match each other (after the tool-name rewrite).
set -u
root="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$root"
py=(python3 compiler/tools/kxbindgen.py)
kt=(compiler/tools/kxbindgen)
fail=0
tmp=compiler/build/compare-tmp
rm -rf "$tmp"
mkdir -p "$tmp/py" "$tmp/kt" "$tmp/py/kn" "$tmp/kt/kn" "$tmp/py/combined" "$tmp/kt/combined"
norm() { sed -e 's/kxbindgen\.kt/kxbindgen.py/g' "$1"; }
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
  if ! "${py[@]}" "$h" --kn --link libdemo.c $flags -o "$tmp/py/kn/$base.kt" >"$tmp/py/kn/$base.log"; then
    echo "FAIL compare $base kn: python generator"; cat "$tmp/py/kn/$base.log"; fail=1; return
  fi
  if ! "${kt[@]}" "$h" --kn --link libdemo.c $flags -o "$tmp/kt/kn/$base.kt" >"$tmp/kt/kn/$base.log"; then
    echo "FAIL compare $base kn: kotlin generator"; cat "$tmp/kt/kn/$base.log"; fail=1; return
  fi
  diff_one "$base kn" "$tmp/py/kn/$base.kt" "$tmp/kt/kn/$base.kt"
  if [ -f "$tmp/py/kn/$base.shim.c" ] || [ -f "$tmp/kt/kn/$base.shim.c" ]; then
    if [ ! -f "$tmp/py/kn/$base.shim.c" ] || [ ! -f "$tmp/kt/kn/$base.shim.c" ]; then
      echo "FAIL compare $base kn shim: one generator did not write a shim"
      fail=1
    else
      diff_one "$base kn shim" "$tmp/py/kn/$base.shim.c" "$tmp/kt/kn/$base.shim.c"
    fi
  fi
  if ! "${py[@]}" "$h" --combined --link libdemo.c $flags -o "$tmp/py/combined/$base.kt" >"$tmp/py/combined/$base.log"; then
    echo "FAIL compare $base combined: python generator"; cat "$tmp/py/combined/$base.log"; fail=1; return
  fi
  if ! "${kt[@]}" "$h" --combined --link libdemo.c $flags -o "$tmp/kt/combined/$base.kt" >"$tmp/kt/combined/$base.log"; then
    echo "FAIL compare $base combined: kotlin generator"; cat "$tmp/kt/combined/$base.log"; fail=1; return
  fi
  diff_one "$base combined" "$tmp/py/combined/$base.kt" "$tmp/kt/combined/$base.kt"
  if [ -f "$tmp/py/combined/$base.shim.c" ] || [ -f "$tmp/kt/combined/$base.shim.c" ]; then
    if [ ! -f "$tmp/py/combined/$base.shim.c" ] || [ ! -f "$tmp/kt/combined/$base.shim.c" ]; then
      echo "FAIL compare $base combined shim: one generator did not write a shim"
      fail=1
    else
      diff_one "$base combined shim" "$tmp/py/combined/$base.shim.c" "$tmp/kt/combined/$base.shim.c"
    fi
  fi
  extract_one() { # label expect command...
    local label=$1 expect=$2; shift 2
    if ! "$@" >"$tmp/$label.got"; then
      echo "FAIL compare $label: extract"; fail=1; return 1
    fi
    if ! diff -u "$expect" "$tmp/$label.got" >"$tmp/$label.diff"; then
      echo "FAIL compare $label"
      cat "$tmp/$label.diff"
      fail=1
      return 1
    fi
    echo "PASS compare $label"
  }
  extract_one "$base extract-zk py" "$tmp/py/$base.kt" "${py[@]}" --extract-zk "$tmp/py/combined/$base.kt" || return
  extract_one "$base extract-zk kt" "$tmp/kt/$base.kt" "${kt[@]}" --extract-zk "$tmp/kt/combined/$base.kt" || return
  extract_one "$base extract-kn py" "$tmp/py/kn/$base.kt" "${py[@]}" --extract-kn "$tmp/py/combined/$base.kt" || return
  extract_one "$base extract-kn kt" "$tmp/kt/kn/$base.kt" "${kt[@]}" --extract-kn "$tmp/kt/combined/$base.kt" || return
}
one compiler/tests/ffi/gen_demo.h
for h in compiler/tests/ffi/fixtures/*.h; do
  one "$h"
done
rm -rf "$tmp"
exit "$fail"
