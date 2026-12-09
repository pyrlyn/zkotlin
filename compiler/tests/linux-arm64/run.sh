#!/bin/bash
# Runs the compiler and its tests on Linux arm64 from a macOS or Linux x86_64 machine: cross-builds zkotlinc for
# linux_arm64, builds an Ubuntu image with the platform's toolchain (Dockerfile), and runs a command in a container
# on a copy of this checkout. Default command: the ARC suite.
#
#   compiler/tests/linux-arm64/run.sh [command...]
#
# Needs Docker with an arm64 engine: native on Apple Silicon, emulated (slow) on x86_64. DOCKER overrides the
# client, for example DOCKER="docker --context colima".
set -euo pipefail
cd "$(dirname "$0")/../../.."
DOCKER=${DOCKER:-docker}
ZKOTLIN_KN_TARGET=linux_arm64 ZKOTLIN_KN_FLAGS=${ZKOTLIN_KN_FLAGS:--opt} compiler/build.sh
$DOCKER build -q --platform linux/arm64 -t zkotlin-linux-arm64 compiler/tests/linux-arm64 >/dev/null
[ $# -gt 0 ] || set -- compiler/tests/arc/run.sh
# The checkout is copied, not mounted for writing: the build writes next to the sources, and the host's own
# objects must not be replaced by Linux ones. seccomp=unconfined: ThreadSanitizer has to switch off address-space
# randomization for itself, which Docker's default profile forbids.
exec $DOCKER run --rm --platform linux/arm64 --security-opt seccomp=unconfined -v "$PWD:/src:ro" zkotlin-linux-arm64 bash -c '
  set -e
  mkdir /work
  tar -C /src --exclude=.zig-cache --exclude=zig-out --exclude=./compiler/build --exclude=./.git -cf - . | tar -C /work -xf -
  mkdir -p /work/compiler/build
  cp /src/compiler/build/linux_arm64/zkotlinc.kexe /work/compiler/build/
  cd /work
  # opt of the same LLVM major as clang, as in the CI jobs: a newer opt writes IR that clang cannot read.
  export NK_CC=$(command -v clang)
  export NK_OPT=/usr/lib/llvm-$("$NK_CC" --version | sed -n "s/.*clang version \([0-9][0-9]*\).*/\1/p" | head -1)/bin/opt
  bash native/gc/ensure_pkg.sh
  (cd native/gc/zig && zig build gc-libs)
  exec "$@"' -- "$@"
