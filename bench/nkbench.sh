#!/bin/bash
# ZKotlin compiler (default allocator; NKFLAGS adds compiler flags) on every case: warm-up + 5 runs, mean of the middle 3, in ms.
#   ./nkbench.sh <name> [git-ref]   -> results/nk/<name>.txt  ("case ms" per line, summary of this run)
#   and one file per benchmark: results/${NKBENCH_SUITE:-nk}/<case>.json (every run appended: date, commit,
#   ref, machine, toolchain, GC, mean ms and the 5 raw timings; see record.py).
# With a git ref the compiler is built from that ref (e.g. main = 'old NewKotlin' baseline);
# otherwise the working tree compiler is used.
set -eu
cd "$(dirname "$0")"
export ZKOTLIN_RUNTIME=${ZKOTLIN_RUNTIME:-${NEWKOTLIN_RUNTIME:-$PWD/../compiler/runtime/runtime.c}}
name=$1; ref=${2:-}
mkdir -p results/nk ../compiler/build/nk
if [ -n "$ref" ]; then
  # Any commit-ish (branch, remote ref like origin/main, tag, SHA); archived from the repo root so the
  # path does not depend on the current directory. The directory name is the resolved short SHA.
  sha=$(git rev-parse --verify --quiet "$ref^{commit}") || { echo "nkbench: unknown git ref: $ref" >&2; exit 2; }
  d=../compiler/build/nk-ref-$(git rev-parse --short "$sha"); rm -rf "$d"; mkdir -p "$d"
  # The compiler finds the collectors at runtime/../../native/gc, and their Zig archives are build output (not in
  # git), so the ref's native/gc and the launcher that builds those archives come along with compiler/.
  git -C "$(git rev-parse --show-toplevel)" archive "$sha" compiler native/gc bin | tar -x -C "$d"
  (cd "$d/compiler" && ./build.sh >/dev/null 2>&1) || { echo "nkbench: building the compiler at $ref failed" >&2; exit 1; }
  "$d/bin/zkotlinc" --gc-libs-only ${NKFLAGS:-} >/dev/null 2>&1 || { echo "nkbench: building the GC libraries at $ref failed" >&2; exit 1; }
  NKC=$d/compiler/build/zkotlinc.kexe; RT=$d/compiler/runtime/runtime.c
else
  [ -x ../compiler/build/zkotlinc.kexe ] || ../compiler/build.sh >/dev/null
  NKC=../compiler/build/zkotlinc.kexe; RT=../compiler/runtime/runtime.c
fi
[ -f data/words.txt ] || python3 gen_data.py >/dev/null
cat data/words.txt > /dev/null
gc=$(echo " ${NKFLAGS:-} " | grep -oE -- '--gc[= ][a-z0-9_-]+' | tail -1 | sed -E 's/--gc[= ]//'); gc=${gc:-${ZKOTLIN_GC:-${NEWKOTLIN_GC:-epoch}}}
out=results/nk/$name.txt; : > "$out"
echo "# $name ${ref:-working tree} $(date '+%Y-%m-%d %H:%M %Z') load: $(sysctl -n vm.loadavg)" >> "$out"
# NKBENCH_BUILD_ONLY=1: only build (through the nkbuild.sh cache) and exit, nothing is run or recorded.
for c in sum $(ls cases); do
  src=cases/$c/kotlin/Main.kt; [ $c = sum ] && src=kotlin/Main.kt
  b=../compiler/build/nk/$name.$c
  ./nkbuild.sh "$b" "$NKC" "$src" --runtime "$RT" ${NKFLAGS:-}
  [ -n "${NKBENCH_BUILD_ONLY:-}" ] && continue
  "$b" >/dev/null
  ts=""; for r in 1 2 3 4 5; do ts="$ts $("$b" | grep -oE 'nanos=[0-9]+' | cut -d= -f2)"; done
  ms=$(python3 -c "v=sorted(map(int,'$ts'.split()))[1:4]; print(round(sum(v)/3/1e6, 3))")
  echo "$c $ms" >> "$out"
  python3 record.py "${NKBENCH_SUITE:-nk}" "$c" --run "$name" --gc "$gc" ${ref:+--ref "$ref" --commit "$sha"} \
    ms="$ms" raw_ns="$(echo $ts | tr ' ' ',')" flags="${NKFLAGS:-}"
done
[ -n "${NKBENCH_BUILD_ONLY:-}" ] && { rm -f "$out"; exit 0; }
cat "$out"
