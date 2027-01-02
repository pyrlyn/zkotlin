#!/usr/bin/env python3
"""Synchronize official Kotlin fixtures. See README.md for the check and update contracts."""
import argparse
import collections
import contextlib
import ctypes
import hashlib
import json
import os
import platform
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import run as R

PINNED_COMMIT = "cd1cb3ff26c4d9a9a7d0f9fdab22e248ed0e56ba"   # JetBrains/kotlin, 2026-12-24
URL = "https://github.com/JetBrains/kotlin"
HERE = os.path.dirname(os.path.abspath(__file__))
# (upstream dir, tree prefix, exclude subdir regex)
SOURCES = [
    ("compiler/testData/codegen/box", "box/box", None),
    ("compiler/testData/codegen/boxInline", "box/boxInline", None),
    ("compiler/testData/codegen/boxSpec", "box/boxSpec", None),
    ("compiler/testData/codegen/boxJvm", "box/boxJvm", None),
    ("compiler/testData/codegen/boxModernJdk", "box/boxModernJdk", None),
    ("compiler/testData/codegen/boxWasmWasi", "box/boxWasmWasi", None),
    ("compiler/testData/codegen/boxWasmJsInterop", "box/boxWasmJsInterop", None),
    ("js/js.translator/testData/box", "box/js", None),
    ("native/native.tests/testData", "native/native.tests",
     r"^(CExport|CInterop|ObjCExport|framework|interop|lldb|klib|caches|echoServer|compilerOutput|"
     r"oneStageCompilation|programName|scripts|testRunner|infrastructure|codegen/cinterop|codegen/fileCheck)(/|$)"),
    ("kotlin-native/backend.native/tests", "native/backend.native", None),
]

SUITES = {"boxJvm": "jvm", "boxModernJdk": "jvm", "boxWasmWasi": "wasm",
          "boxWasmJsInterop": "wasm", "js": "js"}
LICENSES = ("license/LICENSE.txt", "license/NOTICE.txt", "license/COPYRIGHT.txt")
PATHS = [src for src, _, _ in SOURCES] + list(LICENSES)


def git(cache, *args):
    return subprocess.check_output(["git", *args], cwd=cache)


def sh(*cmd, cwd=None):
    subprocess.run(cmd, cwd=cwd, check=True)

def resolve(rev):
    """Full commit hash of a commit, branch or tag of the upstream repository."""
    if re.fullmatch(r"[0-9a-f]{40}", rev):
        return rev
    if rev == "HEAD":
        lines = git(None, "ls-remote", "--symref", URL, "HEAD").decode().splitlines()
        branch, sha = (line.split("\t")[0] for line in lines if line.endswith("\tHEAD"))
        if not branch.startswith("ref: refs/heads/") or not re.fullmatch("[0-9a-f]{40}", sha):
            raise ValueError("invalid upstream HEAD")
        print(branch, sha, file=sys.stderr)
        return sha
    if rev.startswith("-") or not re.fullmatch(r"[A-Za-z0-9_./-]+", rev):
        raise ValueError("invalid ref")
    refs = [l.split("\t") for l in subprocess.run(["git", "ls-remote", URL, rev, rev + "^{}"], check=True, capture_output=True,
                                                  text=True).stdout.splitlines()]
    by_name = {name: commit for commit, name in refs}
    # An annotated tag resolves to the commit it points at (`^{}`).
    for name in (f"refs/tags/{rev}^{{}}", f"refs/tags/{rev}", f"refs/heads/{rev}", rev):
        if name in by_name:
            return by_name[name]
    sys.exit(f"{URL} has no branch or tag '{rev}' (an abbreviated commit cannot be looked up: give all 40 digits)")

def write_pin(commit, cache, stage):
    """Moves PINNED_COMMIT in this file. compiler/tests/reference/fetch.py reads the same line."""
    date = subprocess.run(["git", "show", "-s", "--format=%cs", commit], cwd=cache, check=True, capture_output=True, text=True).stdout.strip()
    path = stage / "import.py"
    src = path.read_text()
    new, n = re.subn(r'^PINNED_COMMIT = ".*$', f'PINNED_COMMIT = "{commit}"   # JetBrains/kotlin, {date}', src, count=1, flags=re.M)
    assert n == 1, "no PINNED_COMMIT line"
    path.write_text(new)

