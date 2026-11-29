# zpit: mutation testing on ZKotlin LLVM IR

zpit is to the ZKotlin compiler what PIT is to JVM bytecode. It mutates the LLVM IR that `newkotlinc` emits,
not the Kotlin sources. Each mutant is relinked and run, and zpit checks whether the tests notice.
It answers two questions:
- Which compiled behaviour is not pinned down by the golden tests (survivors = coverage gaps)?
- Do the tests observe the code the compiler actually generates?

Constraints: Zig 0.17 std only (pinned in `zpit/mise.toml`) plus the LLVM tools the repo already pins via mise (`llvm-as`, `lli`, `opt`, `clang`).
zpit works on temporary copies only; sources and input `.ll` files are never modified.

## Pipeline

```
newkotlinc --emit-llvm --no-opt  ──>  X.ll  (+ baseline run, must equal tests/X.out)
        │
        ▼
llvm-as (verify input)  ── invalid ──> reject (exit 2, "invalid input IR")
        │
        ▼
enumerate sites (operators × instructions in reachable functions)
        │
        ▼  per mutant, in its own temp dir
copy IR, apply one textual edit ─> llvm-as verify ── fails ──> INVALID
        │
        ▼
harness: lli (standalone IR)  |  clang IR + runtime.c + gc/<name>/gc.c (ZKotlin module)
        │                                   └─ link fails ──> INVALID
        ▼
run with timeout, compare (stdout, exit code) to the unmutated baseline
        ├─ differs ──> CAUGHT
        ├─ same    ──> SURVIVED
        └─ timeout ──> TIMEOUT (counted as detected, as in PIT)
```

Score = (caught + timeout) / (caught + survived + timeout). Invalid mutants are excluded from the score
and are never reported as caught.

Why `--no-opt` and `-O1` for the link: mutate the IR the frontend wrote. Then a survivor points at the
compiler's own output, not at an `opt` rewrite. A light link keeps relinking cheap. A later mode can
mutate post-`opt` IR to model what really ships.

## Operators

| Operator | Status | Edit |
|---|---|---|
| `icmp-flip` | done | `icmp P` → negated predicate (eq↔ne, slt↔sge, sgt↔sle, ult↔uge, ugt↔ule) |
| `arith-swap` | done | integer `add` ↔ `sub`; drops `nuw`/`nsw` so the mutant does not become poison |
| `const-step` | done | every decimal integer immediate `C` → `C+1` and `C-1` (skips floats, `0x` hex, types, `align N`, metadata ids) |
| `remove-store` | done | delete a `store`, except vtable stores (`@vt.`), the `i64` refcount init after `rt_alloc`, and stores in GC/refcount functions (`rt_*`, `rel*`, `free.*`, `trav.*`) |
| `remove-call` | done | delete a `void` call, skipping `rt_*`, `rel*`, `free.*`, `trav.*`, and `llvm.*` intrinsics; assigned (valued) calls are left alone |
| `br-swap`, `select-swap` | done | swap the two targets of a conditional `br`, or the two arms of a `select` |
| `negate` | planned | insert `sub 0, %v` before a use (needs an SSA rewrite, not a single-span edit) |

Operators are `zpit.Operator{ name, collect: fn(a, FindCtx, *list) }` values (`icmp_flip`, `arith_swap`, `const_step`, `remove_store`, `remove_call`, `br_swap`, `select_swap`; `all_operators`); a caller can pass its own.
Each mutant is one textual edit identified by (operator, line, start, end, original, replacement). The `.ll` text format is
stable enough that a textual edit plus `llvm-as` verification is enough. Operators that need SSA
rewrites (`negate`, remove-with-uses) will use a small `opt` pass plugin or a minimal IR model later.

## Filtering

- Default: only functions reachable from `@main` are mutated. Edges are every textual `@ref` from a
  reachable body or from a global (vtables) that one references. Without this, the stdlib prelude that
  every module carries produces about 90 meaningless survivors on a 10-line test.
- `--skip-functions PATTERNS`: comma-separated, `^x` prefix, `x$` suffix, `^x$` exact, else substring
  (std has no regex), e.g. `^rt_,^rel,^free.,^trav.` to leave refcount/GC glue alone.
  Those mutants mostly cause leaks or crashes, which are a different signal.
- `--all-functions` turns reachability off.

## Mapping back to Kotlin

Every mutant records its IR line and enclosing function (`k.<name>` = user code, `m.`/`k.ext$` = prelude).
If the IR carries `!dbg !N` and `!N = !DILocation(line: L, ...)`, the mutant gets `loc = "line L"`.
newkotlinc does not emit debug info yet; adding it is a next step. Until then, the function name is the link.

## Reporting

- Text: summary line, then every non-caught mutant.
- JSON (`--json`): input, baseline, counts, score, and a per-mutant record
  (id, op, line, function, original, replacement, loc, status, detail).

## Timeouts and parallelism

- Per-run timeout (`--timeout`, default 10 s). Pick a few times the baseline runtime.
- `--jobs N` runs mutants on N threads (one arena per thread); each mutant has its own temp dir under `$TMPDIR`. Default 1, because GC
  benchmarks share the machine and parallel runs distort their timings.

## Layout

- `src/zpit.zig`: library (operators, enumeration, reachability, verify, harnesses, analyze, reports).
- `src/main.zig`: CLI; `build.zig`: `zig build` (-> `zig-out/bin/zpit`), `zig build test`.
- `run_kt.sh`: one golden test end to end (`compiler/tests/X.kt` → `.ll` → zpit with the link harness).
- `tests/zpit_test.zig`, `tests/fixtures/*.ll`: operator unit tests, enumeration tests, and runner
  classification on hand-written IR (valid and invalid).

## Next steps

1. `negate` (SSA insert of `sub 0, %v` before a use).
2. A multi-test runner: the mutants of a shared function are killed by any golden test that reaches it.
   Run tests per mutant until the first kill, like PIT's test prioritisation.
3. Emit `!DILocation` from newkotlinc for Kotlin line mapping (zpit already records `loc` when `!dbg` is present).
4. Optional post-`opt` mode; a cache of the baseline object for the runtime/GC so a relink only compiles the module.
5. A CI job on a handful of tests, with a score threshold.
