#!/usr/bin/env python3
"""Tests for scripts/zbmk_kotlin_run.py."""

from __future__ import annotations

# Allow `python3 -m unittest discover -s scripts -p 'test_zbmk*.py'` from the repo root.
import sys
from pathlib import Path as _Path
sys.path.insert(0, str(_Path(__file__).resolve().parent))


import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
RUNNER = HERE / "zbmk_kotlin_run.py"


class KotlinRunTests(unittest.TestCase):
    def test_usage(self) -> None:
        result = subprocess.run(
            [sys.executable, str(RUNNER)], capture_output=True, text=True
        )
        self.assertEqual(result.returncode, 2)

    def test_runs_the_named_binary(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            binary = Path(tmp) / "zkotlin.sum"
            binary.write_text("#!/bin/sh\necho ran-sum\n", encoding="utf-8")
            binary.chmod(binary.stat().st_mode | stat.S_IEXEC)
            env = dict(os.environ, ZBMK_BIN_DIR=tmp)
            result = subprocess.run(
                [sys.executable, str(RUNNER), "zkotlin", "sum"],
                capture_output=True,
                text=True,
                env=env,
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(result.stdout, "ran-sum\n")


if __name__ == "__main__":
    unittest.main()
