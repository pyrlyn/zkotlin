#!/usr/bin/env python3
"""Import upstream Kotlin tests into compiler/tests/upstream/ (Python stdlib + git).

1. Sparse, blobless, shallow fetch of JetBrains/kotlin at PINNED_COMMIT into a cache dir. With --update [REV] the pin
   moves first: to the head of master, or to the given commit, branch or tag.
2. Select candidate tests from SOURCES, skipping JVM-/JS-/Wasm-only tests listed in exclude-{jvm,js,wasm}.txt (path-based;
   not copied, not counted). JS/Wasm/Native tests stay candidates.
3. Run every candidate VERBATIM on ZKotlin compiler (run.py) and copy only PASSING tests, byte-for-byte,
   into box/ and native/ (relative upstream paths preserved; golden .out files copied alongside).
   Tests are never modified: a test that would need changes to pass is not a pass.
4. Compare with the previous manifest.json. A kept test whose source did not change and that no longer passes is a
   regression of the compiler: the script lists it, changes nothing in the tree and exits with 1 (--accept-lost
   overrides). Tests that upstream changed, moved, removed or added are reported apart from those.
5. Write manifest.json (commit, every candidate with status/category/detail) and report.md. --update also writes the new
   pin into this file and brings exclude-{jvm,js,wasm}.txt up to date.

Usage: import.py [--update [REV]] [--summary FILE] [--accept-lost] [--cache DIR] [--nkc PATH] [--jobs N] [--timeout S]
                 [--cflags F] [--no-fetch]
Typical update, with a compiler built from main:
  python3 compiler/tests/upstream/import.py --update --summary /tmp/upstream-update.md
Default cache: $KOTLIN_UPSTREAM_CACHE or <repo>/.upstream-cache/kotlin (git-ignored)
"""
import argparse, json, os, re, shutil, subprocess, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import run as R

PINNED_COMMIT = "19c36e179da4ff601be5043468aefb63dcb1f201"   # JetBrains/kotlin master, 2026-10-28
URL = "https://github.com/JetBrains/kotlin"
HERE = os.path.dirname(os.path.abspath(__file__))
# (upstream dir, tree prefix, exclude subdir regex)
SOURCES = [
    ("compiler/testData/codegen/box", "box/box", None),
    ("compiler/testData/codegen/boxInline", "box/boxInline", None),
    ("native/native.tests/testData", "native/native.tests",
     r"^(CExport|CInterop|ObjCExport|framework|interop|lldb|klib|caches|echoServer|compilerOutput|"
     r"oneStageCompilation|programName|scripts|testRunner|infrastructure|codegen/cinterop|codegen/fileCheck)(/|$)"),
    ("kotlin-native/backend.native/tests", "native/backend.native", None),
]

def sh(*cmd, cwd=None):
    subprocess.run(cmd, cwd=cwd, check=True)

def resolve(rev):
    """Full commit hash of a commit, branch or tag of the upstream repository."""
    if re.fullmatch(r"[0-9a-f]{40}", rev):
        return rev
    refs = [l.split("\t") for l in subprocess.run(["git", "ls-remote", URL, rev, rev + "^{}"], check=True, capture_output=True,
                                                  text=True).stdout.splitlines()]
    by_name = {name: commit for commit, name in refs}
    # An annotated tag resolves to the commit it points at (`^{}`).
    for name in (f"refs/tags/{rev}^{{}}", f"refs/tags/{rev}", f"refs/heads/{rev}", rev):
        if name in by_name:
            return by_name[name]
    sys.exit(f"{URL} has no branch or tag '{rev}' (an abbreviated commit cannot be looked up: give all 40 digits)")

