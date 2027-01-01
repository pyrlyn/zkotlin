#!/bin/bash
# Runtime unit tests (C, host compiler): kxfmt.h's number formatting against libc (fmt_test.c), a list that cannot grow
# (list_test.c, needs the headers of native/gc/ensure_pkg.sh), the number formatting of the --target js runtime against
# the C one (fmt_js_test.mjs) when node is on PATH, then the libc functions of the --target jvm runtime (KxRtTest.java)
# when java 21+ is.
# Usage: run.sh [N random values]
cd "$(dirname "$0")"
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
${NK_CC:-cc} -O2 -std=c11 -Wall -Wno-strict-aliasing fmt_test.c -lm -o "$out/fmt_test" && "$out/fmt_test" "${1:-1000000}" || exit 1
${NK_CC:-cc} -O1 -std=gnu11 -w -I ../../../native/gc/c list_test.c ../../../native/gc/c/rc/gc.c -lm -lpthread -o "$out/list_test" || exit 1
for c in new grow gc; do
  "$out/list_test" $c 2>"$out/err"; rc=$?
  if [ $rc -ne 1 ] || ! grep -q OutOfMemoryError "$out/err"; then echo "FAIL list_test $c: exit $rc, $(cat "$out/err")"; exit 1; fi
done
echo "PASS list_test"
if command -v node >/dev/null; then
  cat ../../runtime/js/runtime.js fmt_js_exports.js >"$out/runtime.mjs"
  "$out/fmt_test" --list "$((${1:-1000000} / 100 + 1000))" | node fmt_js_test.mjs "$out/runtime.mjs" || exit 1
else echo "SKIP runtime.js formatting: node not found"; fi
jver=$(javac -version 2>&1 | sed -n 's/^javac \([0-9]*\).*/\1/p')
if [ -z "$jver" ] || [ "$jver" -lt 21 ]; then echo "SKIP KxRt tests: javac 21+ not found"; exit 0; fi
x=(--add-exports java.base/jdk.internal.misc=ALL-UNNAMED)
javac "${x[@]}" -d "$out/jvm" ../../runtime/jvm/KxRt.java KxRtTest.java && java "${x[@]}" -cp "$out/jvm" KxRtTest
