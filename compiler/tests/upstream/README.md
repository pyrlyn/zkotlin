# Official Kotlin fixtures

The source is [JetBrains/kotlin](https://github.com/JetBrains/kotlin). The pin in
`import.py` and `manifest.json` identifies a Git commit. A Kotlin/Native release is
only a build prerequisite.

## Check and update

Run at the project root with Git and Python 3.11 or newer.

```sh
u=compiler/tests/upstream
python3 "$u/test_sync.py"
python3 "$u/import.py" --check
python3 "$u/import.py" --check --update cd1cb3ff26c4d9a9a7d0f9fdab22e248ed0e56ba
python3 "$u/import.py" --update --jobs 4 --summary /tmp/upstream.md
```

`--check` (also `--dry-run`) reads Git trees without running any fixture. It returns
0 for identical inventories, 2 for changes and 1 for fetch or validation failure.
Only the ignored Git cache may be populated. JSON on stdout lists exact paths.
A move pairs one deletion with one addition of identical bytes. A move with an edit
counts as a deletion and an addition. A change to the commit, file mode, license
metadata or timestamps alone does not move the pin. The first comparison with a
legacy manifest reads the complete pinned tree from Git, including old non-passes.

`--update` resolves the symbolic remote HEAD. `--update REV` accepts a branch, tag
or full SHA. Both stop before classification on identical content. Omit both
`--update` and `--check` to reclassify the pinned sources with a changed compiler.
Use a dedicated cache per concurrent checkout. The default is
`.upstream-cache/kotlin`, overridden by `KOTLIN_UPSTREAM_CACHE` or `--cache`.
`--no-fetch` needs a materialized, byte-exact checkout of the selected SHA and
the pinned Git tree when the old manifest lacks checksums.

For a real update, build the compiler and zgc first. The importer verifies every
selected blob and stages the pin, exclusions, native passes, manifest and generated
report beside the current directory. A single directory exchange on macOS or Linux
publishes the result. An incomplete run, timeout, infrastructure failure or lost
unchanged pass leaves the previous baseline intact. The manual `--accept-lost`
override is never used by CI. A normal run without `--mode` classifies epoch.
`report.py` rebuilds the native roadmap from the manifest.

## Target runs

```sh
mise exec -- compiler/build.sh
native/gc/ensure_pkg.sh
(cd native/gc/zig && zig build gc-libs)
(cd compiler/runtime/arc && zig build)
bin/zkotlinc --gc-libs-only --target=js
bin/zkotlinc --gc-libs-only --target=wasm
for mode in epoch perceus incremental compact rc arc jvm js wasm dotnet; do
    case "$mode" in
        jvm|js|wasm|dotnet) flags=() ;;
        *) flags=(--leak-check) ;;
    esac
    python3 compiler/tests/upstream/import.py --mode "$mode" --jobs 4 --timeout 120 \
        --results compiler/build/matrix "${flags[@]}"
done
```

`--mode` produces a report without publishing a baseline. The JSON files include
per-test verdicts, diagnostics, compiler revision and binary digest. A `.partial`
file records completed attempts during a run. Use `run.py --mode MODE [paths...]`
for a focused run. With no paths it runs only the kept native passes. JVM artifacts
launch Java with the compiler's JDK options. JS uses Node, Wasm uses the project's
Node WASI driver, and CLR validates the managed PE and executes it with dotnet.
ARC is always selected alone. A leak report does not imply a cycle collector in ARC.

The inventory covers codegen box, boxInline, boxSpec, boxJvm, boxModernJdk,
boxWasmJsInterop and boxWasmWasi, JS translator box, native.tests and backend.native
tests. Native build-system, interop and debugger suites remain outside this
single-file harness. Their files are still inventoried. Path lists identify backend
families. Explicit target directives take precedence over stale individual hints.
Wasm-JS and WASI differ. CLR runs portable cases only. Missing oracles, malformed
directives and unavailable multi-file harnesses carry reasons. Compilation alone
cannot earn PASS. A box driver must print exactly `OK` and a newline unless the exact
source digest has a longer [reference stdout](../../../docs/upstream-compatibility.md#measurements).
A main program must match its sibling .out byte for byte. Both require exit zero.
Temporary drivers and upstream test macros never change the stored fixture.

The [workflow source](../../../ci/cue/upstream.cue) schedules a daily check at
04:17 UTC and allows manual checks on main. Changes start one compiler build and
read-only Linux x64 jobs for both revisions of each mode. The publisher rebuilds
from official blobs and validates matching verdict maps. Only the push step has
the PR token in its environment. It fast-forwards a dedicated bot branch or
refuses unrelated work. After a merge commit the next change starts again from main.
After a squash or rebase merge delete the `sync/kotlin-tests` branch first. The PR
lists every added and removed exclusion and links the run's full per-test artifacts.
Other host acceptance remains in the compiler workflow.

See [the compatibility record](../../../docs/upstream-compatibility.md),
[LICENSE](LICENSE) and [NOTICE](NOTICE).
