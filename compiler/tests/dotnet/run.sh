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
python3 "$root/compiler/tests/dotnet/pecheck.py" --self-test >/dev/null
pecheck() { python3 "$root/compiler/tests/dotnet/pecheck.py" --require-entry "$1"; }
for fixture in scalar signed cfg numeric globals heap; do
    "$nkc" --target dotnet "$root/compiler/tests/dotnet/$fixture.kt" -o "$tmp/$fixture.dll"
    dotnet "$tmp/$fixture.dll" > "$tmp/$fixture.out"
    diff -u "$root/compiler/tests/dotnet/$fixture.out" "$tmp/$fixture.out"
    test -s "$tmp/$fixture.runtimeconfig.json"
    test -s "$tmp/$fixture.deps.json"
    test -s "$tmp/$fixture.pdb"
    # DOS/PE header, CLI runtime header, IL-only flag, metadata root, and entry point.
    pecheck "$tmp/$fixture.dll"
done
# Only the memory-bearing fixture needs a managed helper DLL. Validate that
# the DLL, runtimeconfig and helper alone work from another directory. The
# dependency manifest is published beside them and is not required to launch.
runtimes=("$tmp"/ZKotlin.Runtime.*.dll)
test "${#runtimes[@]}" -eq 1 && test -f "${runtimes[0]}"
test -s "$tmp/heap.deps.json"
mkdir "$tmp/clean"
cp "$tmp/heap.dll" "$tmp/heap.runtimeconfig.json" "${runtimes[0]}" "$tmp/clean/"
(cd /; dotnet "$tmp/clean/heap.dll") > "$tmp/clean/heap.out"
diff -u "$root/compiler/tests/dotnet/heap.out" "$tmp/clean/heap.out"
# The helper is named after its sources and the SDK, so a second program in the directory reuses the file.
cp "${runtimes[0]}" "$tmp/published-runtime"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/heap.kt" -o "$tmp/heap2.dll"
runtimes=("$tmp"/ZKotlin.Runtime.*.dll)
test "${#runtimes[@]}" -eq 1
cmp "$tmp/published-runtime" "${runtimes[0]}"
dotnet "$tmp/heap2.dll" > "$tmp/heap2.out"
diff -u "$root/compiler/tests/dotnet/heap.out" "$tmp/heap2.out"
dotnet "$tmp/heap.dll" > "$tmp/heap-after-second.out"
diff -u "$root/compiler/tests/dotnet/heap.out" "$tmp/heap-after-second.out"
# A memory program published from another directory, inside a repository, is byte-identical and
# carries neither the build directory nor the repository's commit.
mkdir "$tmp/heap-again"
git -C "$tmp/heap-again" init -q
git -C "$tmp/heap-again" -c user.name=test -c user.email=test@example.invalid commit -q --allow-empty -m test
"$nkc" --target dotnet "$root/compiler/tests/dotnet/heap.kt" -o "$tmp/heap-again/heap.dll"
for file in heap.dll heap.pdb heap.deps.json heap.runtimeconfig.json "$(basename "${runtimes[0]}")"; do
    cmp "$tmp/$file" "$tmp/heap-again/$file"
done
if grep -a -q -F "$(basename "$tmp")" "$tmp/heap.dll" "${runtimes[0]}"; then echo "published assembly names the build directory" >&2; exit 1; fi
# A file with the helper's name and other contents is neither replaced nor used.
mkdir "$tmp/heap-foreign"
foreign="$tmp/heap-foreign/$(basename "${runtimes[0]}")"
printf 'existing\n' > "$foreign"
if "$nkc" --target dotnet "$root/compiler/tests/dotnet/heap.kt" -o "$tmp/heap-foreign/heap.dll" >"$tmp/foreign.out" 2>"$tmp/foreign.err"; then
    echo "foreign runtime accepted" >&2; exit 1