def fetch(cache, commit):
    if not (Path(cache) / ".git").is_dir():
        Path(cache).mkdir(parents=True, exist_ok=True)
        if any(Path(cache).iterdir()):
            raise ValueError("cache is not an empty directory")
        sh("git", "init", "-q", cwd=cache)
        sh("git", "remote", "add", "origin", URL, cwd=cache)
    official(cache)
    if not has_commit(cache, commit):
        sh("git", "fetch", "-q", "--depth=1", "--filter=blob:none", "origin", commit, cwd=cache)


def has_commit(cache, commit):
    return subprocess.run(["git", "--no-lazy-fetch", "cat-file", "-e", commit + "^{commit}"],
                          cwd=cache, capture_output=True).returncode == 0


def checkout(cache, commit):
    # The upstream .gitattributes converts some blobs to CRLF even with core.autocrlf=false.
    attrs = Path(cache, ".git/info/attributes")
    expected = b"* -text -filter -ident -working-tree-encoding\n"
    if attrs.exists() and attrs.read_bytes() != expected:
        raise ValueError("use a dedicated cache without local attributes")
    if not attrs.exists():
        attrs.write_bytes(expected)
    sh("git", "sparse-checkout", "set", "--no-cone",
       *["/" + p + ("" if p in LICENSES else "/") for p in PATHS], cwd=cache)
    sh("git", "-c", "core.autocrlf=false", "checkout", "-q", "--detach", commit, cwd=cache)


def official(cache):
    if git(cache, "remote", "get-url", "origin").decode().strip().removesuffix(".git") != URL:
        raise ValueError("cache origin is not JetBrains/kotlin")


def inventory(cache, commit, verify=False):
    official(cache)
    if verify and git(cache, "rev-parse", "HEAD").decode().strip() != commit:
        raise ValueError("cache HEAD does not match requested commit")
    blobs = {}
    root = Path(cache).resolve()
    verified_dirs = set()
    for row in git(cache, "ls-tree", "-rz", commit, "--", *PATHS).split(b"\0"):
        if not row:
            continue
        info, name = row.decode().split("\t", 1)
        mode, kind, oid = info.split()
        if mode not in ("100644", "100755") or kind != "blob" or not name.isprintable():
            raise ValueError(f"non-regular upstream file: {name}")
        if verify:
            path = Path(cache, name)
            if path.is_symlink() or (path.parent not in verified_dirs and not path.parent.resolve().is_relative_to(root)):
                raise ValueError(f"unsafe checkout: {name}")
            verified_dirs.add(path.parent)
            data = path.read_bytes()
            if hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest() != oid:
                raise ValueError(f"modified or incomplete checkout: {name}")
        blobs[name] = oid
    if not all(p in blobs for p in LICENSES) or not any(p.endswith(".kt") for p in blobs):
        raise ValueError("incomplete upstream inventory")
    return blobs


def fingerprint(blobs):
    tests = {k: v for k, v in blobs.items() if k not in LICENSES}
    return hashlib.sha256(json.dumps(tests, sort_keys=True).encode()).hexdigest()


def changes(old, new):
    added = set(new) - set(old)
    removed = set(old) - set(new)
    by_blob = collections.defaultdict(collections.deque)
    for path in sorted(added):
        by_blob[new[path]].append(path)
    renamed = []
    for path in sorted(removed):
        if by_blob[old[path]]:
            dest = by_blob[old[path]].popleft()
            renamed.append((path, dest))
            added.remove(dest)
            removed.remove(path)
    return dict(added=sorted(added), removed=sorted(removed), renamed=renamed,
                changed=sorted(k for k in old.keys() & new.keys() if old[k] != new[k]))


def candidates(cache, blobs):
    for name in sorted(blobs):
        if not name.endswith(".kt"):
            continue
        for src, prefix, excl in SOURCES:
            if name.startswith(src + "/"):
                rel = name[len(src)+1:]
                if not excl or not re.match(excl, rel):
                    yield str(Path(cache, name)), prefix + "/" + rel, name
                break


EXCLUDE_LISTS = ("jvm", "js", "wasm")  # exclude-<backend>.txt: tests only for other backends

GENERATED = "# Derived from TARGET_BACKEND. Regenerated on import."


