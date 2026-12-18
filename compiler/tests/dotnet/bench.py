#!/usr/bin/env python3
"""CLR13 measurements. Same sources each trial. No target ranking.

Compiles each workload for the CLR, a C# equivalent, the JVM, native, and JS.
Trials alternate targets. The report records compile phases (CLR only), process
time, cold and warm in-process calls (CLR and C#), RSS, allocation, GC counts,
and artifact bytes including the shared framework. A missing optional JS
toolchain is recorded and is not a pass. Stdlib only.

  bench.py [--rounds N] [--cases scalar,list] [--js-opt PATH] [--out report.json]
  bench.py --self-test
"""
import hashlib, json, os, platform, re, shutil, subprocess, sys, tempfile, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
sys.path.insert(0, HERE)
import pecheck  # noqa: E402

BENCH = os.path.join(HERE, "bench")
DEFAULT_NKC = os.path.join(ROOT, "compiler", "build", "zkotlinc.kexe")
RUNTIME = os.path.join(ROOT, "compiler", "runtime", "runtime.c")
NUGET = os.path.join(ROOT, "compiler", "runtime", "dotnet", "NuGet.Config")
CASES = ("scalar", "list")
ORDER = ("dotnet", "csharp", "jvm", "native", "js")
REQUIRED = ("dotnet", "csharp", "jvm", "native")
PHASES = ("frontend_ns", "lower_ns", "assemble_ns", "link_ns")
PHASE_RE = re.compile(r"^clr-phase ([a-z0-9_]+)=(\d+)$")
HOST_RE = re.compile(r"^clr-bench ([a-z0-9_]+)=(-?\d+)$")
TOOL_RE = re.compile(r"LLVM opt \d+\+|Zig GC bitcode missing|wasm32-wasi")


def scalar_text():
    mask = (1 << 64) - 1
    s = 0
    for i in range(1_000_000):
        s = (s + i * 1103515245 + 12345) & mask
    if s >= (1 << 63):
        s -= 1 << 64
    return str(s)


