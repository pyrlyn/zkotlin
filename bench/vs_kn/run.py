#!/usr/bin/env python3
"""ZKotlin (zkotlinc) vs stock Kotlin/Native on the same Kotlin sources (bench/kotlin + bench/cases/*/kotlin).

Linux only (reads /proc/<pid>/status). For every workload and toolchain it records:
  compile time and peak RSS of the compiler process tree, binary size (as built and stripped),
  run time reported by the program itself (nanos=...), process wall time, CPU time,
  peak RSS of the benchmark process (its own VmHWM, read at exit by the vmhwm.c LD_PRELOAD shim, so the
  runner's memory is not counted; ru_maxrss would inherit the forking Python process's RSS),
  average RSS (VmRSS sampled from /proc while it runs) and the checksum it prints.
Each compile gets a discarded warm-up first; each binary gets discarded warm-up runs. The two toolchains are
interleaved per repetition so slow drift of the machine affects both alike.

  run.py --zkotlinc compiler/build/zkotlinc.kexe --kn-cmd "kotlinc-native -target linux_arm64" \\
         --out docs/benchmarks/results.json

The zkotlinc environment (ZKOTLIN_RUNTIME, ZKOTLIN_GC_DIR, ZKOTLIN_GC_ZIG_LIB_DIR, NK_CC, NK_OPT) is set up like
bin/zkotlinc does; build the GC archives once first with `bin/zkotlinc --gc-libs-only`.
Then: report.py docs/benchmarks/results.json (summary.csv and placeholder charts)."""
import argparse, datetime, json, os, platform, re, shlex, shutil, statistics, subprocess, sys, time

HERE = os.path.dirname(os.path.abspath(__file__))
BENCH = os.path.dirname(HERE)
ROOT = os.path.dirname(BENCH)

COMPILE_WARMUPS = 1          # discarded compiles per workload and toolchain
COMPILE_RUNS = 3             # timed compiles
RUN_WARMUPS = 1              # discarded runs per binary
RUN_RUNS = 5                 # timed runs
RSS_SAMPLE_INTERVAL_S = 0.002
KIB = 1024
MIB = KIB * KIB
NS_PER_MS = 1_000_000
MS_PER_S = 1000
GNU_TIME = "/usr/bin/time"
KN_DEFAULT_FLAGS = "-opt"    # what bench/build.sh uses for Kotlin/Native

ZK = "zkotlin"
KN = "kotlin-native"


def workloads():
    """(name, source) for `sum` and every bench/cases/<name>/kotlin/Main.kt, sorted by name."""
    out = [("sum", os.path.join(BENCH, "kotlin", "Main.kt"))]
    for c in sorted(os.listdir(os.path.join(BENCH, "cases"))):
        src = os.path.join(BENCH, "cases", c, "kotlin", "Main.kt")
        if os.path.isfile(src):
            out.append((c, src))
    return out


def vm_rss_kib(pid):
    try:
        with open(f"/proc/{pid}/status") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    return int(line.split()[1])
    except (FileNotFoundError, ProcessLookupError):
        pass
    return None


def build_shim(cc):
    """Compiles vmhwm.c into the work directory; returns the .so path."""
    so = os.path.join(SCRATCH, "vmhwm.so")
    subprocess.run([cc, "-O2", "-shared", "-fPIC", os.path.join(HERE, "vmhwm.c"), "-o", so], check=True)
    return so


def run_hwm_kib(cmd, cwd, shim):
    """Runs cmd with the VmHWM shim; returns measure()'s tuple plus the program's VmHWM in KiB."""
    hwm_path = os.path.join(SCRATCH, "vmhwm.txt")
    if os.path.exists(hwm_path): os.remove(hwm_path)
    env = dict(os.environ, LD_PRELOAD=shim, VMHWM_OUT=hwm_path)
    res = measure(cmd, cwd=cwd, env=env, sample=True)
    hwm = None  # no report when the process died before its exit-time destructors ran
    if os.path.exists(hwm_path):
        with open(hwm_path) as f:
            hwm = int(f.read().split()[0])
    return res + (hwm,)


