#!/usr/bin/env python3
"""Turns run.py's results.json into summary.csv and the charts.

  report.py docs/benchmarks/results.json [more results.json ...] [--out-dir docs/benchmarks]

Several files (e.g. a supplementary zkotlinc-only run with another --gc, see run.py --zk-only) are merged into
the first one, which is rewritten with the merged results.

summary.csv: workload,toolchain,metric,unit,median,min,max,runs (one row per workload/toolchain/metric).
charts/*.svg and .png: drawn from summary.csv by docs/benchmarks/charts/zkotlin_charts.py with the shared
pyrlyn_style.py (overview, run-time, run-time-ratio, peak-rss, binary-size; the spec is
docs/benchmarks/CHARTS.md). Standard library only (no plotting dependency); the PNGs need Chrome/Chromium,
rsvg-convert, resvg or cairosvg, otherwise only the SVGs are written."""
import argparse, csv, json, os, statistics, sys


def summarize(rows):
    out = []
    for r in rows:
        v = r.get("values") or []
        if not v:
            continue
        out.append({"workload": r["workload"], "toolchain": r["toolchain"], "metric": r["metric"], "unit": r["unit"],
                    "median": statistics.median(v), "min": min(v), "max": max(v), "runs": len(v)})
    return out


def merge(paths):
    """First file plus the results, failures and toolchains of the others; rewrites the first file."""
    with open(paths[0]) as f:
        data = json.load(f)
    for r in data["results"]:
        if r["metric"] == "checksum":
            r["toolchain"] = "all"
    for p in paths[1:]:
        with open(p) as f:
            extra = json.load(f)
        names = set(extra["meta"]["toolchains"])
        data["results"] = [r for r in data["results"] if r["toolchain"] not in names]
        for r in extra["results"]:
            if r["metric"] == "checksum":
                base = next((b for b in data["results"] if b["workload"] == r["workload"] and b["metric"] == "checksum"), None)
                if base:
                    base["checksums"].update(r["checksums"])
                    vals = {tuple(v) for v in base["checksums"].values() if v}
                    base["checksums_match"] = len(vals) == 1
                continue
            data["results"].append(r)
        data["failures"] = [x for x in data.get("failures", []) if x["toolchain"] not in names] + extra.get("failures", [])
        data["meta"]["toolchains"].update(extra["meta"]["toolchains"])
        data["meta"].setdefault("supplementary_runs", []).append(
            {"toolchains": sorted(names), "date": extra["meta"]["date"], "note": extra["meta"].get("note", "")})
    if len(paths) > 1:
        with open(paths[0], "w") as f:
            json.dump(data, f, indent=1)
    return data


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("results", nargs="+")
    ap.add_argument("--out-dir", default=None, help="default: directory of the first results.json")
    a = ap.parse_args()
    out_dir = a.out_dir or os.path.dirname(os.path.abspath(a.results[0]))
    data = merge(a.results)
    summary = summarize(data["results"])
    with open(os.path.join(out_dir, "summary.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["workload", "toolchain", "metric", "unit", "median", "min", "max", "runs"])
        w.writeheader(); w.writerows(summary)
    charts = os.path.join(out_dir, "charts")
    os.makedirs(charts, exist_ok=True)
    sys.path.insert(0, charts)
    os.environ["BENCH_DIR"] = out_dir
    os.environ["CHARTS_DIR"] = charts
    import zkotlin_charts
    zkotlin_charts.main([])
    print(f"wrote summary.csv ({len(summary)} rows) and charts to {charts}")


if __name__ == "__main__":
    main()
