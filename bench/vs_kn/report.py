#!/usr/bin/env python3
"""Turns run.py's results.json into summary.csv and plain placeholder charts.

  report.py docs/benchmarks/results.json [more results.json ...] [--out-dir docs/benchmarks]

Several files (e.g. a supplementary zkotlinc-only run with another --gc, see run.py --zk-only) are merged into
the first one, which is rewritten with the merged results.

summary.csv: workload,toolchain,metric,unit,median,min,max,runs (one row per workload/toolchain/metric).
charts/<workload>.svg and .png: ZKotlin (every zkotlin* toolchain present) / Kotlin/Native ratio of the
median for the headline metrics (1.0 = parity, below 1.0 = ZKotlin smaller, i.e. faster / leaner).
charts/overview.svg and .png: geometric mean of those ratios across workloads that have both toolchains.
The final charts are specified in docs/benchmarks/CHARTS.md. Standard library only (no plotting dependency)."""
import argparse, csv, json, math, os, statistics, struct, zlib

ZK = "zkotlin"
KN = "kotlin-native"
HEADLINE = [("run_time", "run time"), ("peak_rss", "peak RSS"), ("avg_rss", "avg RSS"),
            ("compile_time", "compile time"), ("binary_size_stripped", "stripped size")]
# SVG layout (pixels)
WIDTH, ROW_H, LEFT, RIGHT, TOP, BOTTOM = 640, 34, 160, 90, 44, 34
BAR_H = 20
# The axis spans 0 .. max(ratio, AXIS_MIN_RATIO) so parity (1.0) is always visible.
AXIS_MIN_RATIO = 2.0
ZK_FASTER, ZK_SLOWER = "#2b7a3d", "#a33a2b"
# Overview bars use the same colors (ratio <= 1 is green).
OVERVIEW_METRICS = HEADLINE  # same five headline metrics


def summarize(rows):
    out = []
    for r in rows:
        v = r.get("values") or []
        if not v:
            continue
        out.append({"workload": r["workload"], "toolchain": r["toolchain"], "metric": r["metric"], "unit": r["unit"],
                    "median": statistics.median(v), "min": min(v), "max": max(v), "runs": len(v)})
    return out


def geo_mean(xs):
    return math.exp(sum(math.log(x) for x in xs) / len(xs))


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


def svg_chart(title, subtitle, ratios):
    n = len(ratios)
    h = TOP + n * ROW_H + BOTTOM
    span = max([AXIS_MIN_RATIO] + [x for _, x in ratios] or [AXIS_MIN_RATIO])
    plot_w = WIDTH - LEFT - RIGHT
    def sx(x): return LEFT + plot_w * x / span
    s = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{WIDTH}" height="{h}" font-family="sans-serif" font-size="12">',
         f'<rect width="{WIDTH}" height="{h}" fill="white"/>',
         f'<text x="{LEFT}" y="20" font-size="14" font-weight="bold">{_xml(title)}</text>',
         f'<text x="{LEFT}" y="36" fill="#555">{_xml(subtitle)}</text>']
    for i, (label, x) in enumerate(ratios):
        y = TOP + i * ROW_H
        color = ZK_FASTER if x <= 1 else ZK_SLOWER
        s.append(f'<text x="{LEFT - 8}" y="{y + BAR_H - 5}" text-anchor="end">{_xml(label)}</text>')
        s.append(f'<rect x="{LEFT}" y="{y}" width="{sx(x) - LEFT:.1f}" height="{BAR_H}" fill="{color}"/>')
        s.append(f'<text x="{sx(x) + 4:.1f}" y="{y + BAR_H - 5}">{x:.2f}x</text>')
    one = sx(1.0)
    s.append(f'<line x1="{one:.1f}" y1="{TOP - 4}" x2="{one:.1f}" y2="{TOP + n * ROW_H}" stroke="black" stroke-dasharray="4 3"/>')
    s.append(f'<text x="{one:.1f}" y="{h - 12}" text-anchor="middle">1.0</text>')
    s.append("</svg>")
    return "\n".join(s) + "\n", (WIDTH, h, ratios, span)


def _xml(s):
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


# 5x7 bitmap font for the placeholder PNGs (ASCII 32-126, bits top-to-bottom then left-to-right).
# Only the glyphs we draw (letters, digits, punctuation) are stored; missing glyphs are a blank 5-column gap.
_FONT = {
    ' ': 0, "'": 49152, '(': 1069340, ')': 7588560896, '*': 11334028842, '+': 2165277704, ',': 532480, '-': 2164392968, '.': 12384, '/': 6358032, '0': 16788908222, '1': 136306944, '2': 18944780514, '3': 14649811106, '4': 4561603096, '5': 15446663847, '6': 13039199422, '7': 815954049, '8': 14649812150, '9': 16797295750, ':': 884736, ';': 892928, '=': 5410982420, 'A': 33841890558, 'B': 14649812223, 'C': 9264193726, 'D': 16780386559, 'E': 17602602239, 'F': 287458559, 'G': 15723552958, 'H': 34108212351, 'I': 138403968, 'K': 17519936639, 'L': 17315143807, 'M': 34095694207, 'N': 34108146047, 'P': 1629635839, 'R': 18876876031, 'S': 13576070310, 'T': 272613505, 'V': 8389660703, 'W': 34158809215, 'X': 26617186915, 'Y': 815661571, 'Z': 18131085537, 'a': 32389802528, 'b': 15176114815, 'c': 143729208, 'd': 34235032120, 'e': 6619998776, 'f': 19037960, 'g': 16816318732, 'h': 32220709503, 'i': 136274432, 'j': 128983072, 'k': 143263871, 'l': 136306816, 'm': 32222610044, 'n': 32220709500, 'o': 15176114744, 'p': 3259271550, 'q': 33860913420, 'r': 8455292, 's': 8767482440, 't': 143728516, 'u': 33421271100, 'v': 7584354332, 'w': 33353502844, 'x': 18337764420, 'y': 16795182086, 'z': 18414383684
}
# Rebuild denser: actually use a compact standard 5x7 set generated below is error-prone.
# Rasterize text with a simple built-in 3x5 fallback when a glyph is missing.


