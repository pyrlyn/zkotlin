#!/bin/bash
# Tests of --memory=arc (compiler/docs/arc.md). Groups, each reported separately:
#   runtime   compiler/runtime/arc: Zig unit and thread tests, again under ThreadSanitizer
#   kotlin    kt/*.kt: ownership, unwinding, weak references; stdout golden, nothing live at exit, with the
#             optimization pass on and off
#   opt       opt/*.kt: the pass removes exactly the pairs in <name>.report and the output does not change
#   cycles    cycles/*.kt: the compile-time warning (<name>.warn) and what stays live at exit (<name>.leak)
#   abi       abi/*.kt + .c: handles and weak handles from C, and from other threads (POSIX threads)
#   driver    usage errors of the options
#   sanitize  AddressSanitizer (LeakSanitizer on Linux), macOS `leaks`, ThreadSanitizer for abi/threads
#   existing  every compiler/tests/*.kt and compiler/tests/leaks/*.kt under --memory=arc: same stdout as their
#             .out files, nothing live at exit except the cycle tests listed in known-cycles.txt
# ARC_GROUPS="runtime kotlin ..." selects groups (default: all). ARC_JOBS sets the parallelism of `existing`.
set -u
cd "$(dirname "$0")/../../.."
NKC=${NKC:-compiler/build/zkotlinc.kexe}
[ -x "$NKC" ] || compiler/build.sh >/dev/null
. compiler/tests/toolchain.sh
. compiler/tests/leaks/leaks_at_exit.sh
export NK_OPT=${NK_OPT:-$(mise which opt 2>/dev/null || true)}
A=compiler/tests/arc
# zkotlinc.kexe links the prebuilt runtime (bin/zkotlinc builds it on demand; the tests call the compiler directly).
( cd compiler/runtime/arc && zig build ) || { echo "FAIL arc runtime build (Zig 0.17.1)"; exit 1; }
out=compiler/build/arc-tmp; rm -rf "$out"; mkdir -p "$out"; fail=0
groups=${ARC_GROUPS:-runtime kotlin opt cycles abi driver sanitize existing}
want() { case " $groups " in *" $1 "*) return 0;; esac; return 1; }
bad() { echo "FAIL $*"; fail=1; }
# arc_build <output> <source> [flags]: compile under --memory=arc; the linker's SDK version notes are not ours.
arc_build() { local o=$1 s=$2; shift 2; "$NKC" "$s" -o "$o" --memory=arc "$@" 2>"$o.cerr"; local rc=$?; grep -v '^ld: warning' "$o.cerr" > "$o.err"; return $rc; }
# golden <label> <binary> <expected stdout file>: same stdout, exit 0, "leak-check: OK".
golden() {
  local got rc; got=$(kx_with_timeout 300 "$2" 2>"$2.rerr"); rc=$?
  if [ $rc -eq 0 ] && [ "$got" = "$(cat "$3")" ] && grep -q '^leak-check: OK' "$2.rerr"; then echo "PASS $1"
  else bad "$1 (rc=$rc)"; grep -E 'live=[1-9]|FAIL|Exception' "$2.rerr" | head -5; fi
}

if want runtime; then
  if ! command -v zig >/dev/null 2>&1; then bad "runtime: zig not found (Zig 0.17.1 builds compiler/runtime/arc)"
  else
    (cd compiler/runtime/arc && zig build test) >"$out/zig.log" 2>&1 && echo "PASS runtime zig tests" || { bad "runtime zig tests"; tail -20 "$out/zig.log"; }
    (cd compiler/runtime/arc && zig build test -Dtsan) >"$out/zig-tsan.log" 2>&1 && echo "PASS runtime zig tests (ThreadSanitizer)" || { bad "runtime zig tests (ThreadSanitizer)"; tail -20 "$out/zig-tsan.log"; }
  fi
fi