def write_pin(commit, cache):
    """Moves PINNED_COMMIT in this file. compiler/tests/reference/fetch.py reads the same line."""
    date = subprocess.run(["git", "show", "-s", "--format=%cs", commit], cwd=cache, check=True, capture_output=True, text=True).stdout.strip()
    path = os.path.abspath(__file__)
    src = open(path, encoding="utf-8").read()
    new, n = re.subn(r'^PINNED_COMMIT = ".*$', f'PINNED_COMMIT = "{commit}"   # JetBrains/kotlin, {date}', src, count=1, flags=re.M)
    assert n == 1, "no PINNED_COMMIT line"
    open(path, "w", encoding="utf-8").write(new)

def fetch(cache, commit):
    if not os.path.isdir(os.path.join(cache, ".git")):
        os.makedirs(cache, exist_ok=True)
        sh("git", "init", "-q", cwd=cache)
        sh("git", "remote", "add", "origin", URL, cwd=cache)
    head = subprocess.run(["git", "rev-parse", "HEAD"], cwd=cache, capture_output=True, text=True).stdout.strip()
    sh("git", "sparse-checkout", "set", *[s for s, _, _ in SOURCES], cwd=cache)
    if head != commit:
        sh("git", "fetch", "-q", "--depth", "1", "--filter=blob:none", "origin", commit, cwd=cache)
        sh("git", "checkout", "-q", "--detach", commit, cwd=cache)
    sh("git", "sparse-checkout", "reapply", cwd=cache)

def candidates(cache):
    for src, prefix, excl in SOURCES:
        root = os.path.join(cache, src)
        if not os.path.isdir(root):
            continue
        ex = re.compile(excl) if excl else None
        for dp, _, fs in os.walk(root):
            rel_dir = os.path.relpath(dp, root)
            if ex and ex.match(rel_dir.replace(os.sep, "/")):
                continue
            for f in sorted(fs):
                if f.endswith(".kt"):
                    rel = os.path.normpath(os.path.join(rel_dir, f))
                    yield os.path.join(root, rel), os.path.join(prefix, rel), os.path.join(src, rel)

EXCLUDE_LISTS = ("jvm", "js", "wasm")  # exclude-<backend>.txt: tests only for other backends

def load_exclude(backend):
    """exclude-<backend>.txt: <backend>-only tests, one upstream path per line (a directory ending in '/' or a file)."""
    lines = open(os.path.join(HERE, f"exclude-{backend}.txt")).read().splitlines()
    return [l.strip() for l in lines if l.strip() and not l.lstrip().startswith("#")]

def excluded(uprel, excl):
    return any(uprel.startswith(e) if e.endswith("/") else uprel == e for e in excl)

def only_backend(src):
    """jvm, js or wasm when every TARGET_BACKEND of the test is of that kind, else None."""
    targets = R.target_backends(src)
    kinds = {next((b for b in EXCLUDE_LISTS if t.startswith(b.upper())), None) for t in targets}
    return kinds.pop() if len(kinds) == 1 else None

def update_excludes(cache, excls):
    """Adds new tests that are only for another backend to its exclude list and drops entries that upstream deleted."""
    changes = []
    for b in EXCLUDE_LISTS:
        gone = [e for e in excls[b] if not os.path.exists(os.path.join(cache, e))]
        added = sorted(uprel for up, _, uprel in candidates(cache) if not any(excluded(uprel, x) for x in excls.values())
                       and only_backend(open(up, encoding="utf-8", errors="replace").read()) == b)
        if not gone and not added:
            continue
        path = os.path.join(HERE, f"exclude-{b}.txt")
        lines = [l for l in open(path, encoding="utf-8").read().splitlines() if l.strip() not in gone]
        # The files are the last, sorted block of the list.
        start = max(i for i, l in enumerate(lines) if not l.strip() or l.startswith("#") or l.endswith("/")) + 1
        changes.append((path, "\n".join(lines[:start] + sorted(lines[start:] + added)) + "\n"))
        excls[b] = [e for e in excls[b] if e not in gone] + added
        print(f"exclude-{b}.txt: {len(added)} added, {len(gone)} removed", file=sys.stderr)
    return changes

def read(path):
    with open(path, "rb") as f:
        return f.read()