def compile_measured(cmd, cwd, env):
    """Runs a compile under GNU time (a small parent, so the forking runner's RSS is not inherited);
    returns measure()'s tuple plus the peak RSS in KiB of the largest process in the compiler's tree."""
    rss_path = os.path.join(SCRATCH, "compile_rss.txt")
    res = measure([GNU_TIME, "-f", "%M", "-o", rss_path, *cmd], cwd=cwd, env=env)
    with open(rss_path) as f:
        rss = int(f.read().split()[-1]) if res[-1] == 0 else 0
    return res + (rss,)


def measure(cmd, cwd=None, env=None, sample=False):
    """Runs cmd; returns (wall_s, rusage, stdout, stderr, rss_samples_kib, returncode)."""
    out_path = os.path.join(SCRATCH, "stdout.txt"); err_path = os.path.join(SCRATCH, "stderr.txt")
    with open(out_path, "wb") as fo, open(err_path, "wb") as fe:
        t0 = time.perf_counter()
        p = subprocess.Popen(cmd, cwd=cwd, env=env, stdout=fo, stderr=fe)
        samples = []
        while True:
            pid, status, ru = os.wait4(p.pid, os.WNOHANG)
            if pid:
                break
            if sample:
                r = vm_rss_kib(p.pid)
                if r is not None:
                    samples.append(r)
            time.sleep(RSS_SAMPLE_INTERVAL_S)
        wall = time.perf_counter() - t0
    p.returncode = os.waitstatus_to_exitcode(status)
    with open(out_path, errors="replace") as f: so = f.read()
    with open(err_path, errors="replace") as f: se = f.read()
    return wall, ru, so, se, samples, p.returncode


def sh(*cmd):
    try: return subprocess.run(cmd, capture_output=True, text=True, timeout=60).stdout.strip()
    except Exception: return ""


def zk_env(zkotlinc):
    env = dict(os.environ)
    env.setdefault("ZKOTLIN_RUNTIME", os.path.join(ROOT, "compiler", "runtime", "runtime.c"))
    env.setdefault("ZKOTLIN_GC_DIR", os.path.join(ROOT, "native", "gc", "c"))
    env.setdefault("ZKOTLIN_GC_ZIG_LIB_DIR", os.path.join(ROOT, "native", "gc", "zig", "zig-out", "lib"))
    env.setdefault("ZKOTLIN_GC_RUNTIME", "zig")
    return env


def strip_size(path, strip_tool):
    tmp = os.path.join(SCRATCH, "stripped")
    shutil.copyfile(path, tmp)
    subprocess.run([strip_tool, tmp], check=True)
    return os.path.getsize(tmp)


