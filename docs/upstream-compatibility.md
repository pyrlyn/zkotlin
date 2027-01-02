---
title: Upstream Kotlin compatibility
tags: [zkotlin, reference]
---

# Upstream Kotlin compatibility

## Inventory on 2026-12-30

The compiler baseline is [main at 9301c3724d89fd3421afcead6beb35d21ffe1e04](https://github.com/pyrlyn/zkotlin/commit/9301c3724d89fd3421afcead6beb35d21ffe1e04).
The [official remote](https://github.com/JetBrains/kotlin) advertised
`refs/heads/master` at `c923a1cf14b0f1b3997a5b88ad282e00548a7b86`.
The pinned commit is `cd1cb3ff26c4d9a9a7d0f9fdab22e248ed0e56ba`.
Both scoped inventories had 17,943 regular files including three license files,
15,888 Kotlin sources and 14,644 candidates before target and harness selection.
There were zero additions, changes, moves or removals. The pin, manifest and
checked-in Kotlin fixtures stayed unchanged. The [committed report](../compiler/tests/upstream/report.md)
describes the earlier import.

The [daily workflow](../.github/workflows/upstream.yml) comes from
[upstream.cue](../ci/cue/upstream.cue) and pyrlyn/ci `1af53432fe4b48be963f5a2858eaf91ebc108cbf`.
The local no-change check produced no job outputs. A temporary Git remote and
simulated GitHub CLI responses exercised PR creation, a fast-forward update and a
repeat run. Live scheduled execution and repository permission to create PRs with
the Actions token are unverified.

## Compiler builds

All runs below use the pinned Kotlin sources on macOS 27.0.1 (26A434), arm64.
The verification build applies the four independent diffs below to main in a
scratch worktree. It has no separate commit. Each PR contains its focused
red/green commands and a new golden verified against Kotlin/Native 2.4.21.

| Change | Commit | Observed difference |
|---|---|---|
| [#345](https://github.com/pyrlyn/zkotlin/pull/345) | `fb6edba4f3f259bd3904ae502e9e30c4d1a99a74` | Lexical binding of lifted local functions eliminates duplicate LLVM definitions and incorrect CLR dispatch. |
| [#346](https://github.com/pyrlyn/zkotlin/pull/346) | `43efc433c67f575f1162bb3b68ef27c3781ace1d` | Structural equality through Any fixes ten generic value-class cases. |
| [#347](https://github.com/pyrlyn/zkotlin/pull/347) | `d4f7d08e89086d4b97d45450e2f6f097e26064b8` | A null map key no longer reaches the specialized hash payload load. Native and JVM recover. JS and Wasm already passed. CLR still rejects ptrtoint. |
| [#348](https://github.com/pyrlyn/zkotlin/pull/348) | `32c0c9d18d28f8f22d477ba036b604eaccb9feb8` | Preserving quoted literal names fixes invalid pointer comparisons in boxSpec. |

Compiler executable SHA-256 values for these local builds are
`c03058fa5cea4627413b34ee9eb27766f4ad4f5c8358b1740dfbbe796b0cc56a` (main)
and `137bcfdc33c6d0c1c39f976c5f3fe9a7b200287be37272fc0a3495b9ff314f26` (verification).
Local paths and build flags can affect binary hashes.

The toolchain used mise 2026.12.15, Python 3.12.15 (system Python 3.14.7),
Zig 0.17.1, zgc `2093b2ef79b09a7bb5e6e4bd41247602877233d8`,
Apple clang 21.0.0, mise LLVM tools 21.1.8 and 23.1.4, Homebrew LLVM 23.1.5
available to JS, Temurin JDK 21.0.13.1, Node 26.7.0, .NET SDK 10.0.405
and Microsoft.NETCore.App 10.0.16. The LLVM selectors in mise.toml are 21 and latest.

## Measurements

The first fresh epoch run found 60 output or runtime failures and two compiler
failures. The original 56 failing paths were still present. The six additional
cases came from boxSpec at the same pin. Rechecking a space-separated
IGNORE_BACKEND moved one case from N/A to UNSUPPORTED.

Two of the 60 stdout differences also occurred with Kotlin/Native. The test itself
prints a list in `controlStructures/kt513.kt` and a signed byte in
`signExtension/negativeByteAndShort.kt`. The runner now checks the entire
reference stream for each exact source digest. It requires a zero exit code.
Both builds were retested with these expectations. Neither correction counts as
a compiler fix.

### Full inventory

The following counts come from target selection over all 14,644 paths.
Eligible includes cases that the compiler may reject. The five collectors and
ARC share the native selection. Only epoch has a complete pair of full-suite
measurements in this record.

| Target | Eligible | SKIPPED_TARGET | N/A |
|---|---:|---:|---:|
| Native | 5,774 | 5,882 | 2,988 |
| JVM | 6,989 | 2,433 | 5,222 |
| JS | 6,642 | 4,757 | 3,245 |
| Wasm | 5,816 | 6,001 | 2,827 |
| CLR | 5,755 | 6,127 | 2,762 |

| Target and build | PASS | UNSUPPORTED | MISCOMPILE | COMPILER_CRASH | LEAK | SKIPPED_TARGET | N/A | TIMEOUT | INFRA |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| epoch main | 4,292 | 1,422 | 58 | 2 | 0 | 5,882 | 2,988 | 0 | 0 |
| epoch verification | 4,307 | 1,420 | 47 | 0 | 0 | 5,882 | 2,988 | 0 | 0 |
| JS main | 4,765 | 1,787 | 86 | 4 | 0 | 4,757 | 3,245 | 0 | 0 |
| Wasm main | 4,301 | 1,450 | 56 | 9 | 0 | 6,001 | 2,827 | 0 | 0 |

The paired epoch results contain exactly 15 changed verdicts. Eleven
miscompiles, two compiler crashes and two unsupported tests became passes.
All 4,292 main passes were retained, including all 4,155 historical passes.
The two additional gains were boolean literal tests 2.2 and 2.23. Each
changed from UNSUPPORTED to PASS on the standalone #348 build in every mode.

The JS main row covers the whole selection, including JS translator cases.
JS and Wasm have no native leak instrumentation. Full before/after results for the
other nine configurations remain open. The figures below cover the matched sample only.

The first verification run exposed a lost pass in
`overloadedLocalFunWithoutClosure.kt`. Revision `ec1d7d3d` treated different
arities in one block as shadowing. The follow-up in #345 keeps the overload set
together. Both that case and `nameClashAcrossDifferentContainers.kt` passed in
all ten configurations with the revised standalone fix.

### Same 62 paths on both compiler builds

Each cell shows main → verification. These are matched regressions, selected
from the first epoch run. The runner applies suite and target directives before
scoring each row. The counts do not estimate whole-suite compatibility.
Native and ARC execution used leak checks. Managed and web targets have no
native leak instrumentation. No mode lost a pass in this sample.

| Mode | PASS | UNSUPPORTED | MISCOMPILE | COMPILER_CRASH | LEAK | SKIPPED_TARGET | N/A | TIMEOUT | INFRA |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| epoch | 2→15 | 0→0 | 58→47 | 2→0 | 0→0 | 0→0 | 0→0 | 0→0 | 0→0 |
| perceus | 2→15 | 0→0 | 58→47 | 2→0 | 0→0 | 0→0 | 0→0 | 0→0 | 0→0 |
| incremental | 2→15 | 0→0 | 58→47 | 2→0 | 0→0 | 0→0 | 0→0 | 0→0 | 0→0 |
| compact | 2→15 | 0→0 | 58→47 | 2→0 | 0→0 | 0→0 | 0→0 | 0→0 | 0→0 |
| rc | 2→15 | 0→0 | 58→47 | 2→0 | 0→0 | 0→0 | 0→0 | 0→0 | 0→0 |
| arc | 2→15 | 0→0 | 58→47 | 2→0 | 0→0 | 0→0 | 0→0 | 0→0 | 0→0 |
| jvm | 2→15 | 0→0 | 51→40 | 2→0 | 0→0 | 7→7 | 0→0 | 0→0 | 0→0 |
| js | 2→14 | 0→0 | 47→37 | 2→0 | 0→0 | 11→11 | 0→0 | 0→0 | 0→0 |
| wasm | 3→15 | 0→0 | 48→38 | 2→0 | 0→0 | 9→9 | 0→0 | 0→0 | 0→0 |
| dotnet | 1→13 | 9→8 | 46→35 | 0→0 | 0→0 | 6→6 | 0→0 | 0→0 | 0→0 |

### Additional JS failure investigation

The full JS run exposed two more compiler crashes in
`js/js.translator/testData/box/jsModule/importCountCommonJS.kt` and
`importCountUmd.kt`. Renaming the overloads lost the external symbol binding,
so the backend tried to emit a function with no body. The independent
[#349](https://github.com/pyrlyn/zkotlin/pull/349) build at
`b5725e0b60cf8439b52190663f9a429b69a17227` now rejects the overload group
with an explicit diagnostic. Both cases remain UNSUPPORTED. This patch is
outside the four-diff verification build. Retesting the 90 JS miscompiles and
crashes with #349 alone left 86 miscompiles and the two crashes covered by
#345 and #348. Only the two module cases changed. Its negative test checks exit 1.
Three linked FFI programs and four overload goldens also passed with leak checks.

### Wasm imports and ARC behavior

Seven Wasm failures reached wasm-ld with undefined external symbols after the
frontend dropped `@JsFun`. The other two were the invalid LLVM cases covered
by #345 and #348. In an independent [#351](https://github.com/pyrlyn/zkotlin/pull/351)
build at `cc66938b210a2097f99fe52b9114e385ee2554a8`, all seven imports are
diagnosed as UNSUPPORTED before linking. Of 111 selected cases the remaining
104 kept their verdicts. The selection was the union of Wasm compiler failures,
miscompiles and eligible boxWasmJsInterop paths. This change does not provide
a JavaScript host for WASI.

In the partial ARC upstream run, the first 17 leak reports replayed on the
four-diff verification build. All 17 had a compile-time reference-cycle
warning on main. Examples include `World.items` retaining an inner Item and
`Example2.obj` retaining its peer. They remain LEAK in the upstream counts.
They are separate from the intentional cycle fixtures in the ARC runtime
suite. Later upstream reports still need investigation.

## Remaining epoch failures

These are investigation groups by observed behavior. Several still need reduced
reproducers to establish the precise lowering or runtime defect.

| Count | Next investigation |
|---:|---|
| 3 | Generated programs receive SIGSEGV in valueClassLocalReferenceSharedBox, initializers7 and kt52970. Inspect shared captures and recursive initialization first. |
| 5 | Companion initialization order and eager initialization of extension receivers. |
| 6 | Erased generic casts and four Native ClassCastException message mismatches. |
| 7 | Three kt84727 null-unboxing cases and four nullable value-class return bridges. |
| 4 | NaN equality, sign bits, inline generic equality and smart-cast when comparisons. |
| 5 | Three mutable CharSequence iteration cases, forUserType and listsCME. |
| 2 | Callable reference equality and closure hash codes. |
| 2 | Surrogate handling and string results in kt13213a. |
| 4 | Nullable Unit, return-type coercion and nullable suspend conversion. |
| 4 | Indexed increment side effects, safe-call dispatch, implicit receivers and varargs. |
| 5 | Two boxSpec real literals produce null and three type-check expressions produce NOK. |

The largest UNSUPPORTED groups on main by first diagnostic were interfaces (133),
strings and templates (104), type inference and mismatches (93), generics (80)
and lambdas or function references (63). Inspect concrete diagnostics before
treating a group as one feature. The experimental CLR backend also rejected three
`i32 undef` operands, two `ptrtoint` uses, two `@rt_unit_rel` global addresses
and one unapproved `rt_double_hash` call on the matched verification run.

## Reproduction

Run the inventory and harness commands from the sync checkout. Use a separate
clean checkout at the base SHA for the first build. For the second build, apply
the four PR diffs in order to a second clean checkout of the same base. Have the
four commits available locally. The verification tree is for testing only.

```sh
base=9301c3724d89fd3421afcead6beb35d21ffe1e04
for rev in fb6edba4f3f259bd3904ae502e9e30c4d1a99a74 43efc433c67f575f1162bb3b68ef27c3781ace1d \
           d4f7d08e89086d4b97d45450e2f6f097e26064b8 32c0c9d18d28f8f22d477ba036b604eaccb9feb8
do
    git diff "$base" "$rev" | git apply
done
```

Build in each compiler checkout.

```sh
mise exec -- compiler/build.sh
compiler/build/zkotlinc.kexe --help
native/gc/ensure_pkg.sh
(cd native/gc/zig && mise exec -- zig build gc-libs -j3)
```

In the harness checkout, follow the [target setup](../compiler/tests/upstream/README.md#target-runs)
for the runtime libraries. Set MAIN and VERIFY to absolute paths of the two
compiler executables. The first mode run below materializes the cache from Git.
Use separate caches for simultaneous fetches. A verified checkout can be
shared read-only with `--no-fetch`.

```sh
u=compiler/tests/upstream
export KOTLIN_UPSTREAM_CACHE="$PWD/.upstream-cache/old"
git ls-remote --symref https://github.com/JetBrains/kotlin.git HEAD
mise exec -- python3 "$u/test_sync.py"
mise exec -- python3 "$u/import.py" --check --update c923a1cf14b0f1b3997a5b88ad282e00548a7b86
mise exec -- python3 "$u/import.py" --mode epoch --nkc "$MAIN" --jobs 4 --leak-check \
    --results compiler/build/full-before
mise exec -- python3 "$u/import.py" --mode epoch --no-fetch --nkc "$VERIFY" --jobs 5 \
    --leak-check --timeout 120 --results compiler/build/full-revised
mise exec -- python3 "$u/import.py" --mode js --no-fetch --nkc "$MAIN" --jobs 1 \
    --timeout 120 --results compiler/build/full-before
mise exec -- python3 "$u/import.py" --mode wasm --no-fetch --nkc "$MAIN" --jobs 1 \
    --timeout 120 --results compiler/build/full-before
```

For JS and Wasm the local runs resumed from completed main attempts. The
continuation rechecked target eligibility and replayed the changed directive and
reference-output cases. The commands above reproduce the runs from scratch.

Reproduce the matched selection with the same single-test runner. The initial
sample includes the two stdout checks even though both now pass. The local
measurements used one worker per mode, up to five modes at once. They used a
90 second timeout for the first 56 historical cases, then 120 seconds for the
additional six and the verification runs.

```sh
mise exec -- python3 - "$MAIN" "$VERIFY" <<'PY'
import collections, importlib, json, os, sys
from pathlib import Path
sys.path.insert(0, "compiler/tests/upstream")
imp = importlib.import_module("import")
cache = os.environ["KOTLIN_UPSTREAM_CACHE"]
items, _ = imp.selection(cache, imp.inventory(cache, imp.PINNED_COMMIT, verify=True))
base = json.loads(Path("compiler/build/full-before/epoch.json").read_bytes())["tests"]
keys = {k for k, row in base.items() if row["status"] in imp.BUGS}
keys.update(("box/box/controlStructures/kt513.kt",
             "native/native.tests/codegen/signExtension/negativeByteAndShort.kt"))
assert len(keys) == 62
tasks = [(k, *items[k][1:]) for k in sorted(keys)]
for mode in imp.R.MODES:
    for nkc in sys.argv[1:]:
        results = imp.R.run_many(tasks, nkc, 1, 120, None, config=mode,
                                 leak=mode in (*imp.R.GC, "arc"))
        print(mode, nkc, collections.Counter(r["status"] for r in results.values()))
PY
```

To reproduce the two reference streams, set KN to the 2.4.21
`kotlinc-native` executable.

```sh
printf 'fun main() { println(box()) }\n' > compiler/build/Driver.kt
for src in compiler/testData/codegen/box/controlStructures/kt513.kt \
           native/native.tests/testData/codegen/signExtension/negativeByteAndShort.kt
do
    "$KN" "$KOTLIN_UPSTREAM_CACHE/$src" compiler/build/Driver.kt -o compiler/build/reference
    compiler/build/reference.kexe
done
```

## Regression coverage

The following commands use the main build and the mise environment. Keep the
published CLR artifacts for the x64 execution.

```sh
export ARC_JOBS=3 JOBS=2
compiler/test.sh
compiler/tests/runtime/run.sh
compiler/tests/ffi/compare.sh
compiler/tests/arc/run.sh
compiler/tests/dotnet/run.sh
python3 compiler/tests/dotnet/matrix.py --publish "$PWD/compiler/build/managed"
RUNNER_TEMP="$PWD/compiler/build" bash compiler/tests/dotnet/osx-x64.sh "$PWD/compiler/build/managed"
compiler/tests/wasm/run.sh
compiler/tests/wasm/size.sh
compiler/tests/wasm/perf.sh
bash ci/cue/gen.sh
bash ci/cue/gen.sh check
printf 'self-hosted-runner:\n  labels: [ubuntu-26.04]\n' > compiler/build/actionlint.yaml
actionlint -config-file compiler/build/actionlint.yaml .github/workflows/upstream.yml
python3 scripts/test_docs.py
```

- Main's `compiler/test.sh` exited zero and printed ALL PASSED. There were
  16 benchmark checksum comparisons each on native and JVM. Its 15 explicit
  skips were two C-only region checks on Zig, two deferred-RC epoch unit
  configurations and 11 cycle checks in rc. The separate #346 compiler/test.sh
  also exited zero. Other PR heads still need complete regression results. The intermediate #345 binary failed the new overload
  regression in the ARC sweep. The revised binary passed that case with ARC,
  including a clean leak report.
- C runtime completed 3,228,722 checks. Java runtime passed. FFI comparison passed
  50 checks. Native and JVM golden and benchmark comparisons ran with actual
  executables. The JS checks used Node.
- Standalone ARC passed runtime, ABI, ownership, weak-reference, unwind, ASan,
  TSan and leak checks. It reported 539 clean and 17 documented cycles in 556
  cases. No cycle collector was enabled.
- Wasm had 481 passes, one XPASS (`coroutine_cps_core`) and zero failures.
  All 14 size and seven performance checks passed.
- CLR smoke and rejection checks passed. On osx-arm64 there were 36 passes and
  two expected unsupported probes (native and custom). Under Rosetta, osx-x64
  executed 36 published cases successfully. Linux x64, Linux arm64 and Windows
  x64 execution still require matching runners.
- The CUE 0.18.0 generation check passed. Local actionlint 1.7.12 needed the
  repository runner label registered explicitly. This did not change the workflow.