def list_text():
    return str(19999 * 20000 // 2)


EXPECT = {"scalar": (scalar_text() + "\n").encode(), "list": (list_text() + "\n").encode()}


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        h.update(f.read())
    return h.hexdigest()


def summarize(samples):
    xs = sorted(samples)
    n = len(xs)
    if n == 0:
        return None
    if n % 2:
        med = xs[n // 2]
    else:
        med = (xs[n // 2 - 1] + xs[n // 2]) // 2
    return {"n": n, "min": xs[0], "max": xs[-1], "median": med, "spread": xs[-1] - xs[0], "samples": list(samples)}


def parse_phases(text):
    found = {}
    for line in text.splitlines():
        m = PHASE_RE.match(line.strip())
        if m:
            found[m.group(1)] = int(m.group(2))
    return found


def parse_host(text):
    found = {}
    for line in text.splitlines():
        m = HOST_RE.match(line.strip())
        if m:
            found[m.group(1)] = int(m.group(2))
    return found


def read_rss(pid):
    path = f"/proc/{pid}/status"
    try:
        text = open(path, encoding="utf-8", errors="replace").read()
    except OSError:
        return None
    for key in ("VmHWM:", "VmRSS:"):
        for line in text.splitlines():
            if line.startswith(key):
                return int(line.split()[1]) * 1024
    return None


def peak_rss(proc):
    peak = None
    while True:
        got = read_rss(proc.pid)
        if got is not None:
            peak = got if peak is None else max(peak, got)
        if proc.poll() is not None:
            got = read_rss(proc.pid)
            if got is not None:
                peak = got if peak is None else max(peak, got)
            return peak
        time.sleep(0.002)


def launch(cmd, env, timeout, cwd):
    started = time.monotonic_ns()
    proc = subprocess.Popen(cmd, cwd=cwd, env=env, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    holder = {}

    def sample():
        holder["rss"] = peak_rss(proc)

    thread = threading.Thread(target=sample)
    thread.start()
    timed_out = False
    try:
        out, err = proc.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        timed_out = True
        proc.kill()
        out, err = proc.communicate()
    thread.join()
    return {
        "code": proc.returncode, "stdout": out, "stderr": err,
        "rss": holder.get("rss"), "ns": time.monotonic_ns() - started, "timeout": timed_out,
    }


def dir_bytes(path):
    total = 0
    files = {}
    for name in sorted(os.listdir(path)):
        full = os.path.join(path, name)
        if os.path.isfile(full):
            size = os.path.getsize(full)
            files[name] = size
            total += size
    return {"files": files, "total": total}


def tree_bytes(path):
    total = 0
    for root, dirs, files in os.walk(path):
        dirs[:] = [d for d in dirs if d != ".git"]
        for name in files:
            try:
                total += os.path.getsize(os.path.join(root, name))
            except OSError:
                pass
    return total


def framework(dotnet):
    proc = subprocess.run([dotnet, "--list-runtimes"], capture_output=True, text=True)
    chosen = None
    chosen_key = None
    for line in proc.stdout.splitlines():
        m = re.fullmatch(r"Microsoft\.NETCore\.App (10\.0\.(\d+)(?:-([\w.-]+))?) \[(.*)\]", line.strip())
        if not m:
            continue
        version, patch, prerelease, base = m.groups()
        # Compare patch levels numerically; a release sorts after its prereleases.
        suffix = tuple(
            (0, int(part)) if part.isascii() and part.isdecimal() else (1, part)
            for part in prerelease.split(".")
        ) if prerelease else ()
        key = (int(patch), prerelease is None, suffix)
        if chosen_key is None or key > chosen_key:
            chosen = (version, base)
            chosen_key = key
    if chosen is None:
        return {"version": None, "directory": None, "bytes": None}
    version, base = chosen
    directory = base if os.path.basename(base) == version else os.path.join(base, version)
    return {
        "version": version,
        "directory": directory,
        "bytes": tree_bytes(directory) if os.path.isdir(directory) else None,
    }


def compiler_env(dotnet):
    env = os.environ.copy()
    env["ZKOTLIN_RUNTIME"] = RUNTIME
    env["ZKOTLIN_CLR_PHASES"] = "1"
    env["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
    env["DOTNET_NOLOGO"] = "1"
    env["DOTNET_SKIP_FIRST_TIME_EXPERIENCE"] = "1"
    env["DOTNET"] = dotnet
    return env


def find_js_opt(explicit):
    if explicit:
        return explicit
    if os.path.isfile("/usr/lib/llvm-22/bin/opt"):
        return "/usr/lib/llvm-22/bin/opt"
    found = shutil.which("opt")
    if not found:
        return None
    proc = subprocess.run([found, "--version"], capture_output=True, text=True)
    match = re.search(r"LLVM version (\d+)", proc.stdout + proc.stderr)
    if match and int(match.group(1)) >= 22:
        return found
    return None


def compile_kotlin(nkc, env, target, src, output, js_opt):
    cmd = [nkc, "--target", target, src, "-o", output]
    if target == "js":
        cmd = [nkc, "--opt", js_opt, "--target", "js", src, "-o", output]
    return launch(cmd, env, 180, ROOT)


def compile_csharp(dotnet, env, src, out_dir):
    project = os.path.join(out_dir, "src")
    os.makedirs(project)
    shutil.copy(src, os.path.join(project, "Program.cs"))
    with open(os.path.join(project, "app.csproj"), "w", encoding="utf-8") as f:
        f.write("""<Project Sdk="Microsoft.NET.Sdk">
  <PropertyGroup>
    <OutputType>Exe</OutputType>
    <TargetFramework>net10.0</TargetFramework>
    <ImplicitUsings>enable</ImplicitUsings>
    <Nullable>enable</Nullable>
    <TreatWarningsAsErrors>true</TreatWarningsAsErrors>
    <NuGetAudit>false</NuGetAudit>
    <UseAppHost>false</UseAppHost>
    <AssemblyName>app</AssemblyName>
  </PropertyGroup>
</Project>
""")
    published = os.path.join(out_dir, "app")
    cmd = [dotnet, "build", os.path.join(project, "app.csproj"), "--configuration", "Release",
           "--disable-build-servers", "--nologo", "-o", published, "--configfile", NUGET]
    ran = launch(cmd, env, 180, project)
    ran["dll"] = os.path.join(published, "app.dll")
    ran["dir"] = published
    return ran


def build_host(dotnet, env, dest):
    cmd = [dotnet, "build", os.path.join(BENCH, "Host.csproj"), "--configuration", "Release",
           "--disable-build-servers", "--nologo", "-o", dest, "--configfile", NUGET]
    ran = launch(cmd, env, 180, BENCH)
    dll = os.path.join(dest, "Host.dll")
    if ran["code"] != 0 or not os.path.isfile(dll):
        err = (ran["stdout"] + ran["stderr"]).decode("utf-8", "replace")[-600:]
        raise SystemExit(f"measurement host failed to build: {err}")
    return dll


def trial(case, target, nkc, env, dotnet, host, js_opt, node):
    src = os.path.join(BENCH, case + (".cs" if target == "csharp" else ".kt"))
    digest = sha256(src)
    expect = EXPECT[case]
    row = {"target": target, "source_sha256": digest, "status": "fail", "detail": ""}
    if target == "js" and not node:
        row["status"] = "toolchain"
        row["detail"] = "node is not on PATH"
        return row
    if target == "js" and not js_opt:
        row["status"] = "toolchain"
        row["detail"] = "LLVM opt 22+ not found"
        return row
    parent = tempfile.mkdtemp(prefix="clr13-")
    try:
        out = os.path.join(parent, "out")
        os.makedirs(out)
        if target == "csharp":
            built = compile_csharp(dotnet, env, src, parent)
            output = built["dll"]
            produced = built["dir"]
        else:
            flag = {"dotnet": "dotnet", "jvm": "jvm", "native": "native", "js": "js"}[target]
            ext = {"dotnet": ".dll", "js": ".js"}.get(target, "")
            output = os.path.join(out, "app" + ext)
            built = compile_kotlin(nkc, env, flag, src, output, js_opt)
            produced = out
        row["compile_ns"] = built["ns"]
        stderr = built["stderr"].decode("utf-8", "replace")
        if built["timeout"] or built["code"] != 0 or not os.path.isfile(output):
            if target == "js" and TOOL_RE.search(stderr):
                row["status"] = "toolchain"
            row["detail"] = " ".join(stderr.split())[-300:] or f"compile exit {built['code']}"
            return row
        if target == "dotnet":
            phases = parse_phases(stderr)
            missing = [name for name in PHASES if name not in phases or phases[name] <= 0]
            row["phases"] = phases
            if missing:
                row["detail"] = "missing phases " + ",".join(missing)
                return row
            try:
                pecheck.validate(output, require_entry=True)
            except pecheck.CliError as e:
                row["detail"] = f"CLI {e}"
                return row
        row["bytes"] = dir_bytes(produced) if os.path.isdir(produced) else {
            "files": {os.path.basename(output): os.path.getsize(output)},
            "total": os.path.getsize(output),
        }
        if target in ("dotnet", "csharp"):
            cmd = [dotnet, host, os.path.abspath(output)]
            repeats = 2
        elif target == "js":
            cmd = [node, output]
            repeats = 1
        else:
            cmd = [output]
            repeats = 1
        ran = launch(cmd, env, 60, produced if os.path.isdir(produced) else out)
        row["process_ns"] = ran["ns"]
        row["rss_bytes"] = ran["rss"]
        if ran["timeout"] or ran["code"] != 0:
            row["detail"] = f"run exit {ran['code']} " + ran["stderr"].decode("utf-8", "replace")[-200:]
            return row
        if ran["stdout"] != expect * repeats:
            row["detail"] = f"stdout {ran['stdout'][:80]!r}"
            return row
        row["stdout_sha256"] = hashlib.sha256(ran["stdout"]).hexdigest()
        if target in ("dotnet", "csharp"):
            host_fields = parse_host(ran["stderr"].decode("utf-8", "replace"))
            need = [f"{side}_{name}" for side in ("cold", "warm")
                    for name in ("ns", "alloc", "g0", "g1", "g2", "working_set")]
            missing = [name for name in need if name not in host_fields]
            if missing:
                row["detail"] = "missing host fields " + ",".join(missing)
                return row
            row["host"] = host_fields
        row["status"] = "pass"
        row["detail"] = "ok"
        return row
    finally:
        shutil.rmtree(parent, ignore_errors=True)


def finish(report):
    failed = False
    for case, body in report["cases"].items():
        for target in ORDER:
            rows = [t for t in body["trials"] if t["target"] == target]
            bad = [t for t in rows if t["status"] == "fail" or (target in REQUIRED and t["status"] != "pass")]
            if bad:
                failed = True
            counts = {}
            for key in ("compile_ns", "process_ns", "rss_bytes"):
                samples = [t[key] for t in rows if t["status"] == "pass" and t.get(key) is not None]
                if samples:
                    counts[key] = summarize(samples)
            if rows and rows[0].get("phases"):
                for name in PHASES:
                    samples = [t["phases"][name] for t in rows if t["status"] == "pass" and name in t.get("phases", {})]
                    if samples:
                        counts[name] = summarize(samples)
            if rows and rows[0].get("host"):
                for name in rows[0]["host"]:
                    samples = [t["host"][name] for t in rows if t["status"] == "pass" and name in t.get("host", {})]
                    if samples:
                        counts[name] = summarize(samples)
            body["summary"][target] = counts
            status = rows[-1]["status"] if rows else "absent"
            medians = " ".join(f"{key}={value['median']}" for key, value in counts.items())
            print(f"{case} {target} {status} n={len(rows)} {medians}".rstrip(), flush=True)
    print("measurements recorded; this run does not rank targets", flush=True)
    return 1 if failed else 0


def self_test():
    assert scalar_text().lstrip("-").isdigit()
    assert list_text() == "199990000"
    assert EXPECT["list"] == b"199990000\n"
    stats = summarize([30, 10, 20])
    assert stats["min"] == 10 and stats["max"] == 30 and stats["median"] == 20 and stats["spread"] == 20
    assert summarize([10, 30])["median"] == 20
    phases = parse_phases("noise\nclr-phase frontend_ns=10\nclr-phase lower_ns=20\n")
    assert phases == {"frontend_ns": 10, "lower_ns": 20}
    host = parse_host("clr-bench cold_ns=5\nclr-bench warm_alloc=7\n")
    assert host == {"cold_ns": 5, "warm_alloc": 7}
    assert TOOL_RE.search("error: LLVM opt 22+ not found")
    assert not TOOL_RE.search("unknown name nope")
    from unittest.mock import patch

    runtimes = (
        "Microsoft.NETCore.App 9.0.19 [/dotnet]\n"
        "Microsoft.NETCore.App 10.0.10 [/dotnet]\n"
        "Microsoft.NETCore.App 10.0.10-rc.2 [/dotnet]\n"
        "Microsoft.NETCore.App 10.0.9 [/dotnet]\n"
    )
    with patch.object(subprocess, "run", return_value=subprocess.CompletedProcess([], 0, runtimes, "")):
        assert framework("dotnet")["version"] == "10.0.10"

    try:
        main(["--cases", ","])
    except SystemExit as error:
        assert str(error) == "--cases must select at least one benchmark"
    else:
        raise AssertionError("empty case list was accepted")
    print("bench self-test PASS")
    return 0


def main(argv):
    if "--self-test" in argv:
        return self_test()
    rounds = 2
    cases = list(CASES)
    js_opt = None
    out_path = None
    i = 0
    while i < len(argv):
        a = argv[i]
        if a == "--rounds":
            rounds = int(argv[i + 1]); i += 2
        elif a == "--cases":
            cases = [p for p in argv[i + 1].split(",") if p]; i += 2
        elif a == "--js-opt":
            js_opt = argv[i + 1]; i += 2
        elif a == "--out":
            out_path = argv[i + 1]; i += 2
        else:
            raise SystemExit(f"unknown argument {a}")
    if rounds < 2:
        raise SystemExit("--rounds must be at least 2")
    if not cases:
        raise SystemExit("--cases must select at least one benchmark")
    unknown = [c for c in cases if c not in EXPECT]
    if unknown:
        raise SystemExit("unknown case " + ",".join(unknown))
    nkc = os.environ.get("ZKOTLIN_NKC", DEFAULT_NKC)
    if not os.path.isfile(nkc):
        raise SystemExit(f"compiler missing: {nkc}")
    dotnet = shutil.which("dotnet")
    if not dotnet:
        raise SystemExit("dotnet SDK missing")
    if not shutil.which("java"):
        raise SystemExit("java missing")
    env = compiler_env(dotnet)
    js_opt = find_js_opt(js_opt)
    host_dir = tempfile.mkdtemp(prefix="clr13-host-")
    try:
        host = build_host(dotnet, env, host_dir)
        fw = framework(dotnet)
        sdk = subprocess.run([dotnet, "--version"], capture_output=True, text=True).stdout.strip()
        node = shutil.which("node")
        report = {
            "sdk": sdk,
            "framework": fw,
            "host": {"system": platform.system(), "machine": platform.machine()},
            "rounds": rounds,
            "order": list(ORDER),
            "node": node,
            "js_opt": js_opt,
            "note": (
                "Measurements from this process. Cold and warm figures are two entry calls "
                "in one process, after a full GC, for CLR and C# only. The first call includes "
                "the type initializer and JIT. JVM, native, and JS figures are whole-process "
                "times. This report does not rank the targets."
            ),
            "cases": {},
        }
        for case in cases:
            kt = sha256(os.path.join(BENCH, case + ".kt"))
            cs = sha256(os.path.join(BENCH, case + ".cs"))
            report["cases"][case] = {
                "kotlin_sha256": kt, "csharp_sha256": cs,
                "expect_sha256": hashlib.sha256(EXPECT[case]).hexdigest(),
                "trials": [], "summary": {},
            }
        for n in range(rounds):
            for case in cases:
                body = report["cases"][case]
                for target in ORDER:
                    row = trial(case, target, nkc, env, dotnet, host, js_opt, node)
                    row["round"] = n
                    if target == "csharp" and row["source_sha256"] != body["csharp_sha256"]:
                        row["status"] = "fail"
                        row["detail"] = "source checksum changed"
                    if target != "csharp" and row["source_sha256"] != body["kotlin_sha256"]:
                        row["status"] = "fail"
                        row["detail"] = "source checksum changed"
                    body["trials"].append(row)
                    print(f"round={n} case={case} target={target} status={row['status']} "
                          f"compile_ns={row.get('compile_ns', '')} process_ns={row.get('process_ns', '')}", flush=True)
        code = finish(report)
        text = json.dumps(report, indent=2, sort_keys=True) + "\n"
        if out_path:
            with open(out_path, "w", encoding="utf-8") as f:
                f.write(text)
        else:
            sys.stdout.write(text)
        return code
    finally:
        shutil.rmtree(host_dir, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