def main():
    global SCRATCH
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--zkotlinc", required=True, help="zkotlinc.kexe")
    ap.add_argument("--zk-flags", default="", help="extra zkotlinc flags (default: none, i.e. its defaults)")
    ap.add_argument("--kn-cmd", required=True, help="Kotlin/Native compiler command (may include -target ...)")
    ap.add_argument("--kn-flags", default=KN_DEFAULT_FLAGS)
    ap.add_argument("--kn-version", required=True, help="stock Kotlin/Native version, recorded in the results")
    ap.add_argument("--zk-kn-version", required=True, help="Kotlin/Native version zkotlinc itself was built with")
    ap.add_argument("--strip", default="llvm-strip")
    ap.add_argument("--work-dir", required=True, help="binaries and scratch files go here")
    ap.add_argument("--out", required=True)
    ap.add_argument("--only", nargs="*", help="workload subset")
    ap.add_argument("--note", default="")
    ap.add_argument("--zk-name", default=ZK, help="toolchain label for zkotlinc (e.g. zkotlin-perceus with --zk-flags)")
    ap.add_argument("--zk-only", action="store_true", help="run zkotlinc only (supplementary runs with other flags)")
    a = ap.parse_args()
    SCRATCH = os.path.abspath(a.work_dir); os.makedirs(SCRATCH, exist_ok=True)
    a.zkotlinc = os.path.abspath(a.zkotlinc)  # compiles run with cwd=bench/
    data = os.path.join(BENCH, "data", "words.txt")
    if not os.path.isfile(data):
        subprocess.run([sys.executable, os.path.join(BENCH, "gen_data.py")], check=True, stdout=subprocess.DEVNULL)
    zenv = zk_env(a.zkotlinc)
    shim = build_shim(os.environ.get("NK_CC", "cc"))
    zk = a.zk_name
    compilers = {zk: lambda src, out: [a.zkotlinc, *shlex.split(a.zk_flags), src, "-o", out]}
    if not a.zk_only:
        compilers[KN] = lambda src, out: [*shlex.split(a.kn_cmd), *shlex.split(a.kn_flags), src, "-o", out]
    envs = {zk: zenv, KN: dict(os.environ)}
    # Kotlin/Native appends .kexe to -o.
    exe_suffix = {zk: "", KN: ".kexe"}
    rows = []

    def add(w, tc, metric, unit, values, extra=None):
        r = {"workload": w, "toolchain": tc, "metric": metric, "unit": unit, "values": values}
        if extra: r.update(extra)
        rows.append(r)
        print(f"  {w:10} {tc:14} {metric:24} median={statistics.median(values) if values else None} {unit}", flush=True)

    def fail(w, tc, stage, rc, so, se):
        """Records a failed compile or run (kept in results.json; the workload goes on without it)."""
        msg = next((l.strip() for l in (se + "\n" + so).splitlines() if l.strip()), "")
        print(f"  FAILED {w} {tc} {stage} exit {rc}: {msg}", flush=True)
        failures.append({"workload": w, "toolchain": tc, "stage": stage, "exit": rc, "message": msg})

    failures = []
    sel = [x for x in workloads() if not a.only or x[0] in a.only]
    for w, src in sel:
        print(f"== {w}", flush=True)
        bins = {}
        comp = {tc: {"wall": [], "rss": []} for tc in compilers}
        for i in range(COMPILE_WARMUPS + COMPILE_RUNS):
            for tc, mk in compilers.items():
                out = os.path.join(SCRATCH, f"{tc}.{w}")
                wall, ru, so, se, _, rc, crss = compile_measured(mk(src, out), BENCH, envs[tc])
                if rc != 0:
                    fail(w, tc, "compile", rc, so, se); continue
                bins[tc] = out + exe_suffix[tc]
                if i >= COMPILE_WARMUPS:
                    comp[tc]["wall"].append(round(wall, 3)); comp[tc]["rss"].append(round(crss / KIB, 1))
        for tc in compilers:
            if tc not in bins: continue
            add(w, tc, "compile_time", "s", comp[tc]["wall"])
            add(w, tc, "compile_peak_rss", "MiB", comp[tc]["rss"])
            add(w, tc, "binary_size", "bytes", [os.path.getsize(bins[tc])])
            add(w, tc, "binary_size_stripped", "bytes", [strip_size(bins[tc], a.strip)])
        res = {tc: {k: [] for k in ("run", "wall", "cpu", "peak", "avg", "checksum")} for tc in compilers}
        for i in range(RUN_WARMUPS + RUN_RUNS):
            for tc in bins:
                wall, ru, so, se, samples, rc, hwm = run_hwm_kib([bins[tc]], BENCH, shim)
                m = re.search(r"nanos=(\d+)", so); cs = re.search(r"(?:sum|checksum)=(-?\d+)", so)
                if rc != 0 or not m or hwm is None:
                    fail(w, tc, "warm-up run" if i < RUN_WARMUPS else "run", rc, so, se); continue
                if i < RUN_WARMUPS:
                    continue
                r = res[tc]
                r["run"].append(round(int(m.group(1)) / NS_PER_MS, 3))
                r["wall"].append(round(wall * MS_PER_S, 3))
                r["cpu"].append(round((ru.ru_utime + ru.ru_stime) * MS_PER_S, 3))
                r["peak"].append(round(hwm / KIB, 2))
                r["avg"].append(round(statistics.mean(samples) / KIB, 2) if samples else round(hwm / KIB, 2))
                r["checksum"].append(cs.group(1) if cs else None)
        for tc in compilers:
            r = res[tc]
            if not r["run"]: continue
            add(w, tc, "run_time", "ms", r["run"])
            add(w, tc, "wall_time", "ms", r["wall"])
            add(w, tc, "cpu_time", "ms", r["cpu"])
            add(w, tc, "peak_rss", "MiB", r["peak"])
            add(w, tc, "avg_rss", "MiB", r["avg"])
            add(w, tc, "throughput", "runs/s", [round(MS_PER_S / v, 3) for v in r["run"]])
        sums = {tc: sorted(set(res[tc]["checksum"])) for tc in compilers}
        distinct = {tuple(v) for v in sums.values() if v}
        if len(distinct) > 1:
            print(f"  WARNING {w}: checksums differ {sums}", flush=True)
        rows.append({"workload": w, "toolchain": "all", "metric": "checksum", "unit": "", "values": [],
                     "checksums": sums, "checksums_match": len(distinct) == 1 and all(sums.values())})
        write(a, zenv, rows, failures)
    print("wrote", a.out)