def _glyph(ch):
    # 5 columns x 7 rows, bit 0 is top of the leftmost column.
    return _FONT.get(ch, 0)


def _text_size(s, scale):
    return (len(s) * 6) * scale, 7 * scale


def _blit_text(px, w, h, x, y, s, color, scale=1):
    for i, ch in enumerate(s):
        bits = _glyph(ch)
        for col in range(5):
            for row in range(7):
                on = (bits >> (col * 7 + row)) & 1
                if not on:
                    continue
                for dy in range(scale):
                    for dx in range(scale):
                        xx, yy = x + (i * 6 + col) * scale + dx, y + row * scale + dy
                        if 0 <= xx < w and 0 <= yy < h:
                            px[yy * w + xx] = color


def write_png(path, width, height, ratios, span, title, subtitle):
    """Placeholder PNG matching the SVG: green/red bars, a 1.0 line, median ratios as text."""
    w, h = width, height
    white, black, gray = (255, 255, 255), (0, 0, 0), (85, 85, 85)
    green, red = (43, 122, 61), (163, 58, 43)
    px = [white] * (w * h)

    def fill(x0, y0, x1, y1, color):
        x0, x1 = max(0, int(x0)), min(w, int(math.ceil(x1)))
        y0, y1 = max(0, int(y0)), min(h, int(math.ceil(y1)))
        for y in range(y0, y1):
            off = y * w
            for x in range(x0, x1):
                px[off + x] = color

    _blit_text(px, w, h, LEFT, 6, title[:80], black, 2)
    _blit_text(px, w, h, LEFT, 26, subtitle[:90], gray, 1)
    plot_w = WIDTH - LEFT - RIGHT
    def sx(x): return LEFT + plot_w * x / span
    for i, (label, x) in enumerate(ratios):
        y = TOP + i * ROW_H
        fill(LEFT, y, sx(x), y + BAR_H, green if x <= 1 else red)
        # right-align the label in the left margin
        lw = _text_size(label, 1)[0]
        _blit_text(px, w, h, LEFT - 8 - lw, y + 6, label, black, 1)
        _blit_text(px, w, h, int(sx(x)) + 4, y + 6, f"{x:.2f}x", black, 1)
    one = sx(1.0)
    for y in range(TOP - 4, TOP + len(ratios) * ROW_H):
        if (y // 3) % 2 == 0 and 0 <= int(one) < w:
            px[y * w + int(one)] = black
    label_w = _text_size("1.0", 1)[0]
    _blit_text(px, w, h, int(one) - label_w // 2, h - 18, "1.0", black, 1)

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    raw = b"".join(b"\x00" + b"".join(bytes(p) for p in px[y * w:(y + 1) * w]) for y in range(h))
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


def write_chart(dir_, name, title, subtitle, ratios):
    svg, (w, h, ratios, span) = svg_chart(title, subtitle, ratios)
    with open(os.path.join(dir_, f"{name}.svg"), "w") as f:
        f.write(svg)
    write_png(os.path.join(dir_, f"{name}.png"), w, h, ratios, span, title, subtitle)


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
    med = {(r["workload"], r["toolchain"], r["metric"]): r["median"] for r in summary}
    workloads = list(dict.fromkeys(r["workload"] for r in summary))
    charts = os.path.join(out_dir, "charts")
    os.makedirs(charts, exist_ok=True)
    zks = sorted({r["toolchain"] for r in summary if r["toolchain"].startswith(ZK)})
    subtitle = "placeholder; lower is better; 1.0 = parity with Kotlin/Native"
    for wl in workloads:
        ratios = []
        for zk in zks:
            suffix = "" if zk == ZK else f" ({zk[len(ZK) + 1:]})"
            ratios += [(label + suffix, med[(wl, zk, m)] / med[(wl, KN, m)]) for m, label in HEADLINE
                       if med.get((wl, KN, m)) and (wl, zk, m) in med]
        if ratios:
            write_chart(charts, wl, f"{wl}: ZKotlin / Kotlin/Native (median ratio)", subtitle, ratios)
    overview = []
    for m, label in OVERVIEW_METRICS:
        rats = [med[(wl, ZK, m)] / med[(wl, KN, m)] for wl in workloads
                if med.get((wl, KN, m)) and (wl, ZK, m) in med]
        if rats:
            overview.append((f"{label} (n={len(rats)})", geo_mean(rats)))
    if overview:
        write_chart(charts, "overview", "ZKotlin / Kotlin/Native (geometric mean of medians)",
                    subtitle + "; default epoch only, crashes omitted", overview)
    print(f"wrote summary.csv ({len(summary)} rows) and charts to {charts}")


if __name__ == "__main__":
    main()
