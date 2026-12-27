#!/bin/bash
# Runtime unit tests (C, host compiler): kxfmt.h's number formatting against libc (fmt_test.c), then the libc functions
# of the --target jvm runtime (KxRtTest.java) when java 21+ is on PATH. Usage: run.sh [N random values]
cd "$(dirname "$0")"
out=$(mktemp -d); trap 'rm -rf "$out"' EXIT
${NK_CC:-cc} -O2 -std=c11 -Wall -Wno-strict-aliasing fmt_test.c -lm -o "$out/fmt_test" && "$out/fmt_test" "${1:-1000000}" || exit 1
jver=$(javac -version 2>&1 | sed -n 's/^javac \([0-9]*\).*/\1/p')
if [ -z "$jver" ] || [ "$jver" -lt 21 ]; then echo "SKIP KxRt tests: javac 21+ not found"; exit 0; fi
x=(--add-exports java.base/jdk.internal.misc=ALL-UNNAMED)
javac "${x[@]}" -d "$out/jvm" ../../runtime/jvm/KxRt.java KxRtTest.java && java "${x[@]}" -cp "$out/jvm" KxRtTest
