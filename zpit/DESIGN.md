---
title: "zpit: mutation testing on ZKotlin LLVM IR"
tags:
  - zkotlin
  - spec
---

# zpit: mutation testing on ZKotlin LLVM IR

zpit is to the ZKotlin compiler what PIT is to JVM bytecode. It mutates the LLVM IR that `zkotlinc` emits,
not the Kotlin sources. Each mutant is relinked and run, and zpit checks whether the tests notice.
It answers two questions:
- Which compiled behaviour is not pinned down by the golden tests (survivors = coverage gaps)?
- Do the tests observe the code the compiler actually generates?

Constraints: Zig 0.17 std only (pinned in `zpit/mise.toml`) plus the LLVM tools the repo already pins via mise (`llvm-as`, `lli`, `opt`, `clang`).
zpit works on temporary copies only; sources and input `.ll` files are never modified.

## Pipeline

```
zkotlinc --emit-llvm --no-opt  ──>  X.ll  (+ baseline run, must equal tests/X.out)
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
        │  optional `--post-opt`: run `opt -S -passes default<O1>` first, then enumerate
        ▼
harness: lli (standalone IR)  |  clang IR + runtime.c + gc/<name>/gc.c (ZKotlin module)
        │                                   runtime.c and gc.c are compiled to .o once per analyze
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
compiler's own output, not at an `opt` rewrite. A light link keeps relinking cheap.
`--post-opt` runs LLVM `opt` with `default<O1>` on the input first, so the sites are those that remain
in a lightly optimized module (what a linked binary more closely resembles). `--timeout` still applies
to the runs, not to `opt`.

## Operators

| Operator | Status | Edit |
|---|---|---|
| `icmp-flip` | done | `icmp P` → negated predicate (eq↔ne, slt↔sge, sgt↔sle, ult↔uge, ugt↔ule) |
| `arith-swap` | done | integer `add` ↔ `sub`; drops `nuw`/`nsw` so the mutant does not become poison |
| `const-step` | done | every decimal integer immediate `C` → `C+1` and `C-1` (skips floats, `0x` hex, types, `align N`, metadata ids) |
| `remove-store` | done | delete a `store`, except vtable stores (`@vt.`), the `i64` refcount init after `rt_alloc`, and stores in GC/refcount functions (`rt_*`, `rel*`, `free.*`, `trav.*`) |
| `remove-call` | done | delete a `void` call, skipping `rt_*`, `rel*`, `free.*`, `trav.*`, and `llvm.*` intrinsics; assigned (valued) calls are left alone |
| `br-swap`, `select-swap` | done | swap the two targets of a conditional `br`, or the two arms of a `select` |
| `negate` | done | insert `%zpit.neg.<line>_<start> = sub TY 0, %v` immediately before the instruction and replace that use; integer types with width ≥ 2 only (`sub i1 0, %c` is the identity). Phi incoming values are skipped: inserting before a `phi` is illegal SSA. |

Operators are `zpit.Operator{ name, collect: fn(a, FindCtx, *list) }` values (`icmp_flip`, `arith_swap`, `const_step`, `remove_store`, `remove_call`, `br_swap`, `select_swap`, `negate`; `all_operators`); a caller can pass its own.
Each mutant is one textual edit identified by (operator, line, start, end, original, replacement), plus an optional
`insert_before` string that `apply` writes on a new line immediately above the edited instruction (`negate` uses this
for the `sub` temporary). The `.ll` text format plus `llvm-as` verification is enough for the current operators.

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
`zkotlinc --emit-llvm` and `zkotlinc -S` emit line-tables-only debug info (`DICompileUnit` with
`emissionKind: LineTablesOnly`, one `DISubprogram` per user-facing function, `!dbg` on instructions
that have a source line). Ordinary compiles (no `--emit-llvm` / `-S`) stay unchanged, so existing
golden, wasm-size, and in-process `compileToIr` tests are not affected. Metadata ids start at 100 so
they do not collide with prelude TBAA and `!prof` ids (0..97).

## Reporting

- Text: summary line, then every non-caught mutant.
- JSON (`--json`): input, baseline, counts, score, and a per-mutant record
  (id, op, line, function, original, replacement, loc, status, detail).

## Multi-test suites

`--suite`, or more than one input `.ll`, runs `analyzeSuite`. Mutants of the same
(operator, function, original, replacement, insert_before) that appear in several tests are one
mutant: they are killed by the first test that notices them (PIT-style). Tests that have already
killed a mutant of that function are tried first. The result `detail` names the killing test.

## Timeouts and parallelism

- Per-run timeout (`--timeout`, default 10 s). Pick a few times the baseline runtime.
- `--jobs N` runs mutants on N threads (one arena per thread); each mutant has its own temp dir under `/tmp`. Default 1, because GC
  benchmarks share the machine and parallel runs distort their timings.

## Layout

- `src/zpit.zig`: library (operators, enumeration, reachability, verify, harnesses, analyze, analyzeSuite, reports).
- `src/main.zig`: CLI; `build.zig`: `zig build` (-> `zig-out/bin/zpit`), `zig build test`.
- `run_kt.sh`: one golden test end to end (`compiler/tests/X.kt` → `.ll` → zpit with the link harness).
- `ci.sh`: pinned-fixture score gate used by `.github/workflows/zpit.yml`.
- `tests/zpit_test.zig`, `tests/fixtures/*.ll`: operator unit tests, enumeration tests, and runner
  classification on hand-written IR (valid and invalid).

## CLI notes

- `--ops` defaults to every implemented operator, including `negate`.
- `--post-opt` mutates after `opt -S -passes default<O1>` (override the `opt` binary with `$ZPIT_OPT`).
- `--score-min N` exits 1 when the score is below N, or when there is no score (no valid mutants).
- The link harness precompiles `runtime.c` and `gc.c` to objects once per `analyze` / `analyzeSuite` and only
  recompiles the mutant module on each relink.
