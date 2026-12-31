"""Daily workflow. Only the last step can push. It never checks out the sync branch."""
import importlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

I = importlib.import_module("import")
BRANCH = "sync/kotlin-tests"
ROOT = "compiler/tests/upstream"
MARKER = "<!-- official-kotlin-tests -->"
END = "<!-- /official-kotlin-tests -->"
TITLE = "test: sync official Kotlin fixtures"


def output(*args):
    return subprocess.check_output(args, text=True).strip()


def check():
    proc = subprocess.run([sys.executable, f"{ROOT}/import.py", "--check"], stdout=subprocess.PIPE)
    if proc.returncode not in (0, 2):
        raise SystemExit(1)
    data = json.loads(proc.stdout)
    print(data["commit"], data["counts"])
    if proc.returncode == 2:
        repo = os.environ["GITHUB_REPOSITORY"]
        pr = open_pr(repo)
        if pr and owned(pr) and f"<!-- inventory {data['fingerprint']} -->" in pr["body"].partition(END)[0]:
            print("Already proposed in PR", pr["number"])
            return
        with open(os.environ["GITHUB_OUTPUT"], "a") as out:
            print("commit=" + data["commit"], file=out)
            print("previous=" + I.PINNED_COMMIT, file=out)


def owned(pr):
    return (pr["author"]["login"] in ("app/github-actions", "github-actions[bot]")
            and pr["body"].startswith(MARKER) and pr["body"].count(END) == 1)


def parent(main, remote, pr, commits):
    if not remote:
        if pr:
            raise ValueError("open sync PR has no matching branch")
        return main
    if pr and (pr["headRefOid"] != remote or not owned(pr)):
        raise ValueError("sync PR is not owned by the workflow")
    # An interrupted run may have pushed but not created the PR yet.
    if not commits or any(author != "41898282+github-actions[bot]@users.noreply.github.com"
                          or not re.fullmatch(TITLE + r" [a-f0-9]{40}", subject)
                          for author, subject in commits):
        raise ValueError("refusing to update an unrelated branch")
    return remote


def open_pr(repo):
    prs = json.loads(output("gh", "pr", "list", "--repo", repo, "--head", BRANCH,
                            "--json", "number,headRefOid,headRepositoryOwner,baseRefName,author,body"))
    prs = [p for p in prs if p["headRepositoryOwner"]["login"] == repo.split("/")[0]]
    if len(prs) > 1 or any(p["baseRefName"] != "main" for p in prs):
        raise ValueError("unexpected sync PR")
    return prs[0] if prs else None


def push():
    main = os.environ["GITHUB_SHA"]
    repo = os.environ["GITHUB_REPOSITORY"]
    if output("git", "rev-parse", "HEAD") != main or output("git", "ls-remote", "origin", "refs/heads/main").split()[0] != main:
        raise ValueError("main moved during classification, retry")
    pr = open_pr(repo)
    ref = "refs/heads/" + BRANCH
    remote = output("git", "ls-remote", "origin", ref).split()
    commits = []
    if remote:
        output("git", "fetch", "--no-tags", "origin", ref)
        tip = output("git", "rev-parse", "FETCH_HEAD")
        if tip != remote[0]:
            raise ValueError("sync branch moved")
        base = output("git", "merge-base", main, tip)
        if base == tip and not pr:
            # The last PR was merged and its branch kept: start again from main, which is a fast-forward.
            remote = []
        elif output("git", "diff", "--name-only", base, main, "--", ROOT):
            raise ValueError(f"main changed the sync files, maintainer review needed (delete {BRANCH} if its PR was squashed)")
        else:
            log = output("git", "log", "--format=%ae%x09%s", f"{main}..{tip}")
            commits = [line.split("\t", 1) for line in log.splitlines()]
    previous = parent(main, remote[0] if remote else None, pr, commits)
    # Keep the existing branch's tree outside the generated paths. Never execute its files.
    if remote:
        output("git", "read-tree", previous)
    paths = ["import.py", "report.md", "manifest.json", "exclude-*.txt", "native", "box"]
    output("git", "add", "-A", "--", *(f"{ROOT}/{p}" for p in paths))
    tree = output("git", "write-tree")
    commit = json.loads(Path(ROOT, "manifest.json").read_bytes())["commit"]
    if tree != output("git", "rev-parse", previous + "^{tree}"):
        sha = output("git", "-c", "user.name=github-actions[bot]", "-c",
                     "user.email=41898282+github-actions[bot]@users.noreply.github.com",
                     "commit-tree", tree, "-p", previous, "-m", TITLE + " " + commit)
        output("git", "-c", "credential.helper=!gh auth git-credential", "push", "origin", sha + ":" + ref)
    elif not remote:
        return
    body = MARKER + "\n" + Path("summary.md").read_text()
    body += f"\nLinux x64 regression job — {os.environ.get('REGRESSION', 'unavailable')}\n"
    body += f"\n[Full per-test results](https://github.com/{repo}/actions/runs/{os.environ['GITHUB_RUN_ID']})\n"
    body += END
    if pr:
        body += pr["body"].partition(END)[2]
        output("gh", "api", "-X", "PATCH", f"repos/{repo}/pulls/{pr['number']}", "-f", "body=" + body)
    else:
        output("gh", "pr", "create", "--base", "main", "--head", BRANCH, "--title", TITLE, "--body", body)


if __name__ == "__main__":
    {"check": check, "push": push}[sys.argv[1]]()
