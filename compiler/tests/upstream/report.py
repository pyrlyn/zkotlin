#!/usr/bin/env python3
"""Write report.md from manifest.json (counts, unsupported-feature roadmap, bugs). Kept tests are verbatim upstream."""
import collections, json, os
HERE = os.path.dirname(os.path.abspath(__file__))
m = json.load(open(os.path.join(HERE, "manifest.json")))
t = m["tests"]
L = [f"# Upstream Kotlin tests on ZKotlin compiler\n", f"Upstream: {m['repo']} @ `{m['commit']}`  ",
     f"Sources: {', '.join(m['sources'])}\n", "## Counts\n", "| status | tests |", "|---|---|"]
for k, v in sorted(m["counts"].items(), key=lambda x: -x[1]):
    L.append(f"| {k} | {v} |")
L += ["", f"Kept in tree (re-runnable with `run.py`): {sum(1 for v in t.values() if v['status']=='PASS')}\n",
      "## Unsupported features (roadmap, by test count)\n", "| feature | tests |", "|---|---|"]
for k, v in collections.Counter(v.get("category") for v in t.values() if v["status"] == "UNSUPPORTED").most_common(40):
    L.append(f"| {k} | {v} |")
L += ["", "## N/A reasons\n", "| reason | tests |", "|---|---|"]
for k, v in collections.Counter(v["detail"] for v in t.values() if v["status"] == "N/A").most_common():
    L.append(f"| {k} | {v} |")
L += ["", "This manifest records native epoch results. The daily workflow reports the other modes separately.",
      "The historical manifest omitted backend-specific paths. New inventories include their Git blob IDs.",
      "The checked-in fixtures are verbatim copies of native passes. See [the harness](README.md).\n"]
if "matrix" in m:
    matrix = m["matrix"]
    L += ["", "## Matched Linux x64 matrix", "",
          f"Before `{matrix['previous']}`, after `{m['commit']}`, compiler `{matrix['compiler']}`.", "",
          *matrix["rows"]]
L += ["", "## Bugs (MISCOMPILE / COMPILER_CRASH)\n", "Minimal repros in `bugs/`:\n"]
for f in sorted(os.listdir(os.path.join(HERE, "bugs"))):
    first = open(os.path.join(HERE, "bugs", f)).readline().strip("/ \n")
    L.append(f"- `bugs/{f}` — {first}")
L += ["", "Affected upstream tests:\n"]
for k, v in sorted(t.items()):
    if v["status"] in ("MISCOMPILE", "COMPILER_CRASH"):
        L.append(f"- {v['status']} `{k}` — {(v['detail'].splitlines() or [''])[0][:120]}")
open(os.path.join(HERE, "report.md"), "w").write("\n".join(L) + "\n")
