#!/usr/bin/env python3
"""Run upstream Kotlin tests (compiler/tests/upstream/{box,native}) on ZKotlin compiler.

Modes:
  box     file defines `fun box(): String`; a driver `fun main() { println(box()) }` is appended,
          pass = exact stdout (normally "OK" and newline) and exit 0.
  golden  native test with `main` and a sibling `<name>.out`; pass = stdout equals the .out file.

Usage: run.py [--nkc PATH] [--jobs N] [--timeout S] [--cflags F] [--json OUT] [paths...]
With no paths, runs every .kt under box/ and native/ (the tests that are kept because they pass).
Python stdlib only.
"""
from pathlib import Path
import hashlib
import shutil
import argparse, concurrent.futures as cf, json, os, re, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "dotnet"))
import pecheck

REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
DEFAULT_NKC = os.path.join(REPO, "compiler", "build", "zkotlinc.kexe")
RUNTIME = os.path.join(REPO, "compiler", "runtime", "runtime.c")
TMP = os.path.join(REPO, "compiler", "build", "upstream-tmp")
DRIVER = "\nfun main() { println(box()) }\n"

GC = ("epoch", "perceus", "incremental", "compact", "rc")
MODES = (*GC, "arc", "jvm", "dotnet", "js", "wasm")
BACKENDS = {
    "native": {"NATIVE"}, "jvm": {"JVM", "JVM_IR"}, "js": {"JS", "JS_IR", "JS_IR_ES6"},
    "wasm": {"WASM", "WASM_WASI"}, "dotnet": set(),
}
DIRECTIVE = re.compile(r"^//[ \t]*(TARGET_BACKEND|IGNORE_BACKEND(?:_K2)?|DONT_TARGET_EXACT_BACKEND)\b(.*)$", re.M)

NA_PATTERNS = [
    (r"^//\s*WITH_REFLECT", "WITH_REFLECT"),
    (r"^//\s*WITH_COROUTINES", "WITH_COROUTINES"),
    (r"^//\s*FULL_JDK", "FULL_JDK"),
    (r"^//\s*JVM_TARGET", "JVM_TARGET"),
    (r"^//\s*(FILE|MODULE):", "multi-file/module test"),
    (r"^//\s*(EXPECT_ACTUAL_LINKER|MULTIPLATFORM)", "multiplatform"),
    (r"^\s*import\s+(java|javax|kotlin\.jvm|kotlin\.reflect|kotlinx\.cinterop|kotlin\.native\.concurrent|platform)\.", "platform/reflect import"),
    (r"^\s*@file:Jvm", "JVM file annotation"),
    (r"^//\s*(EXPECTED_OUTPUT|OUTPUT_DATA_FILE|INPUT_DATA_FILE|FREE_COMPILER_ARGS|KIND|PROGRAM_ARGS|ENTRY_POINT)", "native test-runner directive"),

]
NA_RE = [(re.compile(p, re.M), why) for p, why in NA_PATTERNS]

