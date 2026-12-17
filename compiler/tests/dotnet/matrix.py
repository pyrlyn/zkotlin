#!/usr/bin/env python3
"""CLR compatibility matrix.

Compiles the fixtures named in matrix.txt and prints one verdict per case:

  <target> PASS|UNSUPPORTED|MISCOMPILE|CRASH <name>

PASS: the program printed the expected bytes, exited 0, and its PE/CLI header is valid.
UNSUPPORTED: the compiler rejected it and published no DLL, runtimeconfig, deps.json, or PDB.
MISCOMPILE: it produced the wrong bytes, the wrong exit, or an artifact the verdict forbids.
CRASH: the compiler or dotnet aborted, or the CLI metadata is invalid.

A missing dotnet, a missing compiler, or a host outside the supported set fails the process.
Nothing is reported as skipped. Upstream sources are only read. Stdlib only.

  matrix.py [--nkc PATH] [--publish DIR]
  matrix.py --execute DIR [--dotnet PATH] [--target osx-x64 --runner "arch -x86_64"]
"""
import os, platform, re, shutil, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
sys.path.insert(0, HERE)
import pecheck  # noqa: E402

EXPECTED_FILE = os.path.join(HERE, "matrix.txt")
DEFAULT_NKC = os.path.join(ROOT, "compiler", "build", "zkotlinc.kexe")
UPSTREAM = os.path.join(ROOT, "compiler", "tests", "upstream", "box", "box")
GOLDEN = os.path.join(HERE)
VERDICTS = ("PASS", "UNSUPPORTED", "MISCOMPILE", "CRASH")
SUPPORTED = ("linux-x64", "linux-arm64", "osx-arm64", "osx-x64", "win-x64")

PROBES = {
    "probe-native": "external fun unsupportedNative(): Int\nfun main() { println(unsupportedNative()) }\n",
    "probe-custom": "class Mine(message: String?) : Exception(message)\nfun main() { throw Mine(\"x\") }\n",
}


def detect():
    system = platform.system()
    machine = platform.machine().lower()
    arch = "x64" if machine in ("x86_64", "amd64") else "arm64" if machine in ("aarch64", "arm64") else ""
    name = {"Linux": "linux", "Darwin": "osx", "Windows": "win"}.get(system, "")
    if name and arch:
        return f"{name}-{arch}"
    return None


def load_expected():
    rows = []
    for line in open(EXPECTED_FILE, encoding="utf-8"):
        line = line.split("#", 1)[0].strip()
        if not line:
            continue
        verdict, name = line.split(None, 1)
        if verdict not in VERDICTS:
            raise SystemExit(f"bad verdict in matrix.txt: {line}")
        rows.append((name, verdict))
    if len(rows) != len(dict(rows)):
        raise SystemExit("matrix.txt repeats a case")
    return rows


def slug(name):
    return re.sub(r"[^A-Za-z0-9._-]+", "__", name)


def source_for(name, work):
    """Return (kt path, expected stdout bytes). The kt path is never an upstream file we write."""
    if name in PROBES:
        path = os.path.join(work, slug(name) + ".kt")
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write(PROBES[name])
        return path, b""
    if name.startswith("up/"):
        rel = name[3:]
        upstream = os.path.join(UPSTREAM, rel)
        text = open(upstream, encoding="utf-8", errors="replace").read()
        if not re.search(r"fun\s+main\s*\(", text):
            text += "\nfun main() { println(box()) }\n"
        path = os.path.join(work, slug(name) + ".kt")
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write(text)
        return path, b"OK\n"
    path = os.path.join(GOLDEN, name + ".kt")
    if not os.path.isfile(path):
        raise SystemExit(f"unknown matrix case {name}")
    return path, open(path[:-3] + ".out", "rb").read()