fi
grep -q 'exists with other contents' "$tmp/foreign.err"
test "$(cat "$foreign")" = existing
test "$(ls -A "$tmp/heap-foreign")" = "$(basename "$foreign")"
# A missing SDK and one that is too old are named before anything is built or published.
mkdir "$tmp/old-sdk" "$tmp/no-sdk"
printf '#!/bin/sh\n[ "$1" = --version ] && { echo 8.0.400; exit 0; }\nexit 99\n' > "$tmp/old-sdk/dotnet"
printf '#!/bin/sh\nexit 145\n' > "$tmp/no-sdk/dotnet"
chmod +x "$tmp/old-sdk/dotnet" "$tmp/no-sdk/dotnet"
sdk_error() {
    if PATH="$tmp/$1:$PATH" "$nkc" --target dotnet "$root/compiler/tests/dotnet/scalar.kt" -o "$tmp/$1.dll" >"$tmp/$1.out" 2>"$tmp/$1.err"; then
        echo "$1 accepted" >&2; exit 1
    fi
    grep -Fq "$2" "$tmp/$1.err"
    test ! -e "$tmp/$1.dll" && test ! -e "$tmp/$1.pdb" && test ! -e "$tmp/$1.deps.json" && test ! -e "$tmp/$1.runtimeconfig.json"
}
sdk_error old-sdk 'is 8.0.400'
sdk_error no-sdk 'found no SDK'
# Pointer-valued source global is initialized before main and shares its
# logical storage with accesses from another function.
"$nkc" --target dotnet "$root/compiler/tests/dotnet/globalptr.kt" -o "$tmp/globalptr.dll"
runtimes=("$tmp"/ZKotlin.Runtime.*.dll)
test "${#runtimes[@]}" -eq 1
dotnet "$tmp/globalptr.dll" > "$tmp/globalptr.out"
diff -u "$root/compiler/tests/dotnet/globalptr.out" "$tmp/globalptr.out"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/primitive.kt" -o "$tmp/primitive.dll"
dotnet "$tmp/primitive.dll" > "$tmp/primitive.out"
diff -u "$root/compiler/tests/dotnet/primitive.out" "$tmp/primitive.out"
for fixture in strings surrogate format refarrays; do
    "$nkc" --target dotnet "$root/compiler/tests/dotnet/$fixture.kt" -o "$tmp/$fixture.dll"
    dotnet "$tmp/$fixture.dll" > "$tmp/$fixture.out"
    diff -u "$root/compiler/tests/dotnet/$fixture.out" "$tmp/$fixture.out"
done
# Source try/catch/finally. Stdout must match the native compiler on the same file.
"$nkc" --no-opt --gc perceus --gc-runtime c --alloc malloc "$root/compiler/tests/dotnet/exc.kt" -o "$tmp/exc-native"
"$tmp/exc-native" > "$tmp/exc-native.out"
diff -u "$root/compiler/tests/dotnet/exc.out" "$tmp/exc-native.out"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/exc.kt" -o "$tmp/exc.dll"
dotnet "$tmp/exc.dll" > "$tmp/exc.out"
diff -u "$root/compiler/tests/dotnet/exc.out" "$tmp/exc.out"
# Classes, interfaces, objects, data classes, enums and boxing. Stdout must match native.
"$nkc" --no-opt --gc perceus --gc-runtime c --alloc malloc "$root/compiler/tests/dotnet/cls.kt" -o "$tmp/cls-native"
"$tmp/cls-native" > "$tmp/cls-native.out"
diff -u "$root/compiler/tests/dotnet/cls.out" "$tmp/cls-native.out"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/cls.kt" -o "$tmp/cls.dll"
dotnet "$tmp/cls.dll" > "$tmp/cls.out"
diff -u "$root/compiler/tests/dotnet/cls.out" "$tmp/cls.out"
pecheck "$tmp/cls.dll"
dotnet build "$root/compiler/tests/dotnet/meta/MetaTypes.csproj" --configuration Release --disable-build-servers --nologo --artifacts-path "$tmp/artifacts" -o "$tmp/meta"
dotnet "$tmp/meta/MetaTypes.dll" "$tmp/cls.dll" > "$tmp/cls.types"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/cls.kt" -o "$tmp/repeat.dll"
dotnet "$tmp/meta/MetaTypes.dll" "$tmp/repeat.dll" > "$tmp/repeat.types"
diff -u "$tmp/cls.types" "$tmp/repeat.types"
for name in Animal Dog Maker Program Quiet Box Counter Host 'Host$Companion' Pt Color Boot Id; do
    grep -qx "$name" "$tmp/cls.types" || { echo "missing metadata type $name" >&2; exit 1; }
