# Upstream Kotlin tests for ZKotlin compiler

Tests are imported automatically from JetBrains/kotlin (pinned commit) — never copied by hand.

- `import.py`: sparse/blobless/shallow fetch at `PINNED_COMMIT`, selects single-file tests from
  `compiler/testData/codegen/{box,boxInline}`, `native/native.tests/testData`, `kotlin-native/backend.native/tests`,
  runs everything on zkotlinc and keeps only PASSING tests, byte for byte, in `box/` and `native/`; writes
  `manifest.json` (commit, every candidate with status/category/detail) and `report.md`.
  `python3 compiler/tests/upstream/import.py [--cache DIR] [--nkc PATH]`
- Updating to newer upstream tests: `python3 compiler/tests/upstream/import.py --update --summary /tmp/upstream-update.md`
  with a compiler built from `main`. `--update` moves the pin to the head of master, `--update REV` to a commit, branch or
  tag (`--update v2.4.21`). The summary lists what upstream added, changed, moved and removed, and which new tests do not
  pass yet. A kept test whose source did not change and that no longer passes is a regression of the compiler: the script
  then writes nothing and exits with 1. It also lists the tests that were rejected before and are now miscompiled or crash
  the compiler. Tests that are only for the JVM, JavaScript or Wasm backend go into the
  `exclude-*.txt` lists by themselves.
- `run.py` — re-runs the kept tests: `python3 compiler/tests/upstream/run.py` (box tests: driver calls `box()`, pass = `OK`;
  native tests with `main`: stdout must equal the `.out` golden). Directives (TARGET_BACKEND, IGNORE_BACKEND NATIVE,
  WITH_REFLECT, WITH_COROUTINES, FILE/MODULE, JVM imports, ...) make a test N/A.
- `report.py` — regenerates `report.md` from `manifest.json`.
- `bugs/` — minimal repros of miscompiles/crashes found by the import (expected vs actual in each header).
- Licensing: upstream tests are Apache-2.0, see `LICENSE` and `NOTICE`.