def dotnet_env(dotnet, private):
    env = os.environ.copy()
    # A private runtime (the macOS x64 install) must win over the host SDK.
    # The setup-dotnet install is left alone: its muxer is often a symlink, and
    # pinning DOTNET_ROOT to that symlink's directory hides the real runtime.
    if private:
        env["DOTNET_ROOT"] = os.path.dirname(os.path.realpath(dotnet))
        env["DOTNET_MULTILEVEL_LOOKUP"] = "0"
    env["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
    env["DOTNET_NOLOGO"] = "1"
    env["DOTNET_SKIP_FIRST_TIME_EXPERIENCE"] = "1"
    env["ZKOTLIN_RUNTIME"] = os.path.join(ROOT, "compiler", "runtime", "runtime.c")
    return env


def run(cmd, env, timeout, cwd):
    try:
        return subprocess.run(cmd, cwd=cwd, env=env, timeout=timeout,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    except subprocess.TimeoutExpired as e:
        out = e.stdout or b""
        err = e.stderr or b""
        return subprocess.CompletedProcess(cmd, -1, out, err + b"\ntimeout")


def published(case_dir):
    names = ("app.dll", "app.runtimeconfig.json", "app.deps.json", "app.pdb")
    return [os.path.join(case_dir, n) for n in names if os.path.exists(os.path.join(case_dir, n))]


def check_cli(case_dir, require_entry):
    app = os.path.join(case_dir, "app.dll")
    pecheck.validate(app, require_entry=require_entry)
    for name in os.listdir(case_dir):
        if name.endswith(".dll") and name != "app.dll":
            pecheck.validate(os.path.join(case_dir, name), require_entry=False)


def classify_run(proc, case_dir, expected):
    if proc.returncode < 0:
        return "CRASH", "runtime aborted"
    try:
        check_cli(case_dir, require_entry=True)
    except pecheck.CliError as e:
        return "CRASH", f"invalid CLI header: {e}"
    if proc.returncode == 0 and proc.stdout == expected:
        return "PASS", "ok"
    if proc.returncode == 0:
        return "MISCOMPILE", f"stdout={proc.stdout[-120:]!r}"
    detail = f"exit={proc.returncode} stdout={proc.stdout[-120:]!r} stderr={proc.stderr[-120:]!r}"
    if proc.returncode >= 128:
        return "CRASH", detail
    return "MISCOMPILE", detail


def compile_case(name, expected_verdict, nkc, env, publish):
    parent = tempfile.mkdtemp(prefix="zkmatrix-")
    try:
        src, expected = source_for(name, parent)
        case = os.path.join(publish, slug(name)) if publish and expected_verdict == "PASS" else os.path.join(parent, "out")
        # Absolute: dotnet resolves a relative assembly path against cwd, which is this directory.
        case = os.path.abspath(case)
        os.makedirs(case, exist_ok=True)
        app = os.path.join(case, "app.dll")
        proc = run([nkc, "--target", "dotnet", src, "-o", app], env, 180, ROOT)
        if proc.returncode < 0:
            return "CRASH", "compiler aborted"
        if proc.returncode != 0:
            if published(case):
                return "MISCOMPILE", "compiler failed but published an artifact"
            err = (proc.stderr or proc.stdout).decode("utf-8", "replace").strip().splitlines()
            return "UNSUPPORTED", (err[0] if err else "compile rejected")[:200]
        if not os.path.isfile(app):
            return "CRASH", "compiler succeeded without a DLL"
        ran = run([env["DOTNET"], app], env, 60, case)
        verdict, detail = classify_run(ran, case, expected)
        if verdict == "PASS" and publish and expected_verdict == "PASS":
            with open(os.path.join(case, "expected.out"), "wb") as f:
                f.write(expected)
        return verdict, detail
    finally:
        # A published program lives beside the temp source, not inside it.
        shutil.rmtree(parent, ignore_errors=True)


def finish(target, counts, failed):
    print(f"{target} PASS={counts['PASS']} UNSUPPORTED={counts['UNSUPPORTED']} "
          f"MISCOMPILE={counts['MISCOMPILE']} CRASH={counts['CRASH']}", flush=True)
    return 1 if failed else 0


def main():
    args = sys.argv[1:]
    nkc = os.environ.get("NKC", DEFAULT_NKC)
    publish = None
    execute = None
    dotnet = shutil.which("dotnet")
    private_dotnet = False
    target = None
    runner = []
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--nkc":
            nkc = args[i + 1]; i += 2
        elif a == "--publish":
            publish = args[i + 1]; i += 2
        elif a == "--execute":
            execute = args[i + 1]; i += 2
        elif a == "--dotnet":
            dotnet = args[i + 1]; private_dotnet = True; i += 2
        elif a == "--target":
            target = args[i + 1]; i += 2
        elif a == "--runner":
            runner = args[i + 1].split(); i += 2
        else:
            raise SystemExit(f"unknown argument {a}")
    actual = detect()
    if target is None:
        target = actual
    if target not in SUPPORTED:
        print(f"UNSUPPORTED {platform.system()}-{platform.machine()}", file=sys.stderr)
        return 1
    if target != actual and not (target == "osx-x64" and actual == "osx-arm64" and runner):
        print(f"refusing to label {actual} as {target}", file=sys.stderr)
        return 1
    if runner:
        check = run(runner + ["uname", "-m"], os.environ.copy(), 20, ROOT)
        if check.returncode != 0 or check.stdout.strip() != b"x86_64":
            print(f"{target} CRASH runner is not x86_64", flush=True)
            return 1
    pecheck.self_test()
    if not dotnet or not os.path.isfile(dotnet):
        print("dotnet SDK missing", file=sys.stderr)
        print(f"{target} CRASH dotnet-missing", flush=True)
        return 1
    env = dotnet_env(dotnet, private_dotnet)
    env["DOTNET"] = dotnet
    counts = {v: 0 for v in VERDICTS}
    failed = False
    if execute is not None:
        execute = os.path.abspath(execute)
        manifest = os.path.join(execute, "manifest.txt")
        names = [ln.strip() for ln in open(manifest, encoding="utf-8") if ln.strip()]
        if not names:
            print("empty execution manifest", file=sys.stderr)
            return 1
        for name in names:
            verdict, detail = execute_case_cmd(os.path.join(execute, slug(name)), runner + [dotnet], env)
            counts[verdict] += 1
            print(f"{target} {verdict} {name}", flush=True)
            if verdict != "PASS":
                print(f"expected PASS for {name}, got {verdict}: {detail}", file=sys.stderr)
                failed = True
        return finish(target, counts, failed)
    if not os.path.isfile(nkc) or not os.access(nkc, os.X_OK):
        print(f"compiler missing: {nkc}", file=sys.stderr)
        print(f"{target} CRASH compiler-missing", flush=True)
        return 1
    rows = load_expected()
    if publish:
        publish = os.path.abspath(publish)
        if os.path.exists(publish):
            shutil.rmtree(publish)
        os.makedirs(publish)
    passed = []
    for name, want in rows:
        verdict, detail = compile_case(name, want, nkc, env, publish)
        counts[verdict] += 1
        print(f"{target} {verdict} {name}", flush=True)
        if verdict != want:
            print(f"expected {want} for {name}, got {verdict}: {detail}", file=sys.stderr)
            failed = True
        elif verdict == "PASS":
            passed.append(name)
    if publish and not failed:
        with open(os.path.join(publish, "manifest.txt"), "w", encoding="utf-8", newline="\n") as f:
            f.write("\n".join(passed) + "\n")
    return finish(target, counts, failed)


def execute_case_cmd(case, cmd, env):
    case = os.path.abspath(case)
    expected_path = os.path.join(case, "expected.out")
    if not os.path.isfile(expected_path):
        return "CRASH", "missing expected output"
    expected = open(expected_path, "rb").read()
    app = os.path.join(case, "app.dll")
    if not os.path.isfile(app):
        return "CRASH", "missing assembly"
    proc = run(cmd + [app], env, 60, case)
    return classify_run(proc, case, expected)


if __name__ == "__main__":
    sys.exit(main())