def write(a, zenv, rows, failures):
    """Writes results.json (after every workload, so a later crash keeps what was measured)."""
    meta = {
        "date": datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"),
        "commit": sh("git", "-C", ROOT, "rev-parse", "HEAD") or None,
        "machine": platform.machine(), "kernel": platform.release(),
        "os": sh("sh", "-c", ". /etc/os-release && echo $PRETTY_NAME"),
        "cpus": os.cpu_count(),
        "mem_total": sh("sh", "-c", "grep MemTotal /proc/meminfo"),
        "toolchains": {
            a.zk_name: {"compiler": a.zkotlinc, "flags": a.zk_flags or "(defaults: clang -O3 -flto, mimalloc, zig epoch GC)",
                 "built_with_kotlin_native": a.zk_kn_version,
                 "clang": sh(os.environ.get("NK_CC", "clang"), "--version").splitlines()[0:1],
                 "opt": sh(os.environ.get("NK_OPT", "opt"), "--version").splitlines()[0:2],
                 "gc_runtime": zenv["ZKOTLIN_GC_RUNTIME"]},
            **({} if a.zk_only else {KN: {"version": a.kn_version, "command": a.kn_cmd, "flags": a.kn_flags}}),
        },
        "method": {"compile_warmups": COMPILE_WARMUPS, "compile_runs": COMPILE_RUNS, "run_warmups": RUN_WARMUPS,
                   "run_runs": RUN_RUNS, "rss_sample_interval_s": RSS_SAMPLE_INTERVAL_S,
                   "statistic": "median (min and max kept)",
                   "run_time": "nanos= printed by the program (timed region only)",
                   "peak_rss": "VmHWM of the benchmark process, read in-process at exit (vmhwm.c LD_PRELOAD shim)",
                   "avg_rss": "mean of VmRSS samples from /proc/<pid>/status while it runs",
                   "throughput": "1 / run_time (timed region executions per second)",
                   "compile_peak_rss": "GNU time %M of the compiler: largest single process in its tree",
                   "compile_time": "wall clock of one compiler invocation (source to linked binary)"},
        "note": a.note,
    }
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    with open(a.out, "w") as f:
        json.dump({"meta": meta, "results": rows, "failures": failures}, f, indent=1)


if __name__ == "__main__":
    main()