# Compiler error message -> feature bucket (first match wins). Messages are normalised first.
FEATURE_RULES = [
    (r"\w*(Exception|Error)'\)?$|AssertionError", "exceptions"),
    (r"top-level token \(at '(val|var)'\)", "top-level properties"),
    (r"at '(step|downTo|until)'|ranges are only", "ranges (step/downTo/until, ranges as values)"),
    (r"class bodies are not supported", "class bodies / constructors"),
    (r"unknown (function|name) '(assert\w*|fail)'", "stdlib: kotlin.test asserts"),
    (r"unknown name '(break|continue)'", "break / continue"),
    (r"needs an explicit return type", "type inference (expression bodies)"),
    (r"expected identifier \(at '\('\)", "lambdas / function types / references"),
    (r"expected '\(' \(at '\.'\)", "extension functions"),
    (r"top-level token \(at ':'\)", "inheritance (open/abstract/sealed)"),
    (r"expected identifier \(at '='\)", "default arguments"),
    (r"expected identifier \(at '\['\)", "destructuring declarations"),
    (r"unknown escape", "strings / templates"),
    (r"unknown type '?(U\w+|Any\??|Double|Float|Long|Byte|Short|Char\w*|\w*Array)'?", "types: {0}"),
    (r"at '<'|at '>'|type parameter|generic", "generics"),
    (r"at '->'|lambda|function type|at '::'", "lambdas / function types / references"),
    (r"at 'is'|at 'as'|at '!is'|at 'as\?'", "type checks / casts (is, as)"),
    (r"at 'try'|at 'throw'|at 'catch'|exception", "exceptions"),
    (r"at '\?'|at '\?\.'|at '\?:'|at '!!'|nullable|null", "nullable types"),
    (r"at 'object'|companion", "objects / companion objects"),
    (r"at 'enum'|enum", "enum classes"),
    (r"at 'interface'|interface", "interfaces"),
    (r"at 'open'|at 'abstract'|at 'override'|at 'sealed'|super|inherit", "inheritance (open/abstract/sealed)"),
    (r"at 'data'|data class", "data classes"),
    (r"at 'inline'|at 'value'|@JvmInline|inline class|value class", "inline/value classes"),
    (r"at 'package'|at 'import'", "package/import declarations"),
    (r"at '@'|annotation", "annotations"),
    (r"at 'when'|when", "when expressions"),
    (r"at 'operator'|at 'infix'|operator", "operator/infix functions"),
    (r"at 'vararg'|vararg", "varargs"),
    (r"at 'private'|at 'internal'|at 'protected'|at 'public'|at 'const'|at 'lateinit'|at 'tailrec'|modifier", "modifiers (private/const/lateinit/...)"),
    (r"at 'get'|at 'set'|at 'by'|getter|setter|delegat", "property accessors / delegation"),
    (r"at 'typealias'", "typealias"),
    (r"at '\$'|template|string", "strings / templates"),
    (r"at 'do'|at 'break'|at 'continue'|label|at 'this@'|@'", "loops / labels"),
    (r"at '\{'|at 'class'|class body|constructor|at 'init'", "class bodies / constructors"),
    (r"at 'fun'|local fun|extension", "local / extension functions"),
    (r"unknown method '([^']+)'|no method '([^']+)'", "stdlib API: {0}"),
    (r"unknown (name|function|type|class) '([^']+)'", "unknown {1} (stdlib API / unsupported decl)"),
    (r"type mismatch|expected type|cannot assign|incompatible", "type inference / mismatch"),
    (r"(at '[^']*')", "other syntax ({0})"),
]

def directives(src):
    for name, rest in DIRECTIVE.findall(src):
        match = re.fullmatch(r"\s*:\s*([A-Z][A-Z0-9_]*(?:(?:\s*,\s*|\s+)[A-Z][A-Z0-9_]*)*)\s*", rest)
        if not match:
            raise ValueError(f"malformed directive: {name}{rest}")
        yield name, set(re.split(r"[,\s]+", match[1]))


def target_backends(src):
    return sorted({b for name, values in directives(src) if name == "TARGET_BACKEND" for b in values})


def skip(src, target, only=None):
    try:
        targets = target_backends(src)
    except ValueError as e:
        return "N/A", str(e)
    allowed = BACKENDS[target] | {"ANY"}
    if only and only != target:
        return "SKIPPED_TARGET", f"{only} suite"
    if targets and allowed.isdisjoint(targets):
        return "SKIPPED_TARGET", "targets: " + ", ".join(targets)
    for name, values in directives(src):
        if name != "TARGET_BACKEND" and values & allowed:
            return "SKIPPED_TARGET", name + ": " + ", ".join(sorted(values & allowed))
    if target == "native" and re.search(r"^//[ \t]*(IGNORE_NATIVE|DISABLE_NATIVE)", src, re.M):
        return "N/A", "native disabled"
    for rx, why in NA_RE:
        if target == "jvm" and why in ("FULL_JDK", "JVM_TARGET", "JVM file annotation", "platform/reflect import"):
            continue
        if rx.search(src):
            return "N/A", why
    return None


