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
for fixture in scalar signed cfg numeric globals heap; do
    "$nkc" --target dotnet "$root/compiler/tests/dotnet/$fixture.kt" -o "$tmp/$fixture.dll"
    dotnet "$tmp/$fixture.dll" > "$tmp/$fixture.out"
    diff -u "$root/compiler/tests/dotnet/$fixture.out" "$tmp/$fixture.out"
    test -s "$tmp/$fixture.runtimeconfig.json"
    # Real PE header; CLR execution above checks the actual managed entry point.
    test "$(head -c2 "$tmp/$fixture.dll")" = MZ
done
# Only the memory-bearing fixture needs a managed helper DLL. Validate that
# three published files alone work from another directory (no .deps/build files).
runtimes=("$tmp"/ZKotlin.Runtime.*.dll)
test "${#runtimes[@]}" -eq 1 && test -f "${runtimes[0]}"
mkdir "$tmp/clean"
cp "$tmp/heap.dll" "$tmp/heap.runtimeconfig.json" "${runtimes[0]}" "$tmp/clean/"
(cd /; dotnet "$tmp/clean/heap.dll") > "$tmp/clean/heap.out"
diff -u "$root/compiler/tests/dotnet/heap.out" "$tmp/clean/heap.out"
# A second independent output must not overwrite the first helper.
"$nkc" --target dotnet "$root/compiler/tests/dotnet/heap.kt" -o "$tmp/heap2.dll"
runtimes=("$tmp"/ZKotlin.Runtime.*.dll)
test "${#runtimes[@]}" -eq 2
dotnet "$tmp/heap2.dll" > "$tmp/heap2.out"
diff -u "$root/compiler/tests/dotnet/heap.out" "$tmp/heap2.out"
dotnet "$tmp/heap.dll" > "$tmp/heap-after-second.out"
diff -u "$root/compiler/tests/dotnet/heap.out" "$tmp/heap-after-second.out"
# Pointer-valued source global is initialized before main and shares its
# logical storage with accesses from another function.
"$nkc" --target dotnet "$root/compiler/tests/dotnet/globalptr.kt" -o "$tmp/globalptr.dll"
runtimes=("$tmp"/ZKotlin.Runtime.*.dll)
test "${#runtimes[@]}" -eq 3
dotnet "$tmp/globalptr.dll" > "$tmp/globalptr.out"
diff -u "$root/compiler/tests/dotnet/globalptr.out" "$tmp/globalptr.out"
# Independent BCL-only memory contract test in disposable scratch.
contract="$tmp/contract/compiler"
mkdir -p "$contract/tests/dotnet/memory" "$contract/runtime/dotnet/memory"
cp "$root/compiler/tests/dotnet/memory/"{Program.cs,Benchmark.cs,MemoryTests.csproj,NuGet.Config} "$contract/tests/dotnet/memory/"
cp "$root/compiler/runtime/dotnet/memory/LogicalMemory.cs" "$contract/runtime/dotnet/memory/"
dotnet build "$contract/tests/dotnet/memory/MemoryTests.csproj" --configuration Release --disable-build-servers --nologo -o "$tmp/memory-test"
dotnet "$tmp/memory-test/MemoryTests.dll"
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