done
# Generics, closures, SAM and callable references. The shared frontend monomorphizes them;
# stdout must match the native compiler on the same file.
"$nkc" --no-opt --gc perceus --gc-runtime c --alloc malloc "$root/compiler/tests/dotnet/gen.kt" -o "$tmp/gen-native"
"$tmp/gen-native" > "$tmp/gen-native.out"
diff -u "$root/compiler/tests/dotnet/gen.out" "$tmp/gen-native.out"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/gen.kt" -o "$tmp/gen.dll"
dotnet "$tmp/gen.dll" > "$tmp/gen.out"
diff -u "$root/compiler/tests/dotnet/gen.out" "$tmp/gen.out"
pecheck "$tmp/gen.dll"
dotnet "$tmp/meta/MetaTypes.dll" "$tmp/gen.dll" > "$tmp/gen.types"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/gen.kt" -o "$tmp/gen-repeat.dll"
dotnet "$tmp/meta/MetaTypes.dll" "$tmp/gen-repeat.dll" > "$tmp/gen-repeat.types"
diff -u "$tmp/gen.types" "$tmp/gen-repeat.types"
for name in 'Box$Int' 'Box$String' 'Adder$Sam' Holder Host '$Ref$Int' '$Ref$String' '$PRef$$Fn$String$Int'; do
    grep -qx "$name" "$tmp/gen.types" || { echo "missing metadata type $name" >&2; exit 1; }
done
grep -q '^\$Lam' "$tmp/gen.types" || { echo "missing closure metadata type" >&2; exit 1; }
# Lists, sets, maps, ranges and enum values/entries. Stdout must match native.
"$nkc" --no-opt --gc perceus --gc-runtime c --alloc malloc "$root/compiler/tests/dotnet/coll.kt" -o "$tmp/coll-native"
"$tmp/coll-native" > "$tmp/coll-native.out"
diff -u "$root/compiler/tests/dotnet/coll.out" "$tmp/coll-native.out"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/coll.kt" -o "$tmp/coll.dll"
dotnet "$tmp/coll.dll" > "$tmp/coll.out"
diff -u "$root/compiler/tests/dotnet/coll.out" "$tmp/coll.out"
dotnet "$tmp/meta/MetaTypes.dll" "$tmp/coll.dll" > "$tmp/coll.types"
for name in Dog Kennel Pt Color; do
    grep -qx "$name" "$tmp/coll.types" || { echo "missing metadata type $name" >&2; exit 1; }
done
# Coroutines stay the native single-threaded scheduler. Stdout must match, and the image
# must not mention a CLR task or a CLR thread.
"$nkc" --no-opt --gc perceus --gc-runtime c --alloc malloc "$root/compiler/tests/dotnet/coro.kt" -o "$tmp/coro-native"
"$tmp/coro-native" > "$tmp/coro-native.out"
diff -u "$root/compiler/tests/dotnet/coro.out" "$tmp/coro-native.out"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/coro.kt" -o "$tmp/coro.dll"
dotnet "$tmp/coro.dll" > "$tmp/coro.out"
diff -u "$root/compiler/tests/dotnet/coro.out" "$tmp/coro.out"
if grep -a -q -e 'System.Threading.Tasks' -e 'System.Threading.Thread' "$tmp/coro.dll"; then
    echo "coroutine image references a CLR task or thread" >&2
    exit 1