# Kotlin/Native 2.4.21, with DRIVER. Match the complete stream only for the
# exact upstream bytes. A modified fixture needs a fresh reference run.
BOX_OUTPUT = {
    # box/controlStructures/kt513.kt
    "cd1590efcf53cc710e1946d500362d3821741b8b01495a38f78aecacab59b253": (
        b"[1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, "
        b"1, 2, 3, 4, 5, 6, 7, 8, 9, 10]\nOK\n"
    ),
}
NATIVE_BOX_OUTPUT = {
    # native.tests/codegen/signExtension/negativeByteAndShort.kt
    "4b83afb2e27dd888dcf4a7f532ee77b18cf76f706f00f13abf318c2a38244fe3": b"-1\nOK\n",
}


def mode_for(path, src, target="native"):
    if re.search(r"^\s*fun\s+box\s*\(\s*\)", src, re.M):
        expected = b"OK\n"
        if "println(" in src:
            digest = hashlib.sha256(Path(path).read_bytes()).hexdigest()
            expected = BOX_OUTPUT.get(digest, expected)
            if target == "native":
                expected = NATIVE_BOX_OUTPUT.get(digest, expected)
        return "box", expected
    out = os.path.splitext(path)[0] + ".out"
    if re.search(r"^\s*fun\s+main\s*\(", src, re.M) and os.path.exists(out):
        return "golden", Path(out).read_bytes()
    return None, None

def normalise(msg):
    m = msg.strip().splitlines()[0] if msg.strip() else ""
    m = re.sub(r"^\S+\.kt:\s*", "", m)
    m = re.sub(r"error:\s*line \d+:\s*", "", m)
    return m

def feature_bucket(msg):
    m = normalise(msg)
    for rx, name in FEATURE_RULES:
        mm = re.search(rx, m, re.I)
        if mm:
            if "{" in name:
                groups = [g for g in mm.groups() if g] or [""]
                try:
                    return name.format(*groups, *groups)
                except IndexError:
                    return name
            return name
    return "other: " + m[:60]

def path_target(path):
    """Apply the same suite boundary when running selected files directly."""
    name = Path(path).resolve().as_posix()
    if "/native/native.tests/" in name or "/native/backend.native/" in name or "/kotlin-native/backend.native/tests/" in name:
        return "native"
    if "/js/js.translator/testData/box/" in name or "/upstream/box/js/" in name:
        return "js"
    for directory, target in (("boxJvm", "jvm"), ("boxModernJdk", "jvm"),
                              ("boxWasmWasi", "wasm"), ("boxWasmJsInterop", "wasm")):
        if f"/{directory}/" in name:
            return target
    return None


