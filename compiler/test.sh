#!/bin/bash
# Compiler tests: feature golden outputs (tests/*.kt -> tests/*.out, incl. bug_* regressions),
# --target handling, and the benchmark sources, whose checksums must match Rust/Zig/Kotlin Native.
set -u
cd "$(dirname "$0")/.."
NKC=${NKC:-compiler/build/zkotlinc.kexe}
[ -x "$NKC" ] || compiler/build.sh >/dev/null
. compiler/tests/toolchain.sh
kx_require_free_space || exit 1
kx_wrap_toolchain || exit 1
kx_probe_asan || exit 1
[ -f bench/data/words.txt ] || python3 bench/gen_data.py >/dev/null
# Materialize the zgc pin and prebuild native archives + wasm32 bitcode so
# zkotlinc.kexe --target=js (which does not invoke bin/zkotlinc) finds them.
zig_ver="$(command -v zig >/dev/null && zig version || true)"
if [ "$zig_ver" = "0.17.1" ]; then
  bash native/gc/ensure_pkg.sh || { echo "FAIL ensure_pkg"; exit 1; }
  ( cd native/gc/zig && zig build gc-libs && zig build gc-bc -Dtarget=wasm32-wasi -p zig-out/wasm32-wasi ) || { echo "FAIL zig gc-libs/gc-bc"; exit 1; }