fi
pecheck "$tmp/coro.dll"
pecheck "$tmp/exc.dll"
test -s "$tmp/exc.runtimeconfig.json"
# Public exports, approved BCL member refs, and a byte-identical second compile.
"$nkc" --target dotnet "$root/compiler/tests/dotnet/interop.kt" -o "$tmp/interop.dll"
dotnet "$tmp/interop.dll" > "$tmp/interop.out"
diff -u "$root/compiler/tests/dotnet/interop.out" "$tmp/interop.out"
before="$(find "$tmp" -name 'ZKotlin.Runtime.*.dll' | wc -l)"
mkdir "$tmp/again"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/interop.kt" -o "$tmp/again/interop.dll"
after="$(find "$tmp" -name 'ZKotlin.Runtime.*.dll' | wc -l)"
test "$before" = "$after"
cmp "$tmp/interop.dll" "$tmp/again/interop.dll"
cmp "$tmp/interop.runtimeconfig.json" "$tmp/again/interop.runtimeconfig.json"
cmp "$tmp/interop.deps.json" "$tmp/again/interop.deps.json"
cmp "$tmp/interop.pdb" "$tmp/again/interop.pdb"
grep -q '"tfm":"net10.0"' "$tmp/interop.runtimeconfig.json"
grep -q '"name":"Microsoft.NETCore.App","version":"10.0.0"' "$tmp/interop.runtimeconfig.json"
grep -q '.NETCoreApp,Version=v10.0' "$tmp/interop.deps.json"
grep -q '"interop.dll"' "$tmp/interop.deps.json"
grep -q 'ZKotlinProgram/1.0.0' "$tmp/interop.deps.json"
if grep -q 'ZKotlin.Runtime' "$tmp/interop.deps.json"; then echo "scalar manifest names a private runtime" >&2; exit 1; fi
dotnet "$tmp/meta/MetaTypes.dll" "$tmp/interop.dll" > "$tmp/interop.types"
answers="$(grep -c 'method public answer ' "$tmp/interop.types" || true)"
test "$answers" -eq 2 || { echo "expected 2 public answer methods, got $answers" >&2; exit 1; }
grep -q 'method public unused ' "$tmp/interop.types"
grep -q 'method assembly zk.' "$tmp/interop.types"
if grep -q 'method public zk.' "$tmp/interop.types"; then echo "compiler method is public" >&2; exit 1; fi
grep -q 'assemblyref System.Runtime 10.0.0.0 b03f5f7f11d50a3a' "$tmp/interop.types"
grep -q 'assemblyref System.Console 10.0.0.0 b03f5f7f11d50a3a' "$tmp/interop.types"
absrefs="$(grep -c 'memberref System.Math.Abs' "$tmp/interop.types" || true)"
test "$absrefs" -eq 2 || { echo "expected 2 System.Math.Abs refs, got $absrefs" >&2; exit 1; }
dotnet build "$root/compiler/tests/dotnet/call/CallExport.csproj" --configuration Release \
    --disable-build-servers --nologo --artifacts-path "$tmp/call-artifacts" -o "$tmp/call" \
    -p:KotlinDll="$tmp/interop.dll" >"$tmp/call-build.out"
dotnet "$tmp/call/CallExport.dll" "$tmp/interop.dll" >"$tmp/call.out"
test ! -s "$tmp/call.out"
# A dependency key is a JSON string, including for output names with spaces and quotes.
named='my "test".dll'
"$nkc" --target dotnet "$root/compiler/tests/dotnet/interop.kt" -o "$tmp/$named"
dotnet "$tmp/$named" > "$tmp/named.out"
diff -u "$root/compiler/tests/dotnet/interop.out" "$tmp/named.out"
# Boolean and Int both become CLI Int32. C# cannot overload on return type alone.
cat > "$tmp/ambiguous.kt" <<'EOF'
fun pick(x: Int): Int = x
fun pick(x: Boolean): Long = if (x) 5L else 6L
fun main() { println(pick(1)); println(pick(true)) }
EOF
if "$nkc" --target dotnet "$tmp/ambiguous.kt" -o "$tmp/ambiguous.dll" >"$tmp/ambiguous.out" 2>"$tmp/ambiguous.err"; then
    echo "ambiguous export accepted" >&2; exit 1
fi
grep -q 'CLR export pick' "$tmp/ambiguous.err"
test ! -e "$tmp/ambiguous.dll"
test ! -e "$tmp/ambiguous.runtimeconfig.json"
test ! -e "$tmp/ambiguous.deps.json"
test ! -e "$tmp/ambiguous.pdb"
# A mismatched allowlist signature is not an import, and it publishes nothing.
cat > "$tmp/bad-abs.kt" <<'EOF'
external fun System_Math_Abs(n: Long): Long
fun main() { println(System_Math_Abs(-1)) }
EOF
if "$nkc" --target dotnet "$tmp/bad-abs.kt" -o "$tmp/bad-abs.dll" >"$tmp/bad-abs.out" 2>"$tmp/bad-abs.err"; then
    echo "mismatched BCL signature accepted" >&2; exit 1
fi
test ! -e "$tmp/bad-abs.dll" && test ! -e "$tmp/bad-abs.runtimeconfig.json" && test ! -e "$tmp/bad-abs.deps.json" && test ! -e "$tmp/bad-abs.pdb"
grep -q 'not an approved .NET API' "$tmp/bad-abs.err"
printf 'existing\n' > "$tmp/held.deps.json"
if "$nkc" --target dotnet "$root/compiler/tests/dotnet/interop.kt" -o "$tmp/held.dll" >"$tmp/held.out" 2>"$tmp/held.err"; then
    echo "existing dependency manifest overwritten" >&2; exit 1