def load_exclude(backend):
    """exclude-<backend>.txt: <backend>-only tests, one upstream path per line (a directory ending in '/' or a file)."""
    lines = Path(HERE, f"exclude-{backend}.txt").read_text().partition(GENERATED)[0].splitlines()
    return [l.strip() for l in lines if l.strip() and not l.lstrip().startswith("#")]

def excluded(uprel, excl):
    return any(uprel.startswith(e) if e.endswith("/") else uprel == e for e in excl)

def only_backend(targets):
    """Only single-family directives belong in a backend list."""
    kinds = {next((b for b in EXCLUDE_LISTS if t.startswith(b.upper())), None) for t in targets}
    return kinds.pop() if len(kinds) == 1 else None

def selection(cache, blobs):
    lists = {b: load_exclude(b) for b in EXCLUDE_LISTS}
    files = {b: set() for b in lists}
    directories = {b: [e for e in entries if e.endswith("/")] for b, entries in lists.items()}
    named = {b: set(entries) for b, entries in lists.items()}
    items = {}
    for path, key, name in candidates(cache, blobs):
        out = Path(path).with_suffix(".out")
        if (out.exists() or out.is_symlink()) and str(Path(name).with_suffix(".out")) not in blobs:
            raise ValueError(f"untracked expected output: {name}")
        src = Path(path).read_text(encoding="utf-8")
        suite = SUITES.get(key.split("/")[1])
        hint = next((b for b in lists if name in named[b] or excluded(name, directories[b])), None)
        try:
            targets = R.target_backends(src)
        except ValueError:
            targets = []
        # Explicit directives take precedence over a stale path hint.
        backend = only_backend(targets) if targets else hint
        if targets and backend and not suite and not excluded(name, directories[backend]):
            files[backend].add(name)
        if key.startswith("native/"):
            suite = "native"
        items[key] = (name, path, src, suite or backend)
    return items, files


def excludes(folder, blobs, files):
    """The new lines of each exclude-<backend>.txt."""
    generated = set().union(*files.values())
    for b in files:
        lines = Path(folder, f"exclude-{b}.txt").read_text().partition(GENERATED)[0].splitlines()
        header = [line for line in lines if not line.strip() or line.startswith("#") or
                  (line.endswith("/") and any(k.startswith(line) for k in blobs)) or
                  (line in blobs and line not in generated)]
        yield b, header + [GENERATED] + sorted(files[b])


def write_excludes(stage, blobs, files):
    for b, lines in list(excludes(stage, blobs, files)):
        (stage / f"exclude-{b}.txt").write_text("\n".join(lines) + "\n")


def exclusion_changes(blobs, files):
    """Named in the PR: a reviewer must not have to find a new exclusion in the diff."""
    def entries(lines):
        return {line for line in lines if line.strip() and not line.startswith("#")}
    rows = ["Exclusion lists", ""]
    for b, lines in excludes(HERE, blobs, files):
        old, new = entries(Path(HERE, f"exclude-{b}.txt").read_text().splitlines()), entries(lines)
        rows.append(f"- {b}: {len(new - old)} added, {len(old - new)} removed")
        rows += [f"  - {what} `{e}`" for what, es in (("added", new - old), ("removed", old - new)) for e in sorted(es)]
    return rows


def source(path):
    """The bytes of a test and of the golden output beside it."""
    out = os.path.splitext(path)[0] + ".out"
    return Path(path).read_bytes(), Path(out).read_bytes() if os.path.exists(out) else None

BUGS = ("MISCOMPILE", "COMPILER_CRASH")

