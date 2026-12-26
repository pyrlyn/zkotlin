# Agent notes

Start with [`compiler/docs/ARCHITECTURE.md`](compiler/docs/ARCHITECTURE.md) (pipeline, key files, how to add a feature,
regression checklist) and `STATUS.md`. See [native GC integration](native/gc/README.md).

Rules: one feature per PR from fresh main; upstream tests stay byte-for-byte unmodified; no new dependencies without
approval; docs, comments and commits in English.
GC tests: all new GC tests are written in Zig, in `native/gc/c/tests/zig` (see its README); do not add new C
or shell GC tests. `native/gc/c/tests/zig/compare.sh` checks the port against the archived `native/gc/c/tests/archive/run.sh`.

## ARC mode (`--memory=arc`)

Read [`compiler/docs/arc.md`](compiler/docs/arc.md) first. The runtime is `compiler/runtime/arc` (Zig), the code
generation is `compiler/src/backend/native/NativeArc.kt` and `ArcOpt.kt`.

- ARC stays out of the collectors: no Kotlin- or ARC-specific change in pyrlyn/zgc, and no change to what
  `--gc=...` does or defaults to. ARC never turns on a cycle collector, in any form.
- `compiler/runtime/arc/include/zkarc.h` is a stable ABI. Adding a function keeps `ZKARC_ABI_VERSION`. Changing
  or removing a signature, a struct field, the meaning of the header word (`CB_BIT`, the count mask) or a rule in
  the header comment (who may call what from which thread, when an object is destroyed) raises it, in `zkarc.h`
  and `arc.zig` together, with the change described in `arc.md`.
- The header word is written by both sides: `ARC_REL_DEC` / `ARC_ON_ZERO` in `NativeArc.kt` and `CB_BIT` /
  `CNT_MASK` in `arc.zig` change together.
- A new ownership rule, or a change to one, goes into the table in `arc.md` and gets a fixture in
  `compiler/tests/arc/kt` that observes it through a `WeakReference`.
- `ArcOpt` may only remove counting it can justify from the IR it reads. A new pattern needs a fixture in
  `compiler/tests/arc/opt` with its `.report`, and a case there that must not be removed.
- Before a PR that touches any of this: `compiler/tests/arc/run.sh` must print `ARC ALL PASSED` (it includes the
  runtime tests under ThreadSanitizer, the sanitizer runs, and every golden and leak test under ARC). A test added
  to `compiler/tests/arc/known-cycles.txt` needs a reason in the PR: that list only grows for programs that build
  cycles on purpose.
- New runtime tests are Zig (`compiler/runtime/arc/src/tests.zig`); fixtures that need a C side go in
  `compiler/tests/arc/abi`.

## Documentation

Docs and specs are kept in Obsidian format. The repository root is the vault (`.obsidian/`);
notes live in `docs/` and start from `docs/Home.md`.

- Every note starts with YAML frontmatter: `title` and `tags` (the repository name plus the note
  type: `moc`, `overview`, `architecture`, `module`, `guide`, `reference`, `spec`, `research` or
  `adr`).
- Link notes with relative Markdown links (`[Usage](docs/usage.md#options)`), not wiki-links:
  `scripts/test_docs.py` checks the Markdown links of the contributor documents, and the README
  links into `docs/` and `compiler/docs/` by path. `.obsidian/app.json` sets `useMarkdownLinks` so
  Obsidian writes them this way.
- Every new note is linked from `docs/Home.md` or from a note it links to. No orphan notes and no
  broken links.
- `README.md`, `AGENTS.md`, `CONTRIBUTING.md`, the changelog and the plan files stay plain GitHub
  Markdown.
- A change that alters behavior a note describes updates that note in the same pull request.

## CI workflows

`.github/workflows/*.yml` are generated from the CUE package in `ci/cue`, which takes the shared
rules from [pyrlyn/ci](https://github.com/pyrlyn/ci). Edit the CUE, never the YAML:

```bash
bash ci/cue/gen.sh         # write the workflows
bash ci/cue/gen.sh check   # fail when they differ
bash ci/cue/gen.sh update  # take the newest pyrlyn/ci, then write them
```