fi
test "$(cat "$tmp/held.deps.json")" = existing
test ! -e "$tmp/held.dll" && test ! -e "$tmp/held.runtimeconfig.json" && test ! -e "$tmp/held.pdb"
# Native Char output preserves the raw three UTF-8 bytes of a surrogate
# code unit; source String literal encoding separately replaces invalid units.
cat > "$tmp/rawchar.kt" <<'EOF'
fun main() { println('\uD800') }
EOF
"$nkc" --target dotnet "$tmp/rawchar.kt" -o "$tmp/rawchar.dll"
dotnet "$tmp/rawchar.dll" > "$tmp/rawchar.out"
printf '\355\240\200\n' > "$tmp/rawchar.expected"
cmp "$tmp/rawchar.expected" "$tmp/rawchar.out"
cat > "$tmp/substring-bounds.kt" <<'EOF'
fun start(): Int = -1
fun main() { println("abc".substring(start(), 1)) }
EOF
"$nkc" --target dotnet "$tmp/substring-bounds.kt" -o "$tmp/substring-bounds.dll"
if (ulimit -c 0; dotnet "$tmp/substring-bounds.dll") > "$tmp/substring.out" 2> "$tmp/substring.err"; then
    echo "substring bounds unexpectedly returned" >&2; exit 1
fi
test ! -s "$tmp/substring.out"
grep -q 'System.IndexOutOfRangeException: begin -1, end 1, length 3' "$tmp/substring.err"

# Source-level array guards must terminate with the expected managed failure.
for index in -1 1; do
    cat > "$tmp/bounds.kt" <<EOF
fun at(a: IntArray, i: Int): Int = a[i]
fun main() { println(at(intArrayOf(7), $index)) }
EOF
    "$nkc" --target dotnet "$tmp/bounds.kt" -o "$tmp/bounds-$index.dll"
    if (ulimit -c 0; dotnet "$tmp/bounds-$index.dll") > "$tmp/bounds.out" 2> "$tmp/bounds.err"; then
        echo "array bounds unexpectedly returned" >&2; exit 1
    fi
    test ! -s "$tmp/bounds.out"
    grep -q "System.IndexOutOfRangeException: Index $index out of bounds for length 1" "$tmp/bounds.err"
done
cat > "$tmp/negative-array.kt" <<'EOF'
fun size(): Int = -1
fun main() { println(IntArray(size()).size) }
EOF
"$nkc" --target dotnet "$tmp/negative-array.kt" -o "$tmp/negative-array.dll"
if (ulimit -c 0; dotnet "$tmp/negative-array.dll") > "$tmp/negative.out" 2> "$tmp/negative.err"; then
    echo "negative array size unexpectedly returned" >&2; exit 1
fi
test ! -s "$tmp/negative.out"
grep -q 'System.ArgumentException: Negative array size' "$tmp/negative.err"

# Array<T> uses a checked List ABI rather than primitive array storage.
for index in -1 1; do
    cat > "$tmp/refbounds.kt" <<EOF
fun at(a: Array<String>, i: Int): String = a[i]
fun main() { println(at(arrayOf("value"), $index)) }
EOF
    "$nkc" --target dotnet "$tmp/refbounds.kt" -o "$tmp/refbounds-$index.dll"
    if (ulimit -c 0; dotnet "$tmp/refbounds-$index.dll") > "$tmp/refbounds.out" 2> "$tmp/refbounds.err"; then
        echo "reference array bounds unexpectedly returned" >&2; exit 1
    fi
    test ! -s "$tmp/refbounds.out"
    grep -q "System.IndexOutOfRangeException: Index $index out of bounds for length 1" "$tmp/refbounds.err"
done

