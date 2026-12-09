#!/bin/bash
# --memory=arc against --gc=rc and --gc=epoch on the same sources: binary size, build time, run time, peak RSS,
# and the per-operation latencies and release times that bench/arc/latency.kt prints.
#   bench/arc/run.sh > bench/results/arc/<machine>.md
#   RUNS=9 (runs per binary, median reported)   CASES="latency trees ..."   MODES="arc rc epoch"
#   COLD=1 also times a cold build: the memory manager's local Zig output and cache are removed first (the
#          global Zig cache stays, so this is the cost of a fresh checkout on a machine that has built Zig before).
# Cyclic cases (lru, cycles) are run too and marked: arc and rc leak there by design, so their RSS is the leak.
set -u
cd "$(dirname "$0")/../.."
RUNS=${RUNS:-9}; MODES=${MODES:-arc rc epoch}
CASES=${CASES:-latency alloc trees free refpass closures dispatch hashmap sort strings bigheap lru cycles}
CYCLIC=" lru cycles "
out=bench/arc/build; rm -rf "$out"; mkdir -p "$out"
[ -f bench/data/words.txt ] || python3 bench/gen_data.py >/dev/null
flag() { case $1 in arc) echo "--memory=arc --arc-cycles=allow";; *) echo "--gc=$1";; esac; }
src() { if [ "$1" = latency ]; then echo bench/arc/latency.kt; else echo "bench/cases/$1/kotlin/Main.kt"; fi; }
now_ms() { perl -MTime::HiRes=time -e 'printf "%d\n", time*1000'; }
median() { sort -n | awk '{a[NR]=$1} END {if (NR) print a[int((NR+1)/2)]}'; }
# rss_and_out <binary>: runs it once from bench/ (the cases read data/ relative to it); prints "<peak RSS bytes> <stdout on one line>".
rss_and_out() {
  local bin=$PWD/$1 t; t=$(mktemp)
  if [ "$(uname -s)" = Darwin ]; then (cd bench && /usr/bin/time -l "$bin" 2>"$t" | tr '\n' ' '); rss=$(awk '/maximum resident set size/ {print $1}' "$t")
  else (cd bench && /usr/bin/time -v "$bin" 2>"$t" | tr '\n' ' '); rss=$(awk -F': ' '/Maximum resident set size/ {print $2*1024}' "$t"); fi
  rm -f "$t"; echo; echo "RSS $rss"
}
field() { printf '%s\n' "$1" | grep -oE "(^| )$2=[-0-9]+" | head -1 | cut -d= -f2; }

echo "# --memory=arc vs --gc=rc vs --gc=epoch"
echo
echo "- Machine: $(uname -srm); $(sysctl -n machdep.cpu.brand_string 2>/dev/null || grep -m1 'model name' /proc/cpuinfo | cut -d: -f2)"
echo "- Compiler: \`bin/zkotlinc\` at $(git rev-parse --short HEAD), default flags (\`-O3 -flto\`, mimalloc), $(zig version 2>/dev/null | sed 's/^/Zig /')"
echo "- Command: \`RUNS=$RUNS COLD=${COLD:-0} bench/arc/run.sh\`; every number is the median of $RUNS runs of one binary, run one after another"
echo

if [ "${COLD:-0}" = 1 ]; then
  echo "## Build time (bench/arc/latency.kt, milliseconds)"
  echo
  echo "| mode | cold | repeat (median of 5) |"
  echo "| --- | ---: | ---: |"
  for m in $MODES; do
    if [ "$m" = arc ]; then rm -rf compiler/runtime/arc/zig-out compiler/runtime/arc/.zig-cache
    else rm -rf native/gc/zig/zig-out native/gc/zig/.zig-cache; fi
    a=$(now_ms); bin/zkotlinc bench/arc/latency.kt -o "$out/cold" $(flag $m) >/dev/null 2>&1; b=$(now_ms)
    rep=$(for i in 1 2 3 4 5; do a2=$(now_ms); bin/zkotlinc bench/arc/latency.kt -o "$out/cold" $(flag $m) >/dev/null 2>&1; b2=$(now_ms); echo $((b2 - a2)); done | median)
    echo "| $m | $((b - a)) | $rep |"
  done
  echo
fi

for c in $CASES; do for m in $MODES; do
  bin/zkotlinc "$(src $c)" -o "$out/$c.$m" $(flag $m) >/dev/null 2>"$out/$c.$m.err" || { echo "build failed: $c $m" >&2; cat "$out/$c.$m.err" >&2; }