def compare(old, tests, meta):
    """What happened to the tests since the manifest `old`: {group: [(test, note)]}. Kept files are the old sources."""
    groups = {g: [] for g in ("lost", "changed", "removed", "moved", "worse", "fixed", "new_pass", "new_fail")}
    def failure(t):
        return f"{tests[t]['status']}: {(tests[t]['detail'].splitlines() or [''])[0][:160]}"
    new_paths = [t for t in tests if t not in old]
    by_source = {}
    for t in new_paths:
        by_source.setdefault(source(meta[t]["src"]), collections.deque()).append(t)
    moved_to = set()
    for t, e in sorted(old.items()):
        kept = os.path.join(HERE, t)
        if e["status"] != "PASS":
            if t in tests and tests[t]["status"] == "PASS":
                groups["fixed"].append((t, f"was {e['status']}"))
            elif t in tests and tests[t]["status"] in BUGS and e["status"] not in BUGS:
                groups["worse"].append((t, f"was {e['status']}, now {failure(t)}"))
        elif t not in tests:
            matches = by_source.get(source(kept)) if os.path.exists(kept) else None
            to = matches.popleft() if matches else None
            if to:
                moved_to.add(to)
            if to and tests[to]["status"] == "PASS":
                groups["moved"].append((t, f"now {to}"))
            elif to:
                groups["lost"].append((t, f"now {to}, {failure(to)}"))
            else:
                groups["removed"].append((t, "not among the upstream candidates any more"))
        elif tests[t]["status"] != "PASS":
            same = os.path.exists(kept) and source(kept) == source(meta[t]["src"])
            groups["lost" if same else "changed"].append((t, failure(t)))
    for t in sorted(new_paths):
        if t in moved_to:
            continue
        st = tests[t]["status"]
        if st == "PASS":
            groups["new_pass"].append((t, ""))
        elif st in ("UNSUPPORTED", "MISCOMPILE", "COMPILER_CRASH", "LEAK"):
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
              for st in sorted({*old_counts, *counts}, key=lambda st: (-counts.get(st, 0), st))]
    for g, title in GROUP_TITLES.items():
        lines += ["", f"## {title}: {len(groups[g])}\n"]
        lines += [f"- `{t}`" + (f": {note}" if note else "") for t, note in groups[g]]
    return "\n".join(lines) + "\n"

def exchange(left, right):
    """A reader sees either complete directory, even if the updater is interrupted."""
    lib = ctypes.CDLL(None, use_errno=True)
    a, b = os.fsencode(left), os.fsencode(right)
    if sys.platform == "darwin":
        result = lib.renamex_np(a, b, 2)  # RENAME_SWAP
    elif sys.platform.startswith("linux"):
        result = lib.renameat2(-100, a, -100, b, 2)  # RENAME_EXCHANGE
    else:
        raise RuntimeError("atomic directory exchange requires macOS or Linux")
    if result:
        raise OSError(ctypes.get_errno(), "atomic exchange failed")


def publish(cache, manifest, files, blobs, meta):
    here = Path(HERE)
    with tempfile.TemporaryDirectory(dir=here.parent) as tmp:
        stage = Path(tmp) / "upstream"
        shutil.copytree(here, stage, symlinks=True, ignore=lambda root, _: ["box", "native"] if Path(root) == here else [])
        for key, test in manifest["tests"].items():
            if test["status"] != "PASS":
                continue
            dest = stage / key
            dest.parent.mkdir(parents=True, exist_ok=True)
            for suffix in (".kt", ".out"):
                name = str(Path(meta[key]["upstream"]).with_suffix(suffix))
                if name in blobs:
                    shutil.copyfile(Path(cache, name), dest.with_suffix(suffix))
        write_excludes(stage, blobs, files)
        write_pin(manifest["commit"], cache, stage)
        (stage / "manifest.json").write_text(json.dumps(manifest, sort_keys=True, indent=1))
        subprocess.run([sys.executable, stage / "report.py"], check=True)
        exchange(stage, here)


def snapshot(cache, commit, offline):
    if not offline:
        fetch(cache, commit)
    if not has_commit(cache, commit):
        raise ValueError("missing cached commit")
    return inventory(cache, commit)


def baseline(cache, old, offline):
    if "inventory" in old and old["sources"] == PATHS:
        return old["inventory"]
    # The first migration needs only tree objects, including paths never kept as PASS.
    if not offline and not has_commit(cache, old["commit"]):
        sh("git", "fetch", "-q", "--depth=1", "--filter=blob:none", "origin", old["commit"], cwd=cache)
    if not has_commit(cache, old["commit"]):
        raise ValueError("missing pinned inventory in offline cache")
    return inventory(cache, old["commit"])


def progress_file(folder, mode):
    Path(folder).mkdir(parents=True, exist_ok=True)
    return Path(folder, mode + ".partial").open("w")