# Independent BCL-only memory contract test in disposable scratch.
contract="$tmp/contract/compiler"
mkdir -p "$contract/tests/dotnet/memory" "$contract/runtime/dotnet/memory"
cp "$root/compiler/tests/dotnet/memory/"{Program.cs,Benchmark.cs,FormatOracle.cs,MemoryTests.csproj,NuGet.Config} "$contract/tests/dotnet/memory/"
cp "$root/compiler/runtime/dotnet/memory/"{LogicalMemory.cs,LogicalStrings.cs,LogicalFormatting.cs,LogicalLists.cs,LogicalMaps.cs,LogicalExceptions.cs} "$contract/runtime/dotnet/memory/"
dotnet build "$contract/tests/dotnet/memory/MemoryTests.csproj" --configuration Release --disable-build-servers --nologo -o "$tmp/memory-test"
dotnet "$tmp/memory-test/MemoryTests.dll"
# Differential byte-for-byte check of native vs managed float formatting.
"${NK_CC:-clang}" -O2 "$root/compiler/tests/dotnet/memory/format_oracle.c" -o "$tmp/format-oracle"
"$tmp/format-oracle" > "$tmp/format-native.out"
dotnet "$tmp/memory-test/MemoryTests.dll" --format > "$tmp/format-clr.out"
cmp "$tmp/format-native.out" "$tmp/format-clr.out"
test "$(wc -l < "$tmp/format-clr.out" | tr -d ' ')" -eq 20026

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
# Terminal frontend errors (no source try) still map to genuine CLR exception types.
# A try elsewhere switches the program to the record ABI; an exception that
# escapes main is thrown at the entry boundary, not left pending.
terminal_error() {
    local fixture="$1" expected="$2"
    "$nkc" --target dotnet "$tmp/$fixture.kt" -o "$tmp/$fixture.dll"
    if (ulimit -c 0; dotnet "$tmp/$fixture.dll") > "$tmp/$fixture.out" 2> "$tmp/$fixture.err"; then
        echo "$fixture unexpectedly returned" >&2; exit 1
    fi
    test ! -s "$tmp/$fixture.out"
    grep -Fq "$expected" "$tmp/$fixture.err"
}
cat > "$tmp/known-throw.kt" <<'EOF'
fun detail(n: Int): String = "bad=" + n
fun main() { throw IllegalArgumentException(detail(7)) }
EOF
terminal_error known-throw 'System.ArgumentException: bad=7'
cat > "$tmp/panic.kt" <<'EOF'
fun detail(n: Int): String = "failed=" + n
fun main() { error(detail(8)) }
EOF
terminal_error panic 'System.InvalidOperationException: failed=8'
cat > "$tmp/null-ref.kt" <<'EOF'
fun value(): String? = null
fun main() { println(value()!!.length) }
EOF
terminal_error null-ref 'System.NullReferenceException:'
cat > "$tmp/escaped.kt" <<'EOF'
fun boom() { throw IllegalStateException("escaped") }
fun main() {
    println("before")
    try { println("in") } catch (e: Exception) { println("caught") }
    boom()
    println("after")
}
EOF
"$nkc" --target dotnet "$tmp/escaped.kt" -o "$tmp/escaped.dll"
if (ulimit -c 0; dotnet "$tmp/escaped.dll") > "$tmp/escaped.out" 2> "$tmp/escaped.err"; then
    echo "uncaught exception unexpectedly returned" >&2; exit 1
fi
printf 'before\nin\n' > "$tmp/escaped.expected"
cmp "$tmp/escaped.expected" "$tmp/escaped.out"
grep -q 'System.InvalidOperationException: escaped' "$tmp/escaped.err"
cat > "$tmp/custom.kt" <<'EOF'
class Mine(message: String?) : Exception(message)
fun main() { throw Mine("x") }
EOF
if "$nkc" --target dotnet "$tmp/custom.kt" -o "$tmp/custom.dll" >"$tmp/custom.out" 2>"$tmp/custom.err"; then
    echo "custom exception class accepted" >&2; exit 1
fi
test ! -e "$tmp/custom.dll" && test ! -e "$tmp/custom.pdb"
grep -q 'not supported on the dotnet target' "$tmp/custom.err"
# Member overloads share a slot by name. Never dispatch to a different
# Kotlin signature just because both parameters lower to a pointer.
cat > "$tmp/class-overload.kt" <<'EOF'
open class Base { open fun f(s: String) = 1 }
class Sub : Base() { fun f(s: Sub): Int = 2 }
fun call(b: Base): Int = b.f("a")
fun main() { println(call(Sub())) }
EOF
cat > "$tmp/interface-overload.kt" <<'EOF'
interface I { fun f(s: String): Int = 1 }
class Sub : I { fun f(s: Sub): Int = 2 }
fun call(b: I): Int = b.f("a")
fun main() { println(call(Sub())) }
EOF
for fixture in class-overload interface-overload; do
    if "$nkc" --target dotnet "$tmp/$fixture.kt" -o "$tmp/$fixture.dll" >"$tmp/$fixture.out" 2>"$tmp/$fixture.err"; then
        echo "$fixture accepted" >&2; exit 1
    fi
    test ! -e "$tmp/$fixture.dll" && test ! -e "$tmp/$fixture.runtimeconfig.json" && test ! -e "$tmp/$fixture.pdb"
    grep -q 'overloads are not supported: Sub.f' "$tmp/$fixture.err"