def run_one(path, nkc, timeout, cflags, src=None, config="epoch", leak=False, only=None):
    if src is None:
        src = Path(path).read_text(encoding="utf-8")
        only = only or path_target(path)
    target = "native" if config in (*GC, "arc") else config
    reason = skip(src, target, only)
    if reason:
        return {"status": reason[0], "detail": reason[1]}
    src = src.replace("OPTIONAL_JVM_INLINE_ANNOTATION", "@JvmInline" if target == "jvm" else "")
    # CHECK_TYPE_WITH_EXACT: the upstream harness adds these helpers (exact-type checks are compile-time only).
    if re.search(r"^//\s*CHECK_TYPE_WITH_EXACT\b", src, re.M):
        src += "\nfun <T> checkExactType(expr: T) {}\nfun <T> checkTypeEquality(reference: T, expr: T) {}\n"
    mode, expected = mode_for(path, src, target)
    if mode is None:
        return {"status": "N/A", "detail": "no oracle (no box() and no .out)"}
    for tool in {"js": ["node"], "wasm": ["node"], "dotnet": ["dotnet"], "jvm": ["java", "javac", "jar"]}.get(target, []):
        if not shutil.which(tool):
            return {"status": "INFRA", "detail": "missing " + tool}
    os.makedirs(TMP, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="nkup", dir=TMP) as td:
        kt = os.path.join(td, "t.kt")
        extension = {"dotnet": ".dll", "js": ".js", "wasm": ".wasm", "jvm": ".jar"}.get(target, "")
        exe = os.path.join(td, "app" + extension)
        with open(kt, "w", encoding="utf-8") as f:
            f.write(src + (DRIVER if mode == "box" and not re.search(r"^\s*fun\s+main\s*\(", src, re.M) else ""))
        cmd = [nkc, kt, "-o", exe, "--runtime", RUNTIME, "--target=" + target]
        if config in GC:
            cmd.append("--gc=" + config)
        elif config == "arc":
            cmd.append("--memory=arc")
        if cflags:
            cmd += ["--cflags", cflags]
        if leak:
            cmd += ["--leak-check"]
        # Pass the language setting to the compiler without changing the source or process environment.
        env = None
        for features in re.findall(r"^//[ \t]*LANGUAGE:[ \t]*(.*)$", src, re.M):
            for feature in features.split():
                if feature in ("+CompanionBlocks", "-CompanionBlocks"):
                    env = dict(os.environ, ZKOTLIN_COMPANION_BLOCKS="1" if feature[0] == "+" else "0")
        try:
            c = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, errors="replace", env=env)
        except subprocess.TimeoutExpired:
            return {"status": "TIMEOUT", "detail": "compile timeout"}
        err = (c.stderr + c.stdout).strip().replace(td, "<tmp>").replace(REPO, "<repo>")
        if target == "dotnet" and c.returncode and any(Path(td).glob("app.*")):
            return {"status": "MISCOMPILE", "detail": "published CLR output after rejection"}
        if c.returncode == 0 and not os.path.isfile(exe):
            return {"status": "COMPILER_CRASH", "detail": "success without output"}
        if c.returncode != 0 or not os.path.exists(exe):
            if re.search(r"No space left|not found on PATH|SDK 10 is required|LLVM opt .*not found|mimalloc not found|archive missing|missing .*archive|cannot execute|which cannot read its IR|not found next to", err, re.I):
                return {"status": "INFRA", "detail": err[:400]}
            if not err or "clang failed" in err or ".ll:" in err or c.returncode < 0 or "kfun:" in err or "Uncaught Kotlin exception" in err:
                return {"status": "COMPILER_CRASH", "detail": err[:400] or f"exit={c.returncode} without a message"}
            return {"status": "UNSUPPORTED", "detail": normalise(err)[:300], "feature": feature_bucket(err)}
        if target == "dotnet":
            try:
                pecheck.validate(exe, require_entry=True)
            except pecheck.CliError as e:
                return {"status": "COMPILER_CRASH", "detail": f"invalid PE: {e}"}
        # The JVM artifact has a launcher carrying the required JDK options.
        launch = {"js": ["node"], "dotnet": ["dotnet"],
                  "wasm": ["node", "--no-warnings", os.path.join(REPO, "bench/wasm/run.mjs")]}
        try:
            r = subprocess.run(launch.get(target, []) + [exe], capture_output=True, timeout=timeout, cwd=td)
        except subprocess.TimeoutExpired:
            return {"status": "TIMEOUT", "detail": "run timeout"}
        out = r.stdout
        ok = out == expected
        stderr = r.stderr.decode(errors="replace")
        if ok and leak and "leak-check: FAIL" in stderr:
            return {"status": "LEAK", "detail": " ".join(l for l in stderr.splitlines() if "leak-check" in l and "live=0" not in l)[:300]}
        if ok and r.returncode == 0:
            if leak and "leak-check: OK" not in stderr:
                return {"status": "LEAK", "detail": " ".join(l for l in stderr.splitlines() if "leak-check" in l and "live=0" not in l)[:300]}
            return {"status": "PASS", "detail": mode}
        diagnostic = stderr.replace(td, "<tmp>").replace(REPO, "<repo>")
        diagnostic = "\n".join(l for l in diagnostic.splitlines() if not l.startswith(("leak-check:", "region:")))
        return {"status": "MISCOMPILE", "detail": f"exit={r.returncode} stdout={out[-200:]!r} stderr={diagnostic[-200:]!r}"}

