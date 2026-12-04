#!/bin/bash
# Leak tests for ZKotlin compiler's own memory management (not upstream / Kotlin Native tests).
# For each tests/leaks/*.kt:
#   1. --leak-check build: stdout must equal <name>.out and the runtime must report zero live
#      reference-counted objects at exit ("leak-check: OK", exit 0).
#   2. AddressSanitizer build (--alloc malloc, so ASan sees every object): no use-after-free / double free / overflow (exit 0, same stdout).
#   1b. <name>.regions (optional): lines the region report must contain (see runtime.c regions).
#   3. macOS `leaks --atExit` on a --alloc malloc build: "0 leaks" (leaks cannot inspect the mimalloc heap).
set -u
cd "$(dirname "$0")/../../.."
NKC=${NKC:-compiler/build/zkotlinc.kexe}
. compiler/tests/leaks/at_exit.sh
[ -x "$NKC" ] || compiler/build.sh >/dev/null
. compiler/tests/toolchain.sh
. compiler/tests/leaks/leaks_at_exit.sh
out=compiler/build/leak-tmp; rm -rf "$out"; mkdir -p "$out"; fail=0
kx_probe_asan; [ "$KX_ASAN" = 0 ] && echo "SKIP asan (all leak tests): $KX_ASAN_SKIP"
for t in compiler/tests/leaks/*.kt; do
  n=$(basename "$t" .kt); exp=$(cat "compiler/tests/leaks/$n.out")
  if ! "$NKC" --leak-check "$t" -o "$out/$n.lc" 2>"$out/$n.err"; then echo "FAIL leak $n: compile: $(cat "$out/$n.err")"; fail=1; continue; fi
  got=$("$out/$n.lc" 2>"$out/$n.lcerr"); rc=$?
  if [ $rc -eq 0 ] && [ "$got" = "$exp" ] && grep -q "leak-check: OK" "$out/$n.lcerr"; then echo "PASS leak-count $n"
  else echo "FAIL leak-count $n (rc=$rc)"; cat "$out/$n.lcerr"; fail=1; fi
  # Region tests: <name>.regions lists lines the --leak-check region report must contain
  # (per-region allocation counts, collector visits; RC-region objects are never visited).
  if [ -f "compiler/tests/leaks/$n.regions" ]; then
    # `region:` lines come from C collector accounting in runtime/gc.c. Experimental Zig collectors
    # do not emit them yet (parity gap). Skip the check when the Zig backend is active.
    rt="${ZKOTLIN_GC_RUNTIME:-${NEWKOTLIN_GC_RUNTIME:-zig}}"
    case "$rt" in
      c|C)
        ok=1; while IFS= read -r line; do grep -qF -- "$line" "$out/$n.lcerr" || { ok=0; echo "  missing: $line"; }; done < "compiler/tests/leaks/$n.regions"
        if [ $ok = 1 ]; then echo "PASS regions $n"; else echo "FAIL regions $n"; grep '^region:' "$out/$n.lcerr"; fail=1; fi
        ;;
      *)
        echo "SKIP regions $n (Zig GC backend; region: report is C-collector-only)"
        ;;
    esac
  fi
  if [ "$KX_ASAN" = 1 ]; then
    "$NKC" --alloc malloc --cflags "$KX_ASAN_CFLAGS" "$t" -o "$out/$n.asan" 2>/dev/null
    got=$(LSAN_OPTIONS="suppressions=$PWD/compiler/tests/leaks/lsan.supp${LSAN_OPTIONS:+:$LSAN_OPTIONS}" kx_with_timeout 300 "$out/$n.asan" 2>"$out/$n.asanerr"); rc=$?
    if [ $rc -eq 0 ] && [ "$got" = "$exp" ]; then echo "PASS asan $n"
    else echo "FAIL asan $n (rc=$rc$([ $rc -eq 142 ] && echo ', timed out after 300 s'))"; head -20 "$out/$n.asanerr"; fail=1; fi
  fi
  # macOS only: on Linux the ASan build above includes LeakSanitizer.
  if ! command -v leaks >/dev/null 2>&1; then echo "SKIP leaks $n (no macOS leaks tool)"; continue; fi
  "$NKC" --alloc malloc "$t" -o "$out/$n" 2>/dev/null
  leaks_at_exit "$out/$n.leaks" "$out/$n"; lrc=$?
  if grep -q " 0 leaks for 0 total leaked bytes" "$out/$n.leaks"; then echo "PASS leaks $n"
  else echo "FAIL leaks $n (leaks rc=$lrc)"; grep -E "leaks for|ROOT|^Leak|error|rror:" "$out/$n.leaks" | head -20; fail=1; fi
done
# Repeated `leaks` check with 4 collector threads: slab memory reachable only through interior pointers
# used to be reported as a ROOT LEAK in ~20% of dlist runs (epoch GC, loaded machine); 72 runs, 6 at a time, catch it (measured: HEAD before the fix failed 2 of 36, 30 of 80; after 0 of 228).
if [ "${ZGC:-${ZKOTLIN_GC:-${NEWKOTLIN_GC:-default}}}" = epoch ] && command -v leaks >/dev/null 2>&1; then NKC="$NKC" KX_GC_THREADS=4 compiler/tests/leaks/stress.sh dlist 72 || fail=1; fi
[ $fail -eq 0 ] && echo "LEAKS ALL PASSED" || { echo "LEAKS FAILED"; exit 1; }
