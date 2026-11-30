#!/bin/bash
# Materialize the pinned pyrlyn/zgc (kxgc) package and point the compiler at it.
# Offline after the first `zig fetch` of this hash (Zig's global cache).
set -euo pipefail
gcdir="$(cd "$(dirname "$0")" && pwd)"
HASH="kxgc-0.1.0-qQGyHj-NBgBNIKpm_Z6MfoQofQv4RxdvTBaBg2mfAPnu"
zigbin="${ZIG:-}"
if [ -z "$zigbin" ]; then
  if command -v zig >/dev/null 2>&1; then zigbin=$(command -v zig); else
    echo "error: Zig 0.17.1 required to fetch the kxgc pin. Set ZIG=/path/to/zig or install official 0.17.1" >&2
    exit 1
  fi
fi
ver=$("$zigbin" version 2>/dev/null || true)
if [ "$ver" != "0.17.1" ]; then
  echo "error: need official Zig 0.17.1 to fetch the kxgc pin (got '${ver:-missing}'). Set ZIG=..." >&2
  exit 1
fi

pkg="$gcdir/pkg"
need_unpack=1
if [ -f "$pkg/.kxgc-hash" ] && [ "$(cat "$pkg/.kxgc-hash")" = "$HASH" ] && [ -f "$pkg/build.zig" ] && [ -f "$pkg/kxgc.h" ]; then
  need_unpack=0
fi

if [ "$need_unpack" -eq 1 ]; then
  echo "fetching kxgc ${HASH}..." >&2
  ( cd "$gcdir" && "$zigbin" build prepare -p "$gcdir/zig-out-pkg" )
  src="$gcdir/zig-out-pkg/pkg"
  if [ ! -f "$src/build.zig" ]; then
    echo "error: zig build prepare did not install the kxgc package at $src" >&2
    exit 1
  fi
  rm -rf "$pkg"
  mkdir -p "$pkg"
  # copy rather than move: zig-out-pkg is a prefix and may be reused
  cp -R "$src/." "$pkg/"
  echo "$HASH" > "$pkg/.kxgc-hash"
fi

# Stable paths the compiler and the path-adapted C tests already use:
#   native/gc/zig  — zgc package root (`zig build gc-libs` lives here)
#   native/gc/c/<collector> — C sources and caps (tests/ and bench/ stay in-tree)
ln -sfn pkg "$gcdir/zig"
for d in common epoch incremental perceus rc compact; do
  ln -sfn "../pkg/$d" "$gcdir/c/$d"
done
ln -sfn ../pkg/kxgc.h "$gcdir/c/kxgc.h"
