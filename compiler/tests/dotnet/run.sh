#!/bin/bash
# Run from any working directory. .NET missing is a failure, not a skipped green check.
set -euo pipefail
root="$(cd "$(dirname "$0")/../../.." && pwd)"
nkc="${NKC:-$root/compiler/build/zkotlinc.kexe}"
command -v dotnet >/dev/null || { echo "dotnet SDK missing" >&2; exit 1; }
tmp="$(mktemp -d "${TMPDIR:-/tmp}/zkotlin-dotnet.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
export ZKOTLIN_RUNTIME="$root/compiler/runtime/runtime.c"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/scalar.kt" -o "$tmp/scalar.dll"
dotnet "$tmp/scalar.dll" > "$tmp/scalar.out"
diff -u "$root/compiler/tests/dotnet/scalar.out" "$tmp/scalar.out"
test -s "$tmp/scalar.runtimeconfig.json"
# Real PE header; CLR execution above checks the actual managed entry point.
test "$(head -c2 "$tmp/scalar.dll")" = MZ
printf 'fun main() { val a = intArrayOf(1, 2); println(a[0]) }\n' > "$tmp/unsupported.kt"
if "$nkc" --target dotnet "$tmp/unsupported.kt" -o "$tmp/bad.dll" >"$tmp/bad.out" 2>"$tmp/bad.err"; then
    echo "unsupported array accepted" >&2; exit 1
fi
test ! -e "$tmp/bad.dll" && test ! -e "$tmp/bad.runtimeconfig.json"
grep -q 'dotnet:' "$tmp/bad.err"
printf 'existing\n' > "$tmp/existing.dll"
if "$nkc" --target dotnet "$root/compiler/tests/dotnet/scalar.kt" -o "$tmp/existing.dll" >"$tmp/existing.out" 2>"$tmp/existing.err"; then
    echo "existing output overwritten" >&2; exit 1
fi
test "$(cat "$tmp/existing.dll")" = existing
test ! -e "$tmp/existing.runtimeconfig.json"
echo "PASS .NET scalar CLR PE and unsupported array"