def classify(a, items, mode, commit):
    if a.results:
        compiler = subprocess.run(["git", "rev-parse", "HEAD"], cwd=Path(a.nkc).resolve().parent,
                                  capture_output=True, text=True)
        compiler = compiler.stdout.strip() if compiler.returncode == 0 else "unknown"
        digest = hashlib.sha256(Path(a.nkc).read_bytes()).hexdigest()
    tasks = [(key, path, src, only) for key, (_, path, src, only) in items.items()]
    leak = mode in (*R.GC, "arc") and a.leak_check
    with progress_file(a.results, mode) if a.results else contextlib.nullcontext() as log:
        def record(key, row):
            if a.results:
                print(json.dumps([key, row]), file=log, flush=True)
        results = R.run_many(tasks, a.nkc, a.jobs, a.timeout, a.cflags, config=mode, leak=leak, callback=record)
    if results.keys() != items.keys() or not results:
        raise ValueError("incomplete classification")
    counts = collections.Counter(r["status"] for r in results.values())
    if set(counts) - set(STATUSES):
        raise ValueError("unknown classification")
    print(mode, commit, dict(sorted(counts.items())), flush=True)
    if a.results:
        if hashlib.sha256(Path(a.nkc).read_bytes()).hexdigest() != digest:
            raise ValueError("compiler changed during classification")
        data = dict(commit=commit, compiler=compiler, binary=digest,
                    host=platform.platform(), mode=mode, leak=leak, counts=counts, tests=results)
        Path(a.results, mode + ".json").write_text(json.dumps(data, sort_keys=True))
    if counts["INFRA"] or counts["TIMEOUT"]:
        raise ValueError("infrastructure failure or timeout, baseline unchanged")
    if a.results:
        Path(a.results, mode + ".partial").unlink()
    return results


STATUSES = ("PASS", "UNSUPPORTED", "MISCOMPILE", "COMPILER_CRASH", "LEAK",
            "SKIPPED_TARGET", "N/A", "TIMEOUT", "INFRA")