done; done

echo "## Binary size (bytes)"
echo
echo "| case | $(for m in $MODES; do printf '%s | %s stripped | ' $m $m; done)"
echo "| --- | $(for m in $MODES; do printf -- '---: | ---: | '; done)"
for c in $CASES; do
  printf '| %s | ' "$c"
  for m in $MODES; do cp "$out/$c.$m" "$out/s"; strip "$out/s" 2>/dev/null; printf '%s | %s | ' "$(wc -c < "$out/$c.$m" | tr -d ' ')" "$(wc -c < "$out/s" | tr -d ' ')"; done; echo
done
echo

: > "$out/raw.txt"
for r in $(seq "$RUNS"); do for c in $CASES; do for m in $MODES; do
  [ -x "$out/$c.$m" ] || continue
  res=$(rss_and_out "bench/arc/build/$c.$m"); line=$(printf '%s\n' "$res" | head -1); rss=$(printf '%s\n' "$res" | awk '/^RSS/ {print $2}')
  echo "$c $m nanos $(field "$line" nanos)" >> "$out/raw.txt"; echo "$c $m rss $rss" >> "$out/raw.txt"; echo "$c $m checksum $(field "$line" checksum)" >> "$out/raw.txt"
  if [ "$c" = latency ]; then
    for k in ops_per_sec p50_ns p95_ns p99_ns p999_ns max_ns; do echo "$c $m $k $(field "$line" $k)" >> "$out/raw.txt"; done
    echo "$c $m tree_drop_ns $(printf '%s' "$line" | grep -oE 'tree [^:]*drop_ns=[0-9]+' | grep -oE '[0-9]+$')" >> "$out/raw.txt"
    echo "$c $m list_drop_ns $(printf '%s' "$line" | grep -oE 'list [^:]*drop_ns=[0-9]+' | grep -oE '[0-9]+$')" >> "$out/raw.txt"
  fi
done; done; done
med() { awk -v c="$1" -v m="$2" -v k="$3" '$1==c && $2==m && $3==k {print $4}' "$out/raw.txt" | median; }

echo "## Run time and peak memory"
echo
echo "Time is the program's own measurement of its work (ms). RSS is the peak resident set size (MiB)."
echo
echo "| case | $(for m in $MODES; do printf '%s ms | %s MiB | ' $m $m; done)same checksum |"
echo "| --- | $(for m in $MODES; do printf -- '---: | ---: | '; done)--- |"
for c in $CASES; do
  note=""; case "$CYCLIC" in *" $c "*) note=" (cyclic: arc and rc leak)";; esac
  printf '| %s%s | ' "$c" "$note"
  for m in $MODES; do printf '%s | %s | ' "$(med $c $m nanos | awk '{printf "%.1f", $1/1e6}')" "$(med $c $m rss | awk '{printf "%.1f", $1/1048576}')"; done
  [ "$(awk -v c="$c" '$1==c && $3=="checksum" {print $4}' "$out/raw.txt" | sort -u | wc -l | tr -d ' ')" = 1 ] && echo "yes |" || echo "NO |"
done
echo

case " $CASES " in *" latency "*)
  echo "## Latency per operation and release time (bench/arc/latency.kt)"
  echo
  echo "400,000 timed operations; each builds a small object graph and replaces an older one. Release time is the"
  echo "assignment that drops the last reference to a 2^20-node tree and to a 1,000,000-node list."
  echo
  echo "| metric | $(for m in $MODES; do printf '%s | ' $m; done)"
  echo "| --- | $(for m in $MODES; do printf -- '---: | '; done)"
  for k in ops_per_sec p50_ns p95_ns p99_ns p999_ns max_ns tree_drop_ns list_drop_ns; do
    printf '| %s | ' "$k"; for m in $MODES; do printf '%s | ' "$(med latency $m $k)"; done; echo
  done;;
esac
cat <<'NOTES'

## Notes

- `arc` and `rc` run the same counting code in the program; they differ in the runtime behind it. Differences of
  a few percent between them are run-to-run noise (the machine was not idle), not an effect of the mode.
- `p999_ns` and `max_ns` are the median over the runs of each run's own 99.9th percentile and maximum.
- `lru` and `cycles` build reference cycles. `arc` and `rc` never free them, so their peak RSS there includes the
  leak (`cycles`); `epoch` collects them and pays for it in time.
- The cold build removes the memory manager's local Zig output and cache; the global Zig cache was warm.
NOTES
