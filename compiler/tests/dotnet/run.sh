#!/bin/bash
# Run from any working directory. .NET missing is a failure, not a skipped green check.
set -euo pipefail
root="$(cd "$(dirname "$0")/../../.." && pwd)"
nkc="${NKC:-$root/compiler/build/zkotlinc.kexe}"
"$root/compiler/tests/dotnet/launcher.sh"
command -v dotnet >/dev/null || { echo "dotnet SDK missing" >&2; exit 1; }
tmp="$(mktemp -d "${TMPDIR:-/tmp}/zkotlin-dotnet.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
export ZKOTLIN_RUNTIME="$root/compiler/runtime/runtime.c"
for fixture in scalar signed cfg numeric globals; do
    "$nkc" --target dotnet "$root/compiler/tests/dotnet/$fixture.kt" -o "$tmp/$fixture.dll"
    dotnet "$tmp/$fixture.dll" > "$tmp/$fixture.out"
    diff -u "$root/compiler/tests/dotnet/$fixture.out" "$tmp/$fixture.out"
    test -s "$tmp/$fixture.runtimeconfig.json"
    # Real PE header; CLR execution above checks the actual managed entry point.
    test "$(head -c2 "$tmp/$fixture.dll")" = MZ
done
cat > "$tmp/divzero.kt" <<'EOF'
fun denominator(x: Int): Int = x - 7
fun main() { println(42 / denominator(7)) }
EOF
"$nkc" --target dotnet "$tmp/divzero.kt" -o "$tmp/divzero.dll"
# An uncaught CLR exception must terminate without a native core dump or bogus stdout.
if (ulimit -c 0; dotnet "$tmp/divzero.dll") >"$tmp/divzero.out" 2>"$tmp/divzero.err"; then
    echo "division by zero unexpectedly returned" >&2; exit 1
fi
test ! -s "$tmp/divzero.out"
grep -q 'System.ArithmeticException: / by zero' "$tmp/divzero.err"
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
