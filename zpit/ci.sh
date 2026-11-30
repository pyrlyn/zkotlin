#!/bin/bash
# Pinned-fixture mutation-score gate for CI. Uses only the hand-written IR under tests/fixtures
# and the operators those fixtures were written for, so the score is stable.
#
# Thresholds (document the expected scores here; do not change a fixture without updating them):
#   arith.ll  + icmp-flip,arith-swap           -> 2/3  (the add of 0 is an equivalent mutant)
#   cond.ll   + select-swap,br-swap            -> 2/2
#   suite of the two with those four operators -> at least SCORE_MIN
set -eu
cd "$(dirname "$0")"
SCORE_MIN=${ZPIT_SCORE_MIN:-0.5}
zpit_bin=${ZPIT:-$(pwd)/zig-out/bin/zpit}
if [ ! -x "$zpit_bin" ]; then
  if command -v mise >/dev/null 2>&1; then
    mise exec -- zig build -Doptimize=ReleaseSafe
  else
    zig build -Doptimize=ReleaseSafe
  fi
fi
"$zpit_bin" tests/fixtures/arith.ll --ops icmp-flip,arith-swap --timeout 10 --score-min "$SCORE_MIN"
"$zpit_bin" tests/fixtures/cond.ll --ops select-swap,br-swap --timeout 10 --score-min 1
"$zpit_bin" tests/fixtures/arith.ll tests/fixtures/cond.ll --suite \
  --ops icmp-flip,arith-swap,select-swap,br-swap --timeout 10 --score-min "$SCORE_MIN"
echo "zpit ci: score gate passed (min $SCORE_MIN)"
