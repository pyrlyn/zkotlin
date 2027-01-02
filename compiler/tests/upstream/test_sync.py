"""Offline integration tests. Each repository contains only synthetic fixtures."""
import contextlib
import io
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import sync
I = sync.I
R = I.R


class SyncTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.cache = self.base / "cache"
        self.here = self.base / "upstream"
        self.here.mkdir()
        for script in ("import.py", "report.py"):
            shutil.copyfile(Path(I.HERE, script), self.here / script)
        (self.here / "bugs").mkdir()
        for b in I.EXCLUDE_LISTS:
            (self.here / f"exclude-{b}.txt").write_text("")
        self.root = self.cache / I.SOURCES[0][0]
        self.root.mkdir(parents=True)
        for name in I.LICENSES:
            path = self.cache / name
            path.parent.mkdir(exist_ok=True)
            path.write_text(name)
        self.git("init", "-q")
        self.git("remote", "add", "origin", I.URL)
        self.kt = self.root / "first.kt"
        self.kt.write_bytes(b'fun box() = "OK"\r\n')
        self.sha = self.commit()
        self.pin(self.sha)
        self.enter(patch.object(I, "HERE", str(self.here)))
        self.enter(patch.object(I, "PINNED_COMMIT", self.sha))

    def enter(self, context):
        result = context.__enter__()
        self.addCleanup(context.__exit__, None, None, None)
        return result

    def git(self, *args):
        return I.git(self.cache, "-c", "user.email=test@example.org", "-c", "user.name=Test", *args).decode().strip()

    def commit(self):
        self.git("add", ".")
        self.git("commit", "-qm", "fixture", "--allow-empty")
        return self.git("rev-parse", "HEAD")

    def pin(self, sha):
        (self.here / "manifest.json").write_text(json.dumps(dict(repo=I.URL, commit=sha, counts={}, tests={})))

    def invoke(self, sha, *opts):
        with patch.object(sys, "argv", ["import.py", "--cache", str(self.cache),
                                       "--no-fetch", "--update", sha, *opts]), contextlib.redirect_stdout(io.StringIO()):
            return I.main()

    def test_explicit_sha_and_noop(self):
        self.assertEqual(I.resolve(self.sha), self.sha)
        manifest = self.here / "manifest.json"
        original = manifest.stat()
        with patch.object(R, "run_many", side_effect=AssertionError):
            self.assertEqual(self.invoke(self.commit(), "--check"), 0)
            self.assertEqual(self.invoke(self.sha), 0)
        self.assertEqual(manifest.stat().st_mtime_ns, original.st_mtime_ns)
        self.assertEqual(manifest.stat().st_ino, original.st_ino)

    def test_official_head(self):
        with patch.object(I, "git", return_value=f"ref: refs/heads/trunk\tHEAD\n{self.sha}\tHEAD\n".encode()):
            self.assertEqual(I.resolve("HEAD"), self.sha)
        self.git("remote", "set-url", "origin", "https://example.org/kotlin")
        with self.assertRaises(ValueError):
            self.invoke(self.sha)

    def test_diff(self):
        self.assertEqual(I.changes({"a": 1, "b": 1, "c": 2, "d.out": 4}, {"e": 1, "c": 3, "f": 8}),
                         dict(renamed=[("a", "e")], removed=["b", "d.out"], changed=["c"], added=["f"]))
        self.kt.with_suffix(".out").write_bytes(b"OK\r\n")
        self.assertEqual(self.invoke(self.commit(), "--check"), 2)
        self.assertEqual(json.loads((self.here / "manifest.json").read_bytes())["commit"], self.sha)

    def test_atomic_import(self):
        (self.root / "jvm.kt").write_text("// TARGET_BACKEND: JVM\nfun box() = \"OK\"")
        sha = self.commit()
        results = {"box/box/first.kt": dict(status="PASS", detail="box"),
                   "box/box/jvm.kt": dict(status="SKIPPED_TARGET", detail="JVM")}
        with patch.object(R, "run_many", return_value=results):
            with patch.object(I, "exchange", side_effect=OSError), self.assertRaises(OSError):
                self.invoke(sha)
            self.assertFalse((self.here / "box").exists())
            self.assertEqual(self.invoke(sha), 0)
        self.assertEqual((self.here / "box/box/first.kt").read_bytes(), self.kt.read_bytes())
        self.assertEqual((self.here / "exclude-jvm.txt").read_text(), I.GENERATED + "\n" + I.SOURCES[0][0] + "/jvm.kt\n")
        self.assertIn(sha, (self.here / "import.py").read_text())
        with patch.object(I, "HERE", str(self.here)):
            self.assertEqual(I.load_exclude("jvm"), [])
        with patch.object(I, "PINNED_COMMIT", sha), patch.object(I, "publish", side_effect=AssertionError):
            self.assertEqual(self.invoke(sha), 0)

    def test_untracked_oracle_cannot_affect_results(self):
        self.kt.write_text("fun main() = Unit")
        sha = self.commit()
        self.kt.with_suffix(".out").write_bytes(b"")
        with patch.object(R, "run_many", side_effect=AssertionError), self.assertRaisesRegex(ValueError, "untracked"):
            self.invoke(sha)

    def test_failed_update(self):
        original = (self.here / "manifest.json").read_bytes()
        with patch.object(I, "sh", side_effect=subprocess.CalledProcessError(1, "fetch")):
            with self.assertRaises(subprocess.CalledProcessError):
                I.snapshot(self.cache, "0" * 40, False)
        self.kt.write_text("fun box() = 1")
        sha = self.commit()
        for result in ({}, {"box/box/first.kt": dict(status="INFRA", detail="missing tool")}):
            with patch.object(R, "run_many", return_value=result), self.assertRaises(ValueError):
                self.invoke(sha)
        self.kt.unlink()
        with self.assertRaises(FileNotFoundError):
            self.invoke(sha)
        self.assertEqual((self.here / "manifest.json").read_bytes(), original)

    def test_reference_stdout_is_bound_to_source_and_target(self):
        self.kt.write_bytes(b'fun box(): String { println(1); return "OK" }\r\n')
        digest = I.hashlib.sha256(self.kt.read_bytes()).hexdigest()
        with patch.dict(R.NATIVE_BOX_OUTPUT, {digest: b"1\nOK\n"}):
            self.assertEqual(R.mode_for(self.kt, self.kt.read_text()), ("box", b"1\nOK\n"))
            self.assertEqual(R.mode_for(self.kt, self.kt.read_text(), "jvm"), ("box", b"OK\n"))
            self.kt.write_bytes(self.kt.read_bytes().replace(b"\r", b""))
            self.assertEqual(R.mode_for(self.kt, self.kt.read_text()), ("box", b"OK\n"))

    def test_direct_run_respects_native_suite(self):
        path = self.cache / "native/native.tests/testData/box.kt"
        path.parent.mkdir(parents=True)
        path.write_bytes(self.kt.read_bytes())
        self.assertEqual(R.run_one(path, "/missing/compiler", 1, None, config="jvm")["status"], "SKIPPED_TARGET")

    def test_directives(self):
        for directive in ("// TARGET_BACKEND:", "// TARGET_BACKEND JVM", "// IGNORE_BACKEND: JVM,,JS"):
            self.assertIn("malformed", R.skip(directive + "\nfun box() = 1", "jvm")[1])
        self.assertIsNone(R.skip("// TARGET_BACKEND: JVM\n// IGNORE_BACKEND: NATIVE", "jvm"))
        self.assertIsNone(R.skip("// TARGET_BACKEND: JS_IR", "js"))
        self.assertIsNone(R.skip("// IGNORE_BACKEND: JS_IR JS_IR_ES6", "native"))
        self.assertEqual(R.skip("// IGNORE_BACKEND: JS_IR JS_IR_ES6", "js")[0], "SKIPPED_TARGET")
        self.assertIsNone(R.skip("// TARGET_BACKEND: WASM_WASI", "wasm"))
        self.assertEqual(R.skip("// TARGET_BACKEND: WASM_JS", "wasm")[0], "SKIPPED_TARGET")
        self.assertEqual(R.skip("// TARGET_BACKEND: NATIVE", "dotnet")[0], "SKIPPED_TARGET")
        self.assertEqual(R.skip("// IGNORE_BACKEND: ANY", "dotnet")[0], "SKIPPED_TARGET")

    def test_daily_check_outputs(self):
        out = self.base / "outputs"
        data = dict(commit=self.sha, counts={"added": 1}, fingerprint="abc")
        proc = subprocess.CompletedProcess([], 0, stdout=json.dumps(data))
        pr = {"number": 1, "author": {"login": "app/github-actions"}, "body": sync.MARKER + "<!-- inventory abc -->" + sync.END}
        with patch.dict(sync.os.environ, GITHUB_OUTPUT=str(out), GITHUB_REPOSITORY="org/test"), \
                patch.object(subprocess, "run", return_value=proc), patch.object(sync, "open_pr", return_value=pr), \
                contextlib.redirect_stdout(io.StringIO()):
            sync.check()
            self.assertFalse(out.exists())
            proc.returncode = 2
            sync.check()
            self.assertFalse(out.exists())
            pr["body"] = sync.MARKER + sync.END
            sync.check()
            self.assertIn("commit=" + self.sha, out.read_text())

    def test_improvement(self):
        result = I.compare({"bug": {"status": "MISCOMPILE"}},
                           {"bug": {"status": "PASS", "detail": "box"}}, {})
        self.assertEqual(result["fixed"], [("bug", "was MISCOMPILE")])
        self.assertFalse(result["lost"] or result["worse"])

    def test_sync_pr_ownership(self):
        pr = dict(headRefOid=self.sha, author=dict(login="app/github-actions"), body=sync.MARKER + sync.END)
        commits = [("41898282+github-actions[bot]@users.noreply.github.com", sync.TITLE + " " + self.sha)]
        self.assertEqual(sync.parent("base", None, None, []), "base")
        for existing in (None, pr):
            self.assertEqual(sync.parent("base", self.sha, existing, commits), self.sha)
        for unrelated in (dict(pr, body="unrelated"), dict(pr, body=sync.MARKER), dict(pr, headRefOid="different")):
            with self.assertRaises(ValueError):
                sync.parent("base", self.sha, unrelated, commits)
        with self.assertRaises(ValueError):
            sync.parent("base", self.sha, pr, [("other", "work")])

    def test_publish_matrix_without_running_fixtures(self):
        self.kt.write_bytes(b'fun box() = "OK"\n')
        (self.root / "jvm.kt").write_text("// TARGET_BACKEND: JVM\nfun box() = \"OK\"")
        sha = self.commit()
        summary = self.base / "summary.md"
        for label, commit in (("before", self.sha), ("after", sha)):
            (self.base / label).mkdir()
            for mode in R.MODES:
                data = dict(compiler="test", commit=commit, binary="a" * 64, mode=mode,
                            leak=mode in (*R.GC, "arc"), tests={"box/box/first.kt": dict(status="PASS", detail="box")})
                if label == "after":
                    data["tests"]["box/box/jvm.kt"] = dict(status="SKIPPED_TARGET", detail="JVM")
                (self.base / label / (mode + ".json")).write_text(json.dumps(data))
        with patch.dict(sync.os.environ, GITHUB_SHA="test"), patch.object(R, "run_many", side_effect=AssertionError):
            self.assertEqual(self.invoke(sha, "--from-results", str(self.base), "--summary", str(summary)), 0)
        self.assertIn("changed 1", summary.read_text())
        self.assertIn("| dotnet | after | 1 |", summary.read_text())
        self.assertIn("Exclusion lists\n\n- jvm: 1 added, 0 removed\n  - added `" + I.SOURCES[0][0] + "/jvm.kt`\n", summary.read_text())
        self.assertIn("| arc | before | 1 |", (self.here / "report.md").read_text())
        self.assertEqual((self.here / "box/box/first.kt").read_bytes(), self.kt.read_bytes())

    def test_report_only_mode(self):
        fake = self.base / "compiler"
        fake.write_bytes(b"version one")
        report = self.base / "results"
        args = ("--mode", "epoch", "--results", str(report), "--nkc", str(fake), "--leak-check")
        result = {"box/box/first.kt": dict(status="PASS", detail="box")}
        with patch.object(R, "run_many", return_value=result), patch.object(I, "publish", side_effect=AssertionError):
            self.assertEqual(self.invoke(self.sha, *args), 0)
        data = json.loads((report / "epoch.json").read_bytes())
        self.assertEqual(data["binary"], I.hashlib.sha256(fake.read_bytes()).hexdigest())
        self.assertEqual(data["tests"], result)
        self.assertTrue(data["leak"])
        self.assertFalse((report / "epoch.partial").exists())

        def change_binary(*args, **kwargs):
            fake.write_bytes(b"version two")
            return result

        with patch.object(R, "run_many", side_effect=change_binary), self.assertRaisesRegex(ValueError, "compiler changed"):
            self.invoke(self.sha, *args)

    def test_incomplete_matrix(self):
        data = {"mode": "epoch", "binary": "a" * 64, "compiler": "test", "commit": self.sha, "leak": True,
                "tests": {"test": {"status": "PASS", "detail": "box"}}}
        with patch.dict(sync.os.environ, GITHUB_SHA="test"), patch.object(R, "MODES", ("epoch",)):
            for phase in ("before", "after"):
                (self.base / phase).mkdir()
                (self.base / phase / "epoch.json").write_text(json.dumps(data))
            items = {"test": None}
            tests, rows = I.load_results(self.base, items, self.sha, items)
            self.assertEqual(tests, data["tests"])
            self.assertEqual(len(rows), 4)
            for invalid in (dict(data, tests={}), dict(data, compiler="other"), dict(data, binary="other"),
                            dict(data, tests={"test": {"status": "TIMEOUT", "detail": "run timeout"}})):
                (self.base / "after/epoch.json").write_text(json.dumps(invalid))
                with self.assertRaises(ValueError):
                    I.load_results(self.base, items, self.sha, items)

    def test_update_existing_pr_without_force(self):
        # Real git refs, local bare remote and a fake PR API. No credentials or network.
        checkout = self.base / "workspace"
        remote = self.base / "remote"
        root = checkout / sync.ROOT
        (root / "box").mkdir(parents=True)
        (root / "native").mkdir()
        for name in ("import.py", "report.md", "manifest.json", "exclude-js.txt", "box/a.kt", "native/b.kt"):
            (root / name).write_text("original")
        (checkout / "summary.md").write_text("status")
        real = sync.output
        prs = []
        writes = []

        def execute(*args):
            if args[0] == "git":
                return real(*args)
            if args[1:3] == ("pr", "list"):
                return json.dumps(prs)
            if args[1] == "api":
                self.assertTrue(args[-1].endswith(sync.END + "\nReview notes"))
            writes.append(args[1:3])
            return ""

        with contextlib.chdir(checkout), patch.object(sync, "output", execute):
            real("git", "init", "-q", "-b", "main")
            real("git", "init", "-q", "--bare", str(remote))
            real("git", "remote", "add", "origin", str(remote))
            real("git", "add", sync.ROOT)
            real("git", "-c", "user.name=Test", "-c", "user.email=test@example.org", "commit", "-qm", "base")
            real("git", "push", "-q", "origin", "main")
            base = real("git", "rev-parse", "HEAD")
            with patch.dict(sync.os.environ, GITHUB_SHA=base, GITHUB_REPOSITORY="org/test", GITHUB_RUN_ID="1"):
                (root / "manifest.json").write_text(json.dumps({"commit": self.sha}))
                sync.push()
                self.assertEqual(writes, [("pr", "create")])
                tip = real("git", "rev-parse", "origin/" + sync.BRANCH)
                prs.append(dict(headRefOid=tip, author=dict(login="app/github-actions"), body=sync.MARKER + sync.END + "\nReview notes",
                                number=1, baseRefName="main", headRepositoryOwner=dict(login="org")))
                (root / "manifest.json").write_text(json.dumps({"commit": "a" * 40}))
                sync.push()
                updated = real("git", "rev-parse", "origin/" + sync.BRANCH)
                self.assertEqual(real("git", "rev-parse", updated + "^"), tip)
                self.assertEqual(writes[-1], ("api", "-X"))
                prs[0]["headRefOid"] = updated
                sync.push()
                self.assertEqual(real("git", "rev-parse", "origin/" + sync.BRANCH), updated)
                self.assertEqual(writes.count(("pr", "create")), 1)
                # The PR is merged with a merge commit and its branch is kept.
                prs.clear()
                real("git", "reset", "-q", "--hard", base)
                real("git", "-c", "user.name=Test", "-c", "user.email=test@example.org", "merge", "-q", "--no-ff", "-m", "merge", updated)
                merged = real("git", "rev-parse", "HEAD")
                real("git", "push", "-q", "origin", "main")
            with patch.dict(sync.os.environ, GITHUB_SHA=merged, GITHUB_REPOSITORY="org/test", GITHUB_RUN_ID="2"):
                sync.push()
                self.assertEqual(writes.count(("pr", "create")), 1)
                (root / "manifest.json").write_text(json.dumps({"commit": "b" * 40}))
                sync.push()
                self.assertEqual(writes.count(("pr", "create")), 2)
                self.assertEqual(real("git", "rev-parse", "origin/" + sync.BRANCH + "^"), merged)

    def test_language_features_are_scoped_to_one_compile(self):
        key = "ZKOTLIN_COMPANION_BLOCKS"
        with patch.dict(R.os.environ, {key: "parent"}):
            for features, expected in [("+CompanionBlocks +CompanionExtensions", "1"),
                                       ("-CompanionBlocks", "0"), ("+Other", None)]:
                source = f'// LANGUAGE: {features}\nfun box() = "OK"\n'
                with patch.object(R.subprocess, "run", return_value=subprocess.CompletedProcess([], 1, "", "error")) as run:
                    R.run_one("box.kt", "compiler", 1, None, src=source)
                self.assertEqual((run.call_args.kwargs["env"] or {}).get(key), expected)
                self.assertEqual(R.os.environ[key], "parent")

    def test_runner_errors_are_not_crashes(self):
        result = R.run_many([("key", str(self.kt), None)], "/missing/compiler", 1, 1, None)
        self.assertEqual(result["key"]["status"], "INFRA")


if __name__ == "__main__":
    unittest.main()
