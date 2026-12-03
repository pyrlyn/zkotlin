#!/usr/bin/env python3
"""Regenerate the ZKotlin vs Kotlin/Native 2.5.0 benchmark charts (Python standard library only).

    python3 docs/benchmarks/charts/zkotlin_charts.py [--no-png]

Reads docs/benchmarks/summary.csv (workload, toolchain, metric, unit, median, min, max, runs; written by
bench/vs_kn/report.py from results.json and results-perceus.json) and writes SVG + PNG next to this script:

    overview          geometric mean of the ZKotlin / Kotlin/Native ratio: run time, peak RSS, stripped size
    run-time          median run time per workload (ms, log scale), whisker = min to max
    run-time-ratio    ZKotlin / Kotlin/Native run time per workload, sorted, parity line at 1.0
    peak-rss          peak RSS (VmHWM) per workload (MiB)
    binary-size       stripped binary size per workload (KiB)

Toolchains (one fixed colour each): ZKotlin = accent, Kotlin/Native 2.5.0 = gray, and `zkotlin-perceus`
(`zkotlinc --gc perceus`, only bigheap, cycles and lru, where the default `epoch` collector crashes) = the
accent as a pale outlined bar with a "perceus" tag. Compile time is deliberately not charted: Kotlin/Native
ran under Rosetta 2, so the comparison would not be fair.

The look is defined by pyrlyn_style.py in this directory (shared by all Pyrlyn benchmark repositories). PNG
export needs Chrome/Chromium, rsvg-convert, resvg or cairosvg; without one only the SVG is written.
"""
import csv
import math
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from pyrlyn_style import BASE, OURS, Bar, Chart, Group, Panel, fmt_ratio, fmt_value, save_png  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.environ.get("BENCH_DIR") or os.path.dirname(HERE)  # docs/benchmarks (summary.csv)
OUT = os.environ.get("CHARTS_DIR") or HERE                    # where the charts are written
ZK, KN, PZ = "zkotlin", "kotlin-native", "zkotlin-perceus"
ZK_NAME, KN_NAME, PZ_NAME = "ZKotlin", "Kotlin/Native 2.5.0", "ZKotlin --gc perceus"
SUBTITLE = ("ZKotlin (zkotlinc defaults, epoch GC) vs Kotlin/Native 2.5.0 (kotlinc-native -opt). "
            "17 workloads, lower is better.")
ENV = "Lima VM zjit-bench, 2 vCPU / 4 GiB, Ubuntu 26.04 LTS aarch64"
FOOT_RUNS = ENV + "; median of 5 runs. Whisker: min to max."
FOOT_ENV = ENV + "; median of 5 runs."
FOOT_BUILD = ENV + "; one build per toolchain."
FOOT_PERCEUS = ("bigheap, cycles and lru crash with ZKotlin's default epoch GC (page bitmap, see README): "
                "their ZKotlin bars are the separate --gc perceus run, tagged perceus.")
FOOT_COMPILE = ("Compile time is not charted: Kotlin/Native ran under Rosetta 2, so it would not be a fair "
                "comparison.")


def load(path):
    d = {}
    with open(path, newline="") as f:
        for r in csv.DictReader(f):
            d[(r["workload"], r["toolchain"], r["metric"])] = (float(r["median"]), float(r["min"]), float(r["max"]),
                                                              int(r["runs"]))
    return d


def workloads(d):
    return list(dict.fromkeys(k[0] for k in d))


def resolved(d, wl, metric, scale=1.0):
    """(zkotlin entry or None, kotlin-native entry, perceus entry or None) with values scaled."""
    sc = lambda e: None if e is None else tuple(v * scale for v in e[:3]) + (e[3],)
    return sc(d.get((wl, ZK, metric))), sc(d.get((wl, KN, metric))), sc(d.get((wl, PZ, metric)))


def bar(entry, role, style="solid", tag=None, na="epoch GC crashed", whiskers=True):
    if entry is None:
        return Bar(None, role, na_text=na)
    med, lo, hi, runs = entry
    rng = whiskers and runs > 1 and hi > lo
    return Bar(med, role, style=style, tag=tag, lo=lo if rng else None, hi=hi if rng else None)


def grouped(d, metric, k, title, note, unit, **kw):
    """One group per workload: ZKotlin, Kotlin/Native, and (only where the default run is missing) perceus."""
    items = []
    for wl in workloads(d):
        zk, kn, pz = resolved(d, wl, metric, k)
        if kn is None:
            continue
        bars = [bar(zk, OURS), bar(kn, BASE)]
        if pz is not None and (zk is None or metric == "binary_size_stripped"):
            bars.append(bar(pz, OURS, "outline", tag="perceus"))
        items.append(Group(wl, bars))
    return Panel(title, note, items, unit=unit, bar_h=10, bar_gap=2, group_gap=10, **kw)