fi
out=compiler/build/test-tmp; rm -rf "$out"; mkdir -p "$out"; fail=0
check() { if [ "$2" = "$3" ]; then echo "PASS $1"; else echo "FAIL $1: expected '$3', got '$2'"; fail=1; fi; }
compiler/tests/toolchain-retry-test.sh || fail=1
# Golden tests run with --leak-check: the report lines are filtered from the output, and a program that ends normally
# must exit 0 (exit 3 = live objects at exit). Programs that end with an uncaught exception are exempt from the leak
# gate (unwinding to the top leaves the exception and its frames' objects live by design).
golden() { # golden <label prefix> [compiler flags...]
  local pre=$1; shift
  for t in compiler/tests/*.kt; do
    local n; n=$(basename "$t" .kt)
    if ! "$NKC" "$@" --leak-check "$t" -o "$out/$pre$n" 2>"$out/$pre$n.err"; then echo "FAIL $pre$n: compile: $(cat "$out/$pre$n.err")"; fail=1; continue; fi
    local raw rc; raw=$("$out/$pre$n" 2>&1); rc=$?
    check "$pre$n" "$(printf '%s\n' "$raw" | grep -v -e '^leak-check: ' -e '^region: ')" "$(cat compiler/tests/$n.out)"
    if [ $rc -ne 0 ] && ! grep -q '^Exception in thread' compiler/tests/$n.out; then
      echo "FAIL $pre$n: leak-check exit $rc: $(printf '%s\n' "$raw" | grep -E '^leak-check: .* live=[1-9]' | tr '\n' ' ')"; fail=1
    fi
  done
}
golden ""
# Source line mapping in the IR (zpit records loc from !DILocation). The addition in
# compiler/tests/debug_info.kt is on line 2; --emit-llvm --no-opt must keep that location.
dbg_ll="$out/debug_info_ll.ll"
if ! "$NKC" --emit-llvm --no-opt --alloc malloc compiler/tests/debug_info.kt -o "$out/debug_info_ll" 2>"$out/debug_info_ll.err"; then
  echo "FAIL debug_info IR: compile: $(cat "$out/debug_info_ll.err")"; fail=1
elif ! grep -q "DILocation(line: 2" "$dbg_ll" || ! grep -q ", !dbg !" "$dbg_ll"; then
  echo "FAIL debug_info: missing !DILocation for line 2 in $dbg_ll"; fail=1
else
  as_bin=""
  if [ -n "${NK_OPT:-}" ]; then as_bin="$(dirname "$NK_OPT")/llvm-as"; fi
  if [ ! -x "$as_bin" ]; then as_bin="$(command -v llvm-as || true)"; fi
  if [ -n "$as_bin" ] && [ -x "$as_bin" ]; then
    if "$as_bin" "$dbg_ll" -o /dev/null 2>"$out/debug_info_ll.as.err"; then
      echo "PASS debug_info locations"
    else
      echo "FAIL debug_info: llvm-as: $(cat "$out/debug_info_ll.as.err")"; fail=1
    fi
  else
    echo "PASS debug_info locations"
  fi
fi
# FFI: `external fun` + --link (tests/ffi/: C sources are linked, so they are not in the tests/*.kt loop).
for t in compiler/tests/ffi/ffi*.kt; do
  n=ffi_$(basename "$t" .kt)
  # Extra linker inputs (e.g. -lsqlite3) in <test>.link; programs run under --leak-check.
  extra=(); if [ -f "${t%.kt}.link" ]; then for l in $(cat "${t%.kt}.link"); do extra+=(--link "$l"); done; fi
  if ! "$NKC" "$t" --leak-check --link "${t%.kt}.c" ${extra[@]+"${extra[@]}"} -o "$out/$n" 2>"$out/$n.err"; then echo "FAIL $n: compile: $(cat "$out/$n.err")"; fail=1; continue; fi
  check "$n" "$("$out/$n" 2>"$out/$n.leak")" "$(cat "${t%.kt}.out")"
  grep -q "leak-check: OK" "$out/$n.leak" || { echo "FAIL $n: leak: $(grep -v 'live=0' "$out/$n.leak" | head -3)"; fail=1; }
done
# kxbindgen: bindings generated from a C header, prepended to the program (one input file per compile).
# Python is the reference; the Kotlin port must compile and run to the same output. compare.sh diffs the text.
bind_run() { # bind_run <label> <header> <main> <expected> <c-source> <generator...>
  local label=$1 header=$2 main=$3 expect=$4 csrc=$5; shift 5
  local stem flags=() links=() raw rc
  stem=$(basename "$header" .h)
  if [ -f "${header%.h}.flags" ]; then read -r -a flags < "${header%.h}.flags"; fi
  if "$@" "$header" ${flags[@]+"${flags[@]}"} -o "$out/$stem.$label.kt" >/dev/null; then
    cat "$out/$stem.$label.kt" "$main" > "$out/$stem.$label.all.kt"
    links+=(--link "$csrc")
    if [ -f "$out/$stem.$label.shim.c" ]; then links+=(--link "$out/$stem.$label.shim.c"); fi
    if "$NKC" "$out/$stem.$label.all.kt" --leak-check "${links[@]}" -o "$out/$stem.$label" 2>"$out/$stem.$label.err"; then
      raw=$("$out/$stem.$label" 2>&1); rc=$?
      check "kxbindgen-$label" "$(printf '%s\n' "$raw" | grep -v -e '^leak-check: ' -e '^region: ')" "$(cat "$expect")"
      if [ $rc -ne 0 ] && ! printf '%s\n' "$raw" | grep -q '^Exception in thread'; then
        echo "FAIL kxbindgen-$label: leak-check exit $rc: $(printf '%s\n' "$raw" | grep -E '^leak-check: .* live=[1-9]' | tr '\n' ' ')"; fail=1
      fi
    else echo "FAIL kxbindgen-$label: compile: $(cat "$out/$stem.$label.err")"; fail=1; fi
  else echo "FAIL kxbindgen-$label: generator failed"; fail=1; fi
}
bind_run py compiler/tests/ffi/gen_demo.h compiler/tests/ffi/gen_demo.main.kt compiler/tests/ffi/gen_demo.out compiler/tests/ffi/gen_demo.c python3 compiler/tools/kxbindgen.py
bind_run kt compiler/tests/ffi/gen_demo.h compiler/tests/ffi/gen_demo.main.kt compiler/tests/ffi/gen_demo.out compiler/tests/ffi/gen_demo.c compiler/tools/kxbindgen
for h in compiler/tests/ffi/fixtures/*.h; do
  stem=$(basename "$h" .h)
  bind_run "$stem-py" "$h" "${h%.h}.main.kt" "${h%.h}.out" "${h%.h}.c" python3 compiler/tools/kxbindgen.py
  bind_run "$stem-kt" "$h" "${h%.h}.main.kt" "${h%.h}.out" "${h%.h}.c" compiler/tools/kxbindgen
done
bind_run combined-mode-py compiler/tests/ffi/fixtures/combined.h compiler/tests/ffi/fixtures/combined.main.kt compiler/tests/ffi/fixtures/combined.out compiler/tests/ffi/fixtures/combined.c python3 compiler/tools/kxbindgen.py --combined
bind_run combined-mode-kt compiler/tests/ffi/fixtures/combined.h compiler/tests/ffi/fixtures/combined.main.kt compiler/tests/ffi/fixtures/combined.out compiler/tests/ffi/fixtures/combined.c compiler/tools/kxbindgen --combined
compiler/tests/ffi/compare.sh || fail=1
compiler/tests/ffi/kn.sh || fail=1
# args[i] (compiler/tests/cli is outside the golden glob: that loop does not pass argv).
if "$NKC" --leak-check compiler/tests/cli/args.kt -o "$out/args" 2>"$out/args.err"; then
  raw=$("$out/args" one 'two words' three 2>&1); rc=$?
  check args "$(printf '%s\n' "$raw" | grep -v -e '^leak-check: ' -e '^region: ')" "$(printf '3\none\ntwo words\nthree')"
  if [ $rc -ne 0 ]; then echo "FAIL args: exit $rc: $(printf '%s\n' "$raw" | grep leak-check | tr '\n' ' ')"; fail=1; fi
else echo "FAIL args: compile: $(cat "$out/args.err")"; fail=1; fi
bench() { # bench <label prefix> [compiler flags...]
  local pre=$1; shift
  while read -r case src key expected; do
    "$NKC" "$@" "$src" -o "$out/${pre}bench_$case" || { echo "FAIL ${pre}bench $case: compile"; fail=1; continue; }
    got=$(BENCH_DATA=bench/data/words.txt "$out/${pre}bench_$case" | grep -oE "$key=[-0-9]+" | cut -d= -f2)
    check "${pre}bench $case" "$got" "$expected"
  done <<< "$BENCH"
}
BENCH=$(cat <<'G'
sum bench/kotlin/Main.kt sum -430663335525468082
alloc bench/cases/alloc/kotlin/Main.kt checksum 31012435000000
recursion bench/cases/recursion/kotlin/Main.kt checksum 5002228309
file bench/cases/file/kotlin/Main.kt checksum 3412301833168394113
strings bench/cases/strings/kotlin/Main.kt checksum 2000030888890
hashmap bench/cases/hashmap/kotlin/Main.kt checksum 3000006000000
sort bench/cases/sort/kotlin/Main.kt checksum -5669152051897089489
nbody bench/cases/nbody/kotlin/Main.kt checksum 1419289376832
matmul bench/cases/matmul/kotlin/Main.kt checksum -9228
dispatch bench/cases/dispatch/kotlin/Main.kt checksum 5597155580000
closures bench/cases/closures/kotlin/Main.kt checksum 3258209507
trees bench/cases/trees/kotlin/Main.kt checksum 14723759
free bench/cases/free/kotlin/Main.kt checksum 1200035933190
refpass bench/cases/refpass/kotlin/Main.kt checksum -538200000
cycles bench/cases/cycles/kotlin/Main.kt checksum 120488000000
lru bench/cases/lru/kotlin/Main.kt checksum 322182091481
G
)
bench ""
# --target jvm (LLVM IR -> JVM bytecode): the golden tests and the benchmark checksums again, when java 21+ is on PATH.
# It needs LLVM opt <= clang's version (NK_OPT, as bin/zkotlinc picks it from mise).
if command -v java >/dev/null 2>&1; then
  if [ -z "${NK_OPT:-}" ] && command -v mise >/dev/null 2>&1; then NK_OPT=$(mise which opt 2>/dev/null) && export NK_OPT; fi
  golden jvm_ --target jvm
  bench jvm_ --target jvm
else echo "SKIP target-jvm: java not found"; fi
# IR checks (compiler/tests/ir/*.kt): `// IR <fn>: <ERE>` must match a line of function @k.<fn> in the unoptimized IR,
# `// IR-NOT <fn>: <ERE>` must match none (escape decisions, allocation kinds).
for t in compiler/tests/ir/*.kt; do
  n=ir_$(basename "$t" .kt)
  if ! "$NKC" -S "$t" -o "$out/$n.ll" 2>"$out/$n.err"; then echo "FAIL $n: compile: $(cat "$out/$n.err")"; fail=1; continue; fi
  bad=0
  while IFS= read -r line; do
    kind=${line%% *}; rest=${line#* }; fn=${rest%%:*}; re=${rest#*: }
    body=$(awk -v f="@k.$fn(" 'index($0, "define ") == 1 && index($0, f) { on = 1; next } on && /^}/ { exit } on' "$out/$n.ll")
    [ -n "$body" ] || { echo "FAIL $n: no function @k.$fn"; bad=1; continue; }
    if printf '%s\n' "$body" | grep -qE -- "$re"; then hit=1; else hit=0; fi
    if [ "$kind" = IR ] && [ $hit = 0 ]; then echo "FAIL $n: $fn: no match for /$re/"; bad=1; fi
    if [ "$kind" = IR-NOT ] && [ $hit = 1 ]; then echo "FAIL $n: $fn: unexpected /$re/"; bad=1; fi
  done < <(sed -n 's|^// \(IR\(-NOT\)\{0,1\} [A-Za-z0-9_]*: .*\)$|\1|p' "$t")
  [ $bad = 0 ] && echo "PASS $n" || fail=1
done
# Error reporting: an unknown name must fail with a line number.
printf 'fun main() {\n  println(nope)\n}\n' > "$out/bad.kt"
msg=$("$NKC" "$out/bad.kt" -o "$out/bad" 2>&1)
case "$msg" in *"line 2: unknown name 'nope'"*) echo "PASS error-message";; *) echo "FAIL error-message: $msg"; fail=1;; esac
# An unclosed block at the end of the file is a compile error, not a crash.
printf 'fun main() {\n  if (true) {\n' > "$out/eof.kt"
msg=$("$NKC" "$out/eof.kt" -o "$out/eof" 2>&1)
case "$msg" in *"error: line 3:"*) echo "PASS eof-error";; *) echo "FAIL eof-error: $msg"; fail=1;; esac
# Check the frontend exit status and diagnostic without invoking the linker.
lit_err() { # lit_err <name> <source> <fragment>
  local msg rc
  printf '%s' "$2" > "$out/$1.kt"
  msg=$("$NKC" -S "$out/$1.kt" -o "$out/$1.ll" 2>&1); rc=$?
  if [ "$rc" = 1 ] && [[ "$msg" == *"error: "*"$3"* ]]; then echo "PASS $1"
  else echo "FAIL $1: exit $rc: $msg"; fail=1; fi
}
lit_err star-local-number 'class G<A, B>(val a: A, val b: B)
fun main() { val g: G<*, Int> = G(1, 2); println(g.a == 1L) }' 'a variable of the type G<*> that holds a primitive is not supported'
lit_err star-type-put 'class Box<T>(var v: T) { fun put(x: T) { v = x } }
fun main() { val l: List<Box<*>> = listOf(Box(1), Box("b")); l[0].put(2) }' 'unknown method Box<*>.put()'
lit_err linked-no-bound 'class G<A>
fun <Y> src(): G<Y> = G()
fun <X> take(g: G<X>) {}
fun main() { take(src()) }' 'cannot infer type parameter Y of src'
lit_err linked-alone 'class G<A>
fun <Y : Any> src(): G<Y> = G()
fun main() { src() }' 'cannot infer type parameter Y of src'
lit_err builder-no-information 'class B<T> { var v: T? = null }
fun <T> build(f: B<T>.() -> Unit): B<T> = B<T>().apply(f)
fun main() { build { } }' 'lambda with receiver needs a known receiver type'
lit_err bad-hex 'fun main() { println(0xGG) }' 'invalid hex literal'
lit_err bad-bin 'fun main() { println(0b102) }' 'invalid binary literal'
lit_err empty-bin 'fun main() { println(0b) }' 'invalid binary literal'
lit_err empty-hex 'fun main() { println(0x) }' 'invalid hex literal'
lit_err recursive-methods 'class A { fun f() = g(); fun g() = f(); val x = f() }
fun main() { println(A().x) }' "recursive function 'f' needs an explicit return type"
lit_err recursive-functions 'fun even(n: Int) = if (n == 0) true else odd(n - 1)
fun odd(n: Int) = if (n == 0) false else even(n - 1)
fun main() { println(even(4)) }' "line 2: recursive function 'odd' needs an explicit return type"
lit_err recursive-property 'val x = f()
fun f() = x
fun main() { println(x) }' "line 1: recursive property 'x' needs an explicit type"
lit_err untyped-chain 'class A { val x = f(); fun f() = g()
fun g() = missing() }
fun main() { println(A().x) }' "line 2: unknown function 'missing'"
lit_err bad-exp 'fun main() { println(1.0e) }' 'bad floating-point exponent'
lit_err juxtapose 'fun main() { println(1 _0) }' "expected ',' or ')'"
lit_err param-comma 'fun f(a: Int b: Int) = a
fun main() { println(f(1)) }' "expected ',' or ')'"
lit_err print-arity 'fun main() { println(1, 2) }' 'expects at most one argument'
lit_err long-overflow 'fun main() { println(9223372036854775808L) }' 'integer literal out of range'
lit_err long-overflow-no-suffix 'fun main() { println(9223372036854775808) }' 'integer literal out of range'
lit_err long-min-parens 'fun main() { println(-(9223372036854775808L)) }' 'integer literal out of range'
lit_err long-min-underflow 'fun main() { println(-9223372036854775809L) }' 'integer literal out of range'
lit_err hex-long-overflow 'fun main() { println(0xFFFF_FFFF_FFFF_FFFFL) }' 'integer literal out of range'
lit_err binary-long-overflow 'fun main() { println(0b10000000_00000000_00000000_00000000_00000000_00000000_00000000_00000000L) }' 'integer literal out of range'
lit_err char-eof "fun main() { println('" 'line 1: bad char literal'
lit_err char-missing-quote "fun main() { println('a" 'line 1: bad char literal'
lit_err char-escape-eof "fun main() { println('\n" 'line 1: bad char literal'
lit_err char-newline "fun main() { println('
') }" 'line 1: bad char literal'
lit_err char-empty "fun main() { println('') }" 'line 1: bad char literal'
lit_err char-unescaped-quote "fun main() { println(''') }" 'line 1: bad char literal'
lit_err decimal-separator 'fun main() { println(1_L) }' 'invalid underscore'
lit_err hex-separator 'fun main() { println(0x_FF) }' 'invalid underscore'
lit_err binary-separator 'fun main() { println(0b_10) }' 'invalid underscore'
lit_err fraction-separator 'fun main() { println(1.0_f) }' 'invalid underscore'
lit_err exponent-leading-separator 'fun main() { println(1.0e+_1) }' 'invalid underscore'
lit_err exponent-trailing-separator 'fun main() { println(1e1_) }' 'invalid underscore'
lit_err template-extra-token 'fun main() { println("${1 2}") }' 'unexpected token in string template'
lit_err do-while-uninitialized 'fun main() { var i = 0; do { if (i++ == 2) continue; val n = i } while (n < 4) }' "variable 'n' must be initialized"
lit_err raw-template-extra-token 'fun main() { println("""${1
2}""") }' 'line 2: unexpected token in string template'
# A change of a view that would be lost in its copy (collection_views.kt has the supported ones).
view_err() { lit_err "$1" "fun main() { val xs = mutableListOf(3, 1, 2); $2; println(xs) }" "$3"; }
view_err reversed-set 'xs.asReversed()[0] = 9' "'set' of 'asReversed' is not supported"
view_err reversed-set-op 'xs.asReversed()[0] += 9' "'set' of 'asReversed' is not supported"
view_err reversed-inc 'xs.asReversed()[0]++' "'set' of 'asReversed' is not supported"
view_err reversed-plus-assign 'xs.asReversed() += 9' "'+=' of 'asReversed' is not supported"
view_err reversed-add 'xs.asReversed().add(9)' "'add' of 'asReversed' is not supported"
view_err kept-view-set 'val r = xs.asReversed(); r[0] = 9' "'set' of 'asReversed' kept in a variable"
view_err kept-view-inc 'val r = xs.subList(0, 2); r[0]++' "'set' of 'subList' kept in a variable"
view_err kept-view-plus-assign 'val r = xs.asReversed(); r += 9' "'+=' of 'asReversed' kept in a variable"
view_err keys-minus-assign 'val m = mutableMapOf(1 to 2); m.keys -= 1' "'-=' of 'keys' is not supported"
# --target=js: front-end errors are reported as for native; a program runs under node (when installed).
msg=$("$NKC" --target=js "$out/bad.kt" -o "$out/x.js" 2>&1)
case "$msg" in *"line 2: unknown name 'nope'"*) echo "PASS target-js-error";; *) echo "FAIL target-js-error: $msg"; fail=1;; esac
if command -v node >/dev/null; then
  printf 'fun main() {\n  val xs = ArrayList<Long>()\n  for (i in 0 until 10) xs.add(i * 3000000000L)\n  var s = 0L\n  for (x in xs) s += x\n  println("sum=$s")\n}\n' > "$out/js.kt"
  if "$NKC" --target=js "$out/js.kt" -o "$out/js.js" 2>"$out/js.err" && [ "$(node "$out/js.js")" = "sum=135000000000" ]; then echo "PASS target-js"
  # js needs LLVM opt 22+ and the wasm32 collector bitcode (`zig build gc-bc -Dtarget=wasm32-wasi`); without them
  # (e.g. CI's LLVM 18) skip.
  elif grep -qE "LLVM opt [0-9]+\+|Zig GC bitcode missing" "$out/js.err"; then echo "SKIP target-js ($(head -1 "$out/js.err"))"
  else echo "FAIL target-js: $(head -c 300 "$out/js.err")"; fail=1; fi
else echo "SKIP target-js (no node)"; fi
# --target=js picks compact for programs that allocate possibly cyclic objects, else rc (compiler/tests/js_gc).
if command -v node >/dev/null && [ -s "$out/js.js" ]; then
  for t in compiler/tests/js_gc/*.kt; do
    n=$(basename "$t" .kt); want=rc; case "$n" in cyclic_*) want=compact;; esac
    if ! LL2JS_PRETTY=1 "$NKC" --target=js "$t" -o "$out/jsgc_$n.js" 2>"$out/jsgc_$n.err"; then
      if grep -q "Zig GC bitcode missing" "$out/jsgc_$n.err"; then echo "SKIP js-gc $n ($(head -1 "$out/jsgc_$n.err"))"
      else echo "FAIL js-gc $n: $(head -c 300 "$out/jsgc_$n.err")"; fail=1; fi; continue
    fi
    got=rc; grep -q '\$compact\$' "$out/jsgc_$n.js" && got=compact
    if [ "$got" = "$want" ] && [ "$(node "$out/jsgc_$n.js")" = "$(cat "${t%.kt}.out")" ]; then echo "PASS js-gc $n ($got)"
    else echo "FAIL js-gc $n: collector $got (want $want) or wrong output"; fail=1; fi
  done
else echo "SKIP js-gc (no node or target-js skipped)"; fi
# --minify: same output, smaller file (needs esbuild or bun on PATH).
if command -v node >/dev/null && [ -s "$out/js.js" ]; then
  if ! command -v esbuild >/dev/null && ! command -v bun >/dev/null; then echo "SKIP target-js-minify (no esbuild or bun)"
  elif "$NKC" --target=js --minify "$out/js.kt" -o "$out/js.min.js" 2>"$out/jsmin.err" && [ "$(node "$out/js.min.js")" = "sum=135000000000" ] \
      && [ "$(wc -c < "$out/js.min.js")" -lt "$(wc -c < "$out/js.js")" ]; then echo "PASS target-js-minify"
  else echo "FAIL target-js-minify: $(head -c 300 "$out/jsmin.err")"; fail=1; fi
fi
# Driver: usage errors, argv quoting of paths and flags (no shell), LTO flag filtering (compiler/tests/driver/run.sh).
NKC="$NKC" compiler/tests/driver/run.sh || fail=1
# Leak tests (own tests, compiler/tests/leaks): runtime live-object count, ASan, macOS leaks.
NKC="$NKC" compiler/tests/leaks/run.sh || fail=1
# --memory=arc (compiler/tests/arc): the ARC runtime, ownership, weak references, the C ABI, and every golden and
# leak test again under ARC. The runtime is Zig 0.17.1, as the collectors are.
if [ "$zig_ver" = "0.17.1" ]; then NKC="$NKC" compiler/tests/arc/run.sh || fail=1; else echo "SKIP arc (Zig 0.17.1 builds compiler/runtime/arc; found ${zig_ver:-none})"; fi
# GC tests:
# - Zig 0.17.1: native Zig collectors (native/gc/zig) + C collectors via archive/run.sh.
# - Zig 0.16.x: legacy C-via-Zig suite (native/gc/c/tests/zig; uses @cImport, not valid on 0.17).
NKC_ABS="$(cd "$(dirname "$NKC")" && pwd)/$(basename "$NKC")"
zig_ver="$(command -v zig >/dev/null && zig version || true)"
if [ "${zig_ver:-}" = "0.17.1" ]; then
  ( cd native/gc/zig && zig build test ) || fail=1
  ( export NKC="$NKC_ABS"; bash native/gc/c/tests/archive/run.sh ) || fail=1
else
  ( export NKC="$NKC_ABS"; cd native/gc/c/tests/zig && zig build ported ) || fail=1
  ( cd native/gc/c/tests/zig && zig build mt ) || fail=1
fi
rm -rf "$out"
kx_report_retries
[ $fail = 0 ] && echo "ALL PASSED" || { echo "SOME FAILED"; exit 1; }