def source(path):
    """The bytes of a test and of the golden output beside it."""
    out = os.path.splitext(path)[0] + ".out"
    return read(path), read(out) if os.path.exists(out) else None

BUGS = ("MISCOMPILE", "COMPILER_CRASH")

def compare(old, tests, meta):
    """What happened to the tests since the manifest `old`: {group: [(test, note)]}. Kept files are the old sources."""
    groups = {g: [] for g in ("lost", "changed", "removed", "moved", "worse", "fixed", "new_pass", "new_fail")}
    def failure(t):
        return f"{tests[t]['status']}: {(tests[t]['detail'].splitlines() or [''])[0][:160]}"
    new_paths = [t for t in tests if t not in old]
    by_source = {}
    for t in new_paths:
        by_source.setdefault(source(meta[t]["src"]), t)
    for t, e in sorted(old.items()):
        kept = os.path.join(HERE, t)
        if e["status"] != "PASS":
            if t in tests and tests[t]["status"] == "PASS":
                groups["fixed"].append((t, f"was {e['status']}"))
            elif t in tests and tests[t]["status"] in BUGS and e["status"] not in BUGS:
                groups["worse"].append((t, f"was {e['status']}, now {failure(t)}"))
        elif t not in tests:
            to = by_source.get(source(kept)) if os.path.exists(kept) else None
            if to and tests[to]["status"] == "PASS":
                groups["moved"].append((t, f"now {to}"))
            elif to:
                groups["lost"].append((t, f"now {to}, {failure(to)}"))
            else:
                groups["removed"].append((t, "not among the upstream candidates any more"))
        elif tests[t]["status"] != "PASS":
            same = os.path.exists(kept) and source(kept) == source(meta[t]["src"])
            groups["lost" if same else "changed"].append((t, failure(t)))
    moved_to = {note.split(" ")[1].rstrip(",") for g in ("moved", "lost") for _, note in groups[g] if note.startswith("now ")}
    for t in sorted(new_paths):
        if t in moved_to:
            continue
        st = tests[t]["status"]
        if st == "PASS":
            groups["new_pass"].append((t, ""))
        elif st in ("UNSUPPORTED", "MISCOMPILE", "COMPILER_CRASH"):
            groups["new_fail"].append((t, failure(t)))
    return groups

GROUP_TITLES = {
    "lost": "Regressions: the source is unchanged and the test no longer passes",
    "changed": "Changed upstream and no longer passing (dropped from the tree)",
    "removed": "Removed upstream",
    "moved": "Moved upstream",
    "worse": "Rejected before, now miscompiled or a crash of the compiler",
    "fixed": "Known tests that pass now",
    "new_pass": "New upstream tests that pass",
    "new_fail": "New upstream tests that do not pass yet",
}

