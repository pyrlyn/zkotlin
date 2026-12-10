#!/usr/bin/env python3
"""Run one pre-built vs_kn binary for zbmk.

Usage: zbmk_kotlin_run.py TOOLCHAIN WORKLOAD

Looks up `$ZBMK_BIN_DIR/TOOLCHAIN.WORKLOAD` (default: `.tools/vs-kn/` under the
repository root). That is the naming used by `bench/vs_kn/run.py` (`zkotlin.sum`,
`kotlin-native.matmul`, `zkotlin-perceus.lru`, …).
"""

from __future__ import annotations

import os
import sys
from pathlib import Path


def repo_root() -> Path:
    return Path(__file__).resolve().parent.parent


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        sys.stderr.write("usage: zbmk_kotlin_run.py TOOLCHAIN WORKLOAD\n")
        return 2
    toolchain, workload = argv
    bindir = Path(os.environ.get("ZBMK_BIN_DIR", repo_root() / ".tools" / "vs-kn"))
    binary = bindir / f"{toolchain}.{workload}"
    if not binary.is_file() or not os.access(binary, os.X_OK):
        sys.stderr.write(f"zbmk_kotlin_run: not an executable file: {binary}\n")
        return 127
    os.execv(os.path.abspath(binary), [str(binary)])
    return 127


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