done
# Empty tables during closure discovery must not let incomplete objects reach the CLR.
cat > "$tmp/missing-interface.kt" <<'EOF'
interface Required { fun f(): Int }
class Broken : Required
fun use(r: Required): Int = r.f()
fun main() { println(use(Broken())) }
EOF
cat > "$tmp/missing-abstract.kt" <<'EOF'
abstract class Base { abstract fun f(): Int }
fun main() { println(Base().f()) }
EOF
for fixture in missing-interface missing-abstract; do
    if "$nkc" --target dotnet "$tmp/$fixture.kt" -o "$tmp/$fixture.dll" >"$tmp/$fixture.out" 2>"$tmp/$fixture.err"; then
        echo "$fixture accepted" >&2; exit 1
    fi
    test ! -e "$tmp/$fixture.dll"
    test ! -e "$tmp/$fixture.runtimeconfig.json"
    test ! -e "$tmp/$fixture.pdb"
    grep -q 'no dotnet implementation of f' "$tmp/$fixture.err"
done
cat > "$tmp/missing-key.kt" <<'EOF'
fun main() { println(mapOf(1 to 2)[9]) }
EOF
"$nkc" --target dotnet "$tmp/missing-key.kt" -o "$tmp/missing-key.dll"
if (ulimit -c 0; dotnet "$tmp/missing-key.dll") >"$tmp/missing-key.out" 2>"$tmp/missing-key.err"; then
    echo "missing map key returned" >&2; exit 1
fi
test ! -s "$tmp/missing-key.out"
grep -q 'key 9 not in map' "$tmp/missing-key.err"
printf 'external fun unsupportedNative(): Int\nfun main() { println(unsupportedNative()) }\n' > "$tmp/unsupported.kt"
if "$nkc" --target dotnet "$tmp/unsupported.kt" -o "$tmp/bad.dll" >"$tmp/bad.out" 2>"$tmp/bad.err"; then
    echo "unsupported native call accepted" >&2; exit 1
fi
test ! -e "$tmp/bad.dll" && test ! -e "$tmp/bad.runtimeconfig.json" && test ! -e "$tmp/bad.deps.json" && test ! -e "$tmp/bad.pdb"
grep -q 'dotnet:' "$tmp/bad.err"
printf 'existing\n' > "$tmp/existing.dll"
if "$nkc" --target dotnet "$root/compiler/tests/dotnet/scalar.kt" -o "$tmp/existing.dll" >"$tmp/existing.out" 2>"$tmp/existing.err"; then
    echo "existing output overwritten" >&2; exit 1
fi
test "$(cat "$tmp/existing.dll")" = existing
test ! -e "$tmp/existing.runtimeconfig.json"
test ! -e "$tmp/existing.deps.json"
test ! -e "$tmp/existing.pdb"
# Reduced upstream tests. The files under compiler/tests/upstream stay byte-for-byte unmodified;
# box() tests get a main only on the temporary copy.
up="$root/compiler/tests/upstream/box/box"
reduced=(
    closures/simplestClosure.kt
    closures/simplestClosureAndBoxing.kt
    closures/closureWithParameter.kt
    closures/enclosingLocalVariable.kt
    closures/enclosingThis.kt
    closures/extensionClosure.kt
    closures/recursiveClosure.kt
    closures/localGenericFun.kt
    closures/capturedLocalGenericFun.kt
    directInvokeOptimization/simpleLambda.kt
    directInvokeOptimization/samConversion.kt
    lambda/lambda1.kt
    lambda/lambda2.kt
    fullValueClasses/inline.kt
    callableReference/function/topLevelFromTopLevelUnitNoArgs.kt
    callableReference/function/classMemberFromTopLevelStringNoArgs.kt
    callableReference/function/extensionFromTopLevelStringNoArgs.kt
)
for rel in "${reduced[@]}"; do
    base="$(basename "$rel" .kt)"
    dir="$tmp/up-$base"
    mkdir -p "$dir"
    cp "$up/$rel" "$dir/src.kt"
    if grep -q 'fun main(' "$dir/src.kt"; then
        cp "$dir/src.kt" "$dir/t.kt"
    else
        { cat "$dir/src.kt"; printf '\nfun main() { println(box()) }\n'; } > "$dir/t.kt"
    fi
    "$nkc" --target dotnet "$dir/t.kt" -o "$dir/t.dll"
    dotnet "$dir/t.dll" > "$dir/out"
    got="$(tr -d '\r' < "$dir/out")"
    test "$got" = "OK" || { echo "upstream $rel printed [$got]" >&2; exit 1; }