def load_results(folder, items, commit, previous):
    """Never apply a patch from a job that ran fixtures. Accept only complete verdict maps."""
    rows = ["| mode | revision | eligible | " + " | ".join(STATUSES) + " | lost PASS | new PASS |",
            "|" + "---|" * (5 + len(STATUSES))]
    binaries = set()
    compilers = set()
    native = None
    for mode in R.MODES:
        for label, sha, keys in (("before", PINNED_COMMIT, previous), ("after", commit, items)):
            data = json.loads((folder / label / (mode + ".json")).read_bytes())
            tests = data["tests"]
            binaries.add(data["binary"])
            compilers.add(data["compiler"])
            if (len(binaries) != 1 or len(compilers) != 1 or not re.fullmatch("[0-9a-f]{64}", data["binary"])
                    or data["compiler"] != os.environ.get("GITHUB_SHA", data["compiler"])):
                raise ValueError("compiler changed between jobs")
            if (data["commit"] != sha or data["mode"] != mode or tests.keys() != keys.keys()
                    or data["leak"] != (mode in (*R.GC, "arc"))):
                raise ValueError(f"incomplete or mismatched {label} {mode} classification")
            counts = collections.Counter()
            for key, result in tests.items():
                status = result["status"]
                if status not in STATUSES or status in ("INFRA", "TIMEOUT"):
                    raise ValueError(f"invalid classification for {key}")
                for value in (result["detail"], result.get("feature", "")):
                    if not isinstance(value, str) or len(value) > 2000:
                        raise ValueError(f"invalid diagnostic for {key}")
                counts[status] += 1
            eligible = len(tests) - counts["SKIPPED_TARGET"] - counts["N/A"]
            rows.append(f"| {mode} | {label} | {eligible} | " + " | ".join(str(counts[s]) for s in STATUSES) + " |")
            if label == "before":
                before = tests
                rows[-1] += " — | — |"
            else:
                lost = sorted(k for k in before.keys() & tests.keys()
                              if before[k]["status"] == "PASS" and tests[k]["status"] != "PASS")
                gained = sum(before[k]["status"] != "PASS" and tests[k]["status"] == "PASS"
                             for k in before.keys() & tests.keys())
                rows[-1] += f" {len(lost)} | {gained} |"
                if mode == "epoch":
                    native = tests
    return native, rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default=os.environ.get("KOTLIN_UPSTREAM_CACHE", os.path.join(R.REPO, ".upstream-cache/kotlin")))
    ap.add_argument("--nkc", default=os.environ.get("NKC", R.DEFAULT_NKC))
    ap.add_argument("--jobs", type=int, default=6)
    ap.add_argument("--timeout", type=float, default=60)
    ap.add_argument("--cflags")
    ap.add_argument("--no-fetch", action="store_true")
    ap.add_argument("--update", nargs="?", const="HEAD", metavar="REV")
    ap.add_argument("--check", "--dry-run", action="store_true")
    ap.add_argument("--summary")
    ap.add_argument("--accept-lost", action="store_true")
    ap.add_argument("--mode", choices=R.MODES, help="report only, requires --results")
    ap.add_argument("--results", help="directory for per-mode JSON")
    ap.add_argument("--leak-check", action="store_true")
    ap.add_argument("--from-results", help="publish a complete matrix from this directory")
    a = ap.parse_args()
    if a.mode and a.from_results:
        ap.error("--mode cannot publish results")
    if (a.mode and not a.results) or (a.leak_check and a.mode not in (*R.GC, "arc")):
        ap.error("use --results with --mode and a native mode for --leak-check")
    if not 1 <= a.jobs <= 64 or a.timeout <= 0:
        ap.error("use 1..64 jobs and a positive timeout")
    old = json.loads(Path(HERE, "manifest.json").read_bytes())
    if old["commit"] != PINNED_COMMIT or old["repo"] != URL:
        raise ValueError("inconsistent manifest pin")
    rev = a.update or ("HEAD" if a.check else PINNED_COMMIT)
    commit = resolve(rev)
    blobs = snapshot(a.cache, commit, a.no_fetch)
    previous = baseline(a.cache, old, a.no_fetch)
    diff = changes({k: v for k, v in previous.items() if k not in LICENSES},
                   {k: v for k, v in blobs.items() if k not in LICENSES})
    counts = {name: len(paths) for name, paths in diff.items()}
    print(json.dumps(dict(commit=commit, counts=counts, diff=diff, fingerprint=fingerprint(blobs)), sort_keys=True), flush=True)
    if a.check:
        return 2 if any(counts.values()) else 0
    if a.update and not a.mode and not any(counts.values()):
        return 0
    if not a.no_fetch:
        checkout(a.cache, commit)
    inventory(a.cache, commit, verify=True)
    items, files = selection(a.cache, blobs)
    if a.mode:
        classify(a, items, a.mode, commit)
        return 0
    if a.from_results:
        old_keys = {key: None for _, key, _ in candidates(a.cache, previous)}
        results, rows = load_results(Path(a.from_results), items, commit, old_keys)
    else:
        results = classify(a, items, "epoch", commit)
    meta = {key: dict(upstream=name, src=path) for key, (name, path, _, _) in items.items()}
    tests = {}
    for key, r in sorted(results.items()):
        test = dict(upstream=meta[key]["upstream"], status=r["status"], detail=r["detail"])
        if r["status"] == "UNSUPPORTED":
            test["category"] = r.get("feature", R.feature_bucket(r["detail"]))
        tests[key] = test
    totals = collections.Counter(r["status"] for r in tests.values())
    groups = compare(old["tests"], tests, meta)
    if a.summary:
        if a.from_results:
            lines = [f"Official Kotlin {PINNED_COMMIT} → {commit}", f"<!-- inventory {fingerprint(blobs)} -->", "",
                     f"Compiler {os.environ.get('GITHUB_SHA', 'local build')}, Linux x64", "",
                     ", ".join(f"{k} {v}" for k, v in counts.items()), "", *rows, "",
                     "Native epoch comparison with the committed manifest", "",
                     *[f"- {g} {len(entries)}" for g, entries in groups.items()], "",
                     *exclusion_changes(blobs, files)]
            Path(a.summary).write_text("\n".join(lines) + "\n")
        else:
            Path(a.summary).write_text(summary(old["commit"], commit, old["counts"], totals, groups))
    if groups["lost"] and not a.accept_lost:
        for key, note in groups["lost"]:
            print(f"REGRESSION {key}: {note}", file=sys.stderr)
        raise ValueError("unchanged tests stopped passing")
    manifest = dict(repo=URL, commit=commit, inventory=blobs, sources=PATHS, counts=totals, tests=tests)
    if a.from_results:
        manifest["matrix"] = {"previous": PINNED_COMMIT, "compiler": os.environ.get("GITHUB_SHA"), "rows": rows}
    if manifest != old:
        if inventory(a.cache, commit, verify=True) != blobs:
            raise ValueError("cache changed during classification")
        publish(a.cache, manifest, files, blobs, meta)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        sys.exit(str(error))