def summary(old_commit, commit, old_counts, counts, groups):
    lines = [f"# Upstream Kotlin tests: {old_commit[:12]} -> {commit[:12]}\n", f"{URL}/compare/{old_commit}...{commit}\n",
             "| status | before | after |", "|---|---|---|"]
    lines += [f"| {st} | {old_counts.get(st, 0)} | {counts.get(st, 0)} |"
              for st in sorted({*old_counts, *counts}, key=lambda st: -counts.get(st, 0))]
    for g, title in GROUP_TITLES.items():
        lines += ["", f"## {title}: {len(groups[g])}\n"]
        lines += [f"- `{t}`" + (f": {note}" if note else "") for t, note in groups[g]]
    return "\n".join(lines) + "\n"

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default=os.environ.get("KOTLIN_UPSTREAM_CACHE",
                    os.path.join(R.REPO, ".upstream-cache", "kotlin")))
    ap.add_argument("--nkc", default=os.environ.get("NKC", R.DEFAULT_NKC))
    ap.add_argument("--jobs", type=int, default=6)
    ap.add_argument("--timeout", type=float, default=10)
    ap.add_argument("--cflags", default=None)
    ap.add_argument("--no-fetch", action="store_true")
    ap.add_argument("--update", nargs="?", const="master", metavar="REV",
                    help="move the pin to this commit, branch or tag of JetBrains/kotlin (default: the head of master)")
    ap.add_argument("--summary", metavar="FILE", help="write what changed since the previous manifest as Markdown")
    ap.add_argument("--accept-lost", action="store_true", help="write the tree although unchanged tests stopped passing")
    a = ap.parse_args()
    commit = resolve(a.update) if a.update else PINNED_COMMIT
    if not a.no_fetch:
        fetch(a.cache, commit)
    items, meta = [], {}
    excls = {b: load_exclude(b) for b in EXCLUDE_LISTS}
    exclude_changes = update_excludes(a.cache, excls) if a.update else []
    old = json.loads(read(os.path.join(HERE, "manifest.json")))
    n_excl = {b: 0 for b in EXCLUDE_LISTS}
    for up, tree, uprel in candidates(a.cache):
        hit = next((b for b in EXCLUDE_LISTS if excluded(uprel, excls[b])), None)
        if hit:
            n_excl[hit] += 1
            continue
        meta[tree] = {"upstream": uprel, "src": up}
        items.append((tree, up, None))
    for b in EXCLUDE_LISTS:
        print(f"excluded {n_excl[b]} {b}-only tests (exclude-{b}.txt)", file=sys.stderr)
    print(f"running {len(items)} candidates with {a.nkc}", file=sys.stderr)
    res = R.run_many(items, a.nkc, a.jobs, a.timeout, a.cflags)
    # A loaded machine can push a test over the time limit: those that passed before get a second run, one at a time.
    again = [i for i in items if res[i[0]]["status"] != "PASS" and old["tests"].get(i[0], {}).get("status") == "PASS"]
    if again:
        print(f"running {len(again)} tests that passed before once more", file=sys.stderr)
        res.update(R.run_many(again, a.nkc, 1, a.timeout * 3, a.cflags))
    tests, counts = {}, {}
    for tree in sorted(res):
        r, m = res[tree], meta[tree]
        st = r["status"]; counts[st] = counts.get(st, 0) + 1
        e = {"upstream": m["upstream"], "status": st, "detail": r.get("detail", "")}
        if "feature" in r:
            e["category"] = r["feature"]
        tests[tree] = e
    groups = compare(old["tests"], tests, meta)
    text = summary(old["commit"], commit, old["counts"], counts, groups)
    if a.summary:
        open(a.summary, "w", encoding="utf-8").write(text)
    print("counts:", counts)
    print("since the previous manifest:", ", ".join(f"{g} {len(ts)}" for g, ts in groups.items()))
    for t, note in groups["lost"]:
        print(f"REGRESSION {t}: {note}")
    if groups["lost"] and not a.accept_lost:
        sys.exit("nothing written: fix the compiler, or pass --accept-lost to drop these tests")
    for sub in ("box", "native"):
        shutil.rmtree(os.path.join(HERE, sub), ignore_errors=True)
    for tree, m in meta.items():
        if tests[tree]["status"] == "PASS":
            dst = os.path.join(HERE, tree)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            shutil.copy(m["src"], dst)
            out = os.path.splitext(m["src"])[0] + ".out"
            if os.path.exists(out):
                shutil.copy(out, os.path.splitext(dst)[0] + ".out")
    json.dump({"repo": URL, "commit": commit, "sources": [s for s, _, _ in SOURCES],
               "excluded_jvm_only": n_excl["jvm"], "excluded_js_only": n_excl["js"],
               "excluded_wasm_only": n_excl["wasm"], "counts": counts, "tests": tests}, open(os.path.join(HERE, "manifest.json"), "w"), indent=1, sort_keys=True)
    for path, new in exclude_changes:
        open(path, "w", encoding="utf-8").write(new)
    if a.update:
        write_pin(commit, a.cache)
    subprocess.run([sys.executable, os.path.join(HERE, "report.py")], check=True)

if __name__ == "__main__":
    main()