def run_many(items, nkc, jobs, timeout, cflags, progress=True, config="epoch", leak=False, callback=None):
    """items: list of (key, path, src_or_None). Returns {key: result}."""
    res = {}
    with cf.ThreadPoolExecutor(jobs) as ex:
        futs = {ex.submit(run_one, p, nkc, timeout, cflags, s, config, leak, *only): k for k, p, s, *only in items}
        for i, f in enumerate(cf.as_completed(futs), 1):
            k = futs[f]
            try:
                res[k] = f.result()
            except Exception as e:  # runner bug, not a test result
                res[k] = {"status": "INFRA", "detail": f"runner error: {e}"}
            if callback:
                callback(k, res[k])
            if progress and i % 200 == 0:
                print(f"  {i}/{len(items)}", file=sys.stderr, flush=True)
    return res

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--nkc", default=os.environ.get("NKC", DEFAULT_NKC))
    ap.add_argument("--jobs", type=int, default=6)
    ap.add_argument("--timeout", type=float, default=30)
    ap.add_argument("--cflags", default=None)
    ap.add_argument("--json")
    ap.add_argument("--mode", choices=MODES, default="epoch")
    ap.add_argument("--leak-check", action="store_true", help="compile with --leak-check; a passing test that leaks is LEAK")
    ap.add_argument("--baseline", help="file of known non-PASS results ('STATUS path' lines): exit 0 unless a test is "
                    "worse than its baseline entry (tests now passing are reported, not failed)")
    ap.add_argument("--write-baseline", help="write the non-PASS results of this run as a baseline file")
    ap.add_argument("paths", nargs="*")
    a = ap.parse_args()
    if a.leak_check and a.mode not in (*GC, "arc"):
        ap.error("--leak-check requires a native configuration")
    if not 1 <= a.jobs <= 64 or a.timeout <= 0:
        ap.error("use 1..64 jobs and a positive timeout")
    paths = a.paths or sorted(os.path.join(dp, f) for sub in ("box", "native")
                              for dp, _, fs in os.walk(os.path.join(HERE, sub)) for f in fs if f.endswith(".kt"))
    if not paths:
        sys.exit("no upstream tests found")
    res = run_many([(p, p, None) for p in paths], a.nkc, a.jobs, a.timeout, a.cflags, config=a.mode, leak=a.leak_check)
    counts = {}
    for p in sorted(res):
        s = res[p]["status"]; counts[s] = counts.get(s, 0) + 1
        if s != "PASS":
            print(f"{s} {os.path.relpath(p, HERE)}: {res[p]['detail']}")
    print("summary:", " ".join(f"{k}={v}" for k, v in sorted(counts.items())), f"total={len(res)}")
    if a.json:
        Path(a.json).write_text(json.dumps({os.path.relpath(k, HERE): v for k, v in res.items()}, indent=1, sort_keys=True))
    got = {os.path.relpath(p, HERE): r["status"] for p, r in res.items()}
    if a.write_baseline:
        with open(a.write_baseline, "w") as f:
            f.write("# Known non-PASS upstream results (run.py --write-baseline); one 'STATUS path' per line.\n")
            for k in sorted(got):
                if got[k] != "PASS":
                    f.write(f"{got[k]} {k}\n")
    if a.baseline:
        known = {}
        for line in open(a.baseline):
            line = line.strip()
            if line and not line.startswith("#"):
                st, path = line.split(" ", 1)
                known[path] = st
        new = sorted(k for k, st in got.items() if st != "PASS" and known.get(k) != st)
        fixed = sorted(k for k, st in known.items() if got.get(k) == "PASS")
        for k in fixed:
            print(f"NOW PASSING {k} (was {known[k]}; remove it from {a.baseline})")
        for k in new:
            if k in known:
                print(f"CHANGED FAILURE {got[k]} {k} (baseline: {known[k]})")
            else:
                print(f"REGRESSION {got[k]} {k}")
        print(f"baseline: {len(new)} new or changed failures, {len(fixed)} now passing, {len(known)} known")
        sys.exit(1 if new else 0)
    sys.exit(0 if counts.get("PASS", 0) == len(res) else 1)

if __name__ == "__main__":
    main()
