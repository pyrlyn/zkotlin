#!/bin/bash
# Sequential PIT batches (one JVM per batch, 4g minions, 2 threads, at most 40 mutants per class).
# usage: mutation/jvm/pit-batches.sh [outdir]   results: <outdir>/<batch>/mutations.csv, resumable.
set -u
cd "$(dirname "$0")"; out=${1:-$HOME/Grok/mutation-tests/runs/pit}
for b in "lexer:zkotlin.Lexer*,zkotlin.Tok*" "parser:zkotlin.Parser*" \
  "types:zkotlin.Ty*,zkotlin.Types*,zkotlin.Generics*,zkotlin.Subst*,zkotlin.TypeRef*,zkotlin.TypeParam*" \
  "escape:zkotlin.Escape*,zkotlin.Prelude*,zkotlin.Scope*,zkotlin.Uses*,zkotlin.LiftedLocals*" \
  "native:zkotlin.NativeBackend*"; do
  n=${b%%:*}; c=${b#*:}
  [ -s "$out/$n/mutations.xml" ] && continue
  nice -n 10 gradle --no-daemon -q pitest -Dkx.skip=${KX_SKIP:-} -Dkx.pit.threads=2 -Dkx.pit.xmx=4g \
    -Dkx.pit.timeoutFactor=3 -Dkx.pit.timeoutConst=60000 -Dkx.pit.maxPerClass=${MAX_PER_CLASS:-40} -Dkx.pit.classes="$c"
  mkdir -p "$out/$n"; cp -R build/reports/pitest/. "$out/$n/"
done