def chart(title, panel, footer, env=FOOT_RUNS, width=960, kn=True):
    legend = [(ZK_NAME, OURS)] + ([(KN_NAME, BASE)] if kn else []) + [(PZ_NAME, OURS, "outline")]
    c = Chart(title, SUBTITLE, legend=legend,
              footnote=[env] + footer + [FOOT_COMPILE], columns=1, width=width, kicker="ZKotlin \u00b7 benchmarks",
              aria=title)
    return c.add(panel)


def geo_mean(xs):
    return math.exp(sum(math.log(x) for x in xs) / len(xs))


def build_all(d):
    badge = "Badge: ZKotlin \u00f7 Kotlin/Native 2.5.0."
    out = {}

    # --- run time (log)
    p = grouped(d, "run_time", 1.0, "Run time", "Median of 5 runs \u00b7 lower is better",
                "milliseconds, log scale (bars start at 1 ms)", scale="log", whiskers="inline")
    out["run-time"] = chart("ZKotlin vs Kotlin/Native 2.5.0: run time", p, [badge, FOOT_PERCEUS])

    # --- run-time ratio, sorted, diverging from parity
    rows = []
    for wl in workloads(d):
        zk, kn, pz = resolved(d, wl, "run_time")
        if kn is None:
            continue
        if zk is not None:
            rows.append((zk[0] / kn[0], wl, False))
        elif pz is not None:
            rows.append((pz[0] / kn[0], wl, True))
    rows.sort()
    items = [Group(wl, [Bar(r, OURS, "outline" if pz else "solid", tag="perceus" if pz else None)]) for r, wl, pz in rows]
    p = Panel("Run time ratio", "ZKotlin \u00f7 Kotlin/Native 2.5.0 \u00b7 left of 1.0 means ZKotlin is faster", items,
              unit="ratio, log scale", fmt=fmt_ratio, bar_h=14, bar_gap=0, group_gap=8, badges=False, scale="log",
              log_steps=(1, 2, 5), origin=1.0)
    out["run-time-ratio"] = chart("ZKotlin vs Kotlin/Native 2.5.0: run time ratio", p, [FOOT_PERCEUS], env=FOOT_ENV,
                                  kn=False)

    # --- peak RSS (linear)
    p = grouped(d, "peak_rss", 1.0, "Peak RSS", "peak resident set of the benchmark process \u00b7 lower is better", "MiB",
                whiskers="inline")
    out["peak-rss"] = chart("ZKotlin vs Kotlin/Native 2.5.0: peak memory", p, [badge, FOOT_PERCEUS])

    # --- stripped binary size (KiB); perceus binaries are a different collector, shown tagged, never averaged in
    p = grouped(d, "binary_size_stripped", 1 / 1024.0, "Stripped binary size",
                "Stripped executable \u00b7 lower is better", "KiB")
    out["binary-size"] = chart("ZKotlin vs Kotlin/Native 2.5.0: stripped binary size", p,
                               [badge, "perceus binaries use another collector: tagged, never averaged with epoch sizes."],
                               env=FOOT_BUILD)

    # --- overview: geometric mean of the ratios over workloads where default ZKotlin and Kotlin/Native both ran
    metrics = [("run_time", "run time"), ("peak_rss", "peak RSS"), ("binary_size_stripped", "stripped size")]
    items = []
    for m, label in metrics:
        rats = []
        for wl in workloads(d):
            zk, kn, _ = resolved(d, wl, m)
            if zk and kn:
                rats.append(zk[0] / kn[0])
        items.append(Group(f"{label} (n={len(rats)})", [Bar(geo_mean(rats), OURS)]))
    p = Panel("Geometric mean of the ratio", "ZKotlin \u00f7 Kotlin/Native 2.5.0 \u00b7 left of 1.0 means ZKotlin is better",
              items, unit="ratio, log scale", fmt=fmt_ratio, bar_h=18, bar_gap=0, group_gap=14, badges=False,
              scale="log", log_steps=(1, 2, 5), origin=1.0)
    c = Chart("ZKotlin vs Kotlin/Native 2.5.0: overview", "ZKotlin (zkotlinc defaults, epoch GC) vs Kotlin/Native 2.5.0 "
              "(kotlinc-native -opt). Lower is better.", legend=[(ZK_NAME, OURS), (KN_NAME, BASE)],
              footnote=[FOOT_ENV + " Binary size: one build.", "Workloads where default ZKotlin and Kotlin/Native both finished; the three epoch "
                        "crashes are left out.", FOOT_COMPILE],
              columns=1, width=800, kicker="ZKotlin \u00b7 benchmarks", aria="ZKotlin vs Kotlin/Native 2.5.0 overview")
    out["overview"] = c.add(p)
    return out


def main(argv):
    d = load(os.path.join(BENCH, "summary.csv"))
    for name, ch in build_all(d).items():
        svg = os.path.join(OUT, name + ".svg")
        ch.save(svg)
        if "--no-png" not in argv:
            save_png(svg, os.path.join(HERE, name + ".png"))
        print("wrote", os.path.relpath(svg))


if __name__ == "__main__":
    main(sys.argv[1:])