if want kotlin; then
  for t in $A/kt/*.kt; do
    n=$(basename "$t" .kt)
    for m in on off; do
      if arc_build "$out/kt.$n.$m" "$t" --leak-check --arc-cycles=allow --arc-opt=$m; then golden "kotlin $n (arc-opt=$m)" "$out/kt.$n.$m" "${t%.kt}.out"
      else bad "kotlin $n (arc-opt=$m): compile"; cat "$out/kt.$n.$m.err"; fi
    done
  done
fi

if want opt; then
  for t in $A/opt/*.kt; do
    n=$(basename "$t" .kt)
    if ! arc_build "$out/opt.$n" "$t" --leak-check --arc-cycles=allow --arc-opt=report; then bad "opt $n: compile"; cat "$out/opt.$n.err"; continue; fi
    if [ "$(grep '^arc-opt:' "$out/opt.$n.err")" = "$(cat "${t%.kt}.report")" ]; then echo "PASS opt $n report"
    else bad "opt $n report: got '$(grep '^arc-opt:' "$out/opt.$n.err")'"; fi
    golden "opt $n (arc-opt=report)" "$out/opt.$n" "${t%.kt}.out"
    arc_build "$out/opt.$n.off" "$t" --leak-check --arc-cycles=allow --arc-opt=off && golden "opt $n (arc-opt=off)" "$out/opt.$n.off" "${t%.kt}.out"
  done
fi

if want cycles; then
  for t in $A/cycles/*.kt; do
    n=$(basename "$t" .kt)
    if ! arc_build "$out/cyc.$n" "$t" --leak-check; then bad "cycles $n: compile"; cat "$out/cyc.$n.err"; continue; fi
    if [ "$(grep 'warning:' "$out/cyc.$n.err" | sed "s|^$A/cycles/||")" = "$(cat "${t%.kt}.warn")" ]; then echo "PASS cycles $n warning"
    else bad "cycles $n warning"; cat "$out/cyc.$n.err"; fi
    got=$("$out/cyc.$n" 2>"$out/cyc.$n.rerr"); rc=$?
    live=$(grep -E '^leak-check: .* live=[1-9]' "$out/cyc.$n.rerr" | sed -E 's/allocated=[0-9]+ peak=[0-9]+ //')
    # A leak is the expected result here, so it is compared, not tolerated: exit 3 with exactly these objects live.
    if [ -s "${t%.kt}.leak" ]; then want_rc=3; else want_rc=0; fi
    if [ "$got" = "$(cat "${t%.kt}.out")" ] && [ "$live" = "$(cat "${t%.kt}.leak")" ] && [ $rc -eq $want_rc ]; then echo "PASS cycles $n live objects"
    else bad "cycles $n live objects (rc=$rc)"; echo "$live"; fi
    # --arc-cycles=error stops the compile; =allow prints nothing.
    if "$NKC" "$t" -S -o "$out/cyc.$n.ll" --memory=arc --arc-cycles=error 2>/dev/null; then bad "cycles $n: --arc-cycles=error compiled"; else echo "PASS cycles $n --arc-cycles=error"; fi
    if [ -z "$("$NKC" "$t" -S -o "$out/cyc.$n.ll" --memory=arc --arc-cycles=allow 2>&1)" ]; then echo "PASS cycles $n --arc-cycles=allow"; else bad "cycles $n: --arc-cycles=allow printed a diagnostic"; fi
  done
fi

if want abi; then
  for t in $A/abi/*.kt; do
    n=$(basename "$t" .kt)
    if [ "$n" = threads ] && [ "$(uname -s)" != Darwin ] && [ "$(uname -s)" != Linux ]; then echo "SKIP abi threads (POSIX threads)"; continue; fi
    extra=(); [ "$n" = threads ] && [ "$(uname -s)" = Linux ] && extra=(--link -lpthread)
    if arc_build "$out/abi.$n" "$t" --leak-check --link "${t%.kt}.c" ${extra[@]+"${extra[@]}"}; then golden "abi $n" "$out/abi.$n" "${t%.kt}.out"
    else bad "abi $n: compile"; cat "$out/abi.$n.err"; fi
  done
fi

if want driver; then
  t=$A/kt/weak_basic.kt
  usage() { # usage <label> <expected text> <flags...>
    local label=$1 text=$2; shift 2
    local msg; msg=$("$NKC" "$t" -o "$out/drv" "$@" 2>&1); local rc=$?
    if [ $rc -ne 0 ] && printf '%s' "$msg" | grep -qF -- "$text"; then echo "PASS driver $label"; else bad "driver $label (rc=$rc): $msg"; fi
  }
  usage "unknown --memory" "--memory must be" --memory=tracing
  usage "--gc with arc" "--gc and --gc-runtime do not apply" --memory=arc --gc=rc
  usage "--gc-runtime with arc" "--gc and --gc-runtime do not apply" --memory=arc --gc-runtime=c
  usage "--alloc pool with arc" "--memory=arc supports --alloc" --memory=arc --alloc pool
  usage "js target with arc" "--target=native only" --memory=arc --target=js
  usage "--arc-cycles without arc" "--arc-cycles needs --memory=arc" --arc-cycles=allow
  usage "--arc-opt without arc" "--arc-opt needs --memory=arc" --arc-opt=off
  usage "bad --arc-cycles" "--arc-cycles must be" --memory=arc --arc-cycles=maybe
  usage "bad --arc-opt" "--arc-opt must be" --memory=arc --arc-opt=fast
  usage "weak reference without arc" "need --memory=arc"
  # Strings and arrays keep their count in front of the data, not in an object header: no control block for them.
  printf 'fun main() {\n    val w = WeakReference("text")\n    println(w.get())\n}\n' > "$out/weak_string.kt"
  t=$out/weak_string.kt
  usage "weak reference to a string" "hold class instances only, not String" --memory=arc
  # A handle that is never disposed keeps its object: --leak-check names the class and the handle.
  printf 'class Session(val id: Int)\nfun main() {\n    val p = StableRef.create(Session(1)).asCPointer()\n    println(p.asStableRef<Session>().get().id)\n}\n' > "$out/handle_leak.kt"
  if arc_build "$out/handle_leak" "$out/handle_leak.kt" --leak-check; then
    "$out/handle_leak" >/dev/null 2>"$out/handle_leak.rerr"; rc=$?
    if [ $rc -eq 3 ] && grep -qx 'leak-check: class Session live=1' "$out/handle_leak.rerr" && grep -qx 'leak-check: weak reference or handle live=1' "$out/handle_leak.rerr"; then echo "PASS driver leaked handle is named"
    else bad "driver leaked handle is named (rc=$rc)"; cat "$out/handle_leak.rerr"; fi
  else bad "driver leaked handle: compile"; cat "$out/handle_leak.err"; fi
fi

if want sanitize; then
  kx_probe_asan
  san_list=$(ls $A/kt/*.kt $A/opt/*.kt $A/abi/*.kt)
  for t in $san_list; do
    n=$(basename "$t" .kt); links=(); [ -f "${t%.kt}.c" ] && links=(--link "${t%.kt}.c")
    if [ "$KX_ASAN" = 1 ]; then
      arc_build "$out/asan.$n" "$t" --alloc malloc --arc-cycles=allow --cflags "$KX_ASAN_CFLAGS" ${links[@]+"${links[@]}"}
      got=$(kx_with_timeout 300 "$out/asan.$n" 2>"$out/asan.$n.rerr"); rc=$?
      if [ $rc -eq 0 ] && [ "$got" = "$(cat "${t%.kt}.out")" ]; then echo "PASS asan $n"; else bad "asan $n (rc=$rc)"; head -20 "$out/asan.$n.rerr"; fi
    else echo "SKIP asan $n: $KX_ASAN_SKIP"; fi
    if command -v leaks >/dev/null 2>&1; then
      arc_build "$out/leaks.$n" "$t" --alloc malloc --arc-cycles=allow ${links[@]+"${links[@]}"}
      leaks_at_exit "$out/leaks.$n.report" "$PWD/$out/leaks.$n"
      if grep -q " 0 leaks for 0 total leaked bytes" "$out/leaks.$n.report"; then echo "PASS leaks $n"; else bad "leaks $n"; grep -E "leaks for|ROOT|^Leak" "$out/leaks.$n.report" | head -10; fi
    else echo "SKIP leaks $n (no macOS leaks tool)"; fi
  done
  # ThreadSanitizer sees the generated code, runtime.c and the C side; the ARC runtime's own races are covered
  # by its Zig tests under -Dtsan (group `runtime`).
  t=$A/abi/threads.kt
  # An empty C program built with the same compiler tells a broken ThreadSanitizer runtime from a finding: on
  # the macOS 26 runners the runtime of LLVM 20 crashes before main, as its AddressSanitizer hangs (kx_probe_asan).
  tsan_cc=${NK_CC:-$( [ -x /usr/bin/clang ] && echo /usr/bin/clang || command -v clang )}
  printf 'int main(void) { return 0; }\n' > "$out/tsan-probe.c"
  if ! $tsan_cc -fsanitize=thread "$out/tsan-probe.c" -o "$out/tsan-probe" 2>/dev/null; then echo "SKIP tsan threads: $tsan_cc cannot build with -fsanitize=thread"
  elif kx_with_timeout 30 "$out/tsan-probe" >/dev/null 2>&1; prc=$?; [ $prc -ne 0 ]; then echo "SKIP tsan threads: an empty program built with -fsanitize=thread does not run (exit $prc) with $tsan_cc"
  elif arc_build "$out/tsan.threads" "$t" --alloc malloc --cflags "-O1 -g -fsanitize=thread" --link "${t%.kt}.c"; then
    got=$(kx_with_timeout 600 "$out/tsan.threads" 2>"$out/tsan.threads.rerr"); rc=$?
    if [ $rc -eq 0 ] && [ "$got" = "$(cat "${t%.kt}.out")" ] && ! grep -q 'ThreadSanitizer' "$out/tsan.threads.rerr"; then echo "PASS tsan threads"
    else bad "tsan threads (rc=$rc)"; grep -v '^    #' "$out/tsan.threads.rerr" | head -20; fi
  else echo "SKIP tsan threads: no ThreadSanitizer build ($(head -1 "$out/tsan.threads.err"))"; fi
fi

if want existing; then
  kx_require_free_space || exit 1
  one() {
    local t=$1 out=$2 n exp raw rc live
    n=$(basename "$t" .kt); exp="${t%.kt}.out"; key=${t#compiler/}; key=${key%.kt}
    if ! "$NKC" "$t" -o "$out/ex.$n" --memory=arc --leak-check 2>"$out/ex.$n.err"; then echo "COMPILE $key"; return; fi
    raw=$(kx_with_timeout 300 "$out/ex.$n" 2>&1); rc=$?
    grep -q 'warning: .* can form a reference cycle' "$out/ex.$n.err" && warned=1 || warned=0
    rm -f "$out/ex.$n"
    if [ "$(printf '%s\n' "$raw" | grep -v -e '^leak-check: ' -e '^region: ')" != "$(cat "$exp")" ]; then echo "DIFF $key"; return; fi
    if [ $rc -ne 0 ] && ! grep -q '^Exception in thread' "$exp"; then echo "LEAK $key warned=$warned"; return; fi
    echo "CLEAN $key"
  }
  export -f one kx_with_timeout; export NKC
  ls compiler/tests/*.kt compiler/tests/leaks/*.kt | xargs -P "${ARC_JOBS:-4}" -I{} bash -c 'one "$@"' _ {} "$out" > "$out/existing.txt"
  known=$(grep -v '^#' $A/known-cycles.txt | sort)
  leaked=$(grep '^LEAK' "$out/existing.txt" | awk '{print $2}' | sort)
  grep -E '^(DIFF|COMPILE)' "$out/existing.txt" | while read -r l; do echo "FAIL existing $l"; done
  grep -qE '^(DIFF|COMPILE)' "$out/existing.txt" && fail=1
  if [ "$leaked" = "$known" ]; then echo "PASS existing: live objects only in the $(printf '%s\n' "$known" | wc -l | tr -d ' ') known cycle tests"
  else bad "existing: the tests that leak differ from known-cycles.txt"; diff <(printf '%s\n' "$known") <(printf '%s\n' "$leaked"); fi
  if grep '^LEAK' "$out/existing.txt" | grep -q 'warned=0'; then bad "existing: a leaking test compiled without a cycle warning"; grep 'warned=0' "$out/existing.txt"
  else echo "PASS existing: every leaking test was reported at compile time"; fi
  echo "existing: $(grep -c '^CLEAN' "$out/existing.txt") clean, $(grep -c '^LEAK' "$out/existing.txt") known cycles, $(grep -cE '^(DIFF|COMPILE)' "$out/existing.txt") failed of $(wc -l < "$out/existing.txt" | tr -d ' ')"
fi

kx_report_retries
[ $fail -eq 0 ] && echo "ARC ALL PASSED" || { echo "ARC FAILED"; exit 1; }