done
# Portable PDB: sequence points, a named parameter and local, a source checksum, and a
# stack trace that names the Kotlin line. SourceLink is not embedded.
"$nkc" --target dotnet "$root/compiler/tests/dotnet/debug.kt" -o "$tmp/debug.dll"
dotnet "$tmp/debug.dll" > "$tmp/debug.out"
diff -u "$root/compiler/tests/dotnet/debug.out" "$tmp/debug.out"
mkdir -p "$tmp/debug-again"
"$nkc" --target dotnet "$root/compiler/tests/dotnet/debug.kt" -o "$tmp/debug-again/debug.dll"
cmp "$tmp/debug.dll" "$tmp/debug-again/debug.dll"
cmp "$tmp/debug.pdb" "$tmp/debug-again/debug.pdb"
dotnet build "$root/compiler/tests/dotnet/pdb/PdbCheck.csproj" --configuration Release \
    --disable-build-servers --nologo --artifacts-path "$tmp/pdb-artifacts" -o "$tmp/pdbcheck" >"$tmp/pdbcheck-build.out"
dotnet "$tmp/pdbcheck/PdbCheck.dll" "$tmp/debug.dll" "$root/compiler/tests/dotnet/debug.kt" 2 sum
cat > "$tmp/trace.kt" <<'EOF'
fun divide(n: Int, d: Int): Int = n / d
fun main() {
    println(divide(1, 0))
}
EOF
"$nkc" --target dotnet "$tmp/trace.kt" -o "$tmp/trace.dll"
if (ulimit -c 0; dotnet "$tmp/trace.dll") >"$tmp/trace.out" 2>"$tmp/trace.err"; then
    echo "traced division returned" >&2; exit 1
fi
test ! -s "$tmp/trace.out"
grep -q 'System.ArithmeticException: / by zero' "$tmp/trace.err"
grep -q 'trace.kt:line 1' "$tmp/trace.err"
# A bad document checksum or a sequence point with no instruction publishes nothing.
# `dotnet run` does not accept the build-only flags; they would become the program's arguments.
cat > "$tmp/bad-debug.cil" <<'EOF'
zkotlin-cil-v1
document 612e6b74 aa
method 0 public Main void - -
ret
end
EOF
if dotnet run --project "$root/compiler/runtime/dotnet/CilAssembler.csproj" --configuration Release \
    -- "$tmp/bad-debug.cil" "$tmp/bad-debug.dll" "bad-debug.pdb" >"$tmp/bad-debug.out" 2>"$tmp/bad-debug.err"; then
    echo "invalid document accepted" >&2; exit 1
fi
grep -q 'invalid source document' "$tmp/bad-debug.err"
test ! -e "$tmp/bad-debug.dll" && test ! -e "$tmp/bad-debug.pdb"
cat > "$tmp/bad-point.cil" <<'EOF'
zkotlin-cil-v1
document 612e6b74 0000000000000000000000000000000000000000000000000000000000000000
method 0 public Main void - -
loc 1
end
EOF
if dotnet run --project "$root/compiler/runtime/dotnet/CilAssembler.csproj" --configuration Release \
    -- "$tmp/bad-point.cil" "$tmp/bad-point.dll" "bad-point.pdb" >"$tmp/bad-point.out" 2>"$tmp/bad-point.err"; then
    echo "dangling sequence point accepted" >&2; exit 1
fi
grep -q 'sequence point past the last instruction' "$tmp/bad-point.err"
test ! -e "$tmp/bad-point.dll" && test ! -e "$tmp/bad-point.pdb"
echo "PASS .NET CLR PE, primitive arrays, exceptions, classes, generics, closures, collections, coroutines, exports, approved BCL calls and portable PDB"
