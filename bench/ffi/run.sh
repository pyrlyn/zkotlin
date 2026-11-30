#!/bin/bash
# FFI call benchmark: ZKotlin `external fun` vs Kotlin/Native cinterop, same C object (clang -O2, no LTO, so the
# callee is never inlined into either side). Reports ns/call (median of RUNS interleaved runs), binary size, peak RSS,
# startup time and compile time. Usage: bench/ffi/run.sh [RUNS=5] [MANY=1000]
set -eu
here="$(cd "$(dirname "$0")" && pwd)"; root="$here/../.."
RUNS=${RUNS:-5}; MANY=${MANY:-1000}
case "$(uname -s)" in
  Darwin) kn_os=macos ;;
  Linux) kn_os=linux ;;
  *) echo "unsupported host OS: $(uname -s)" >&2; exit 1 ;;
esac
case "$(uname -m)" in
  arm64|aarch64) kn_arch=aarch64 ;;
  x86_64|amd64) kn_arch=x86_64 ;;
  *) echo "unsupported host CPU: $(uname -m)" >&2; exit 1 ;;
esac
KN_HOME=${KN_HOME:-$HOME/.konan/kotlin-native-prebuilt-$kn_os-$kn_arch-2.4.21}
CC=${CC:-clang}
if [ "$(uname -s)" = "Darwin" ]; then
  time_cmd() { /usr/bin/time -l "$@"; }
else
  time_cmd() { /usr/bin/time -v "$@"; }
fi
out=${OUT:-$root/compiler/build/ffi-bench}; rm -rf "$out"; mkdir -p "$out"
python3 "$here/gen.py" "$out" "$MANY"
"$CC" -O2 -c "$here/ffi_bench.c" -o "$out/ffi_bench.o"
"$CC" -O2 -c "$out/many.c" -I"$out" -o "$out/many.o"
ms() { python3 -c 'import time;print(int(time.time()*1000))'; }
t=$(ms); "$root/bin/zkotlinc" "$out/kx.kt" --link "$out/ffi_bench.o" --link "$out/many.o" -o "$out/kx"; kx_ct=$(( $(ms) - t ))
t=$(ms)
"$KN_HOME/bin/cinterop" -def "$out/fb.def" -o "$out/fb" >/dev/null 2>&1
"$KN_HOME/bin/kotlinc-native" -opt "$out/kn.kt" -l "$out/fb.klib" -linker-option "$out/ffi_bench.o" -linker-option "$out/many.o" -o "$out/kn" >/dev/null 2>&1
kn_ct=$(( $(ms) - t ))
# Startup / minimal footprint: a program making a single FFI call.
cat > "$out/kx_start.kt" <<K
external fun fb_add(acc: Long, x: Long): Long
fun main() { println(fb_add(1L, 2L)) }
K
printf '@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)\nimport fb.*\nfun main() { println(fb_add(1L, 2L)) }\n' > "$out/kn_start.kt"
"$root/bin/zkotlinc" "$out/kx_start.kt" --link "$out/ffi_bench.o" -o "$out/kx_start"
"$KN_HOME/bin/kotlinc-native" -opt "$out/kn_start.kt" -l "$out/fb.klib" -linker-option "$out/ffi_bench.o" -o "$out/kn_start" >/dev/null 2>&1
for r in $(seq "$RUNS"); do
  for v in kx kn; do
    e="$out/$v"; [ -x "$e.kexe" ] && e="$e.kexe"
    time_cmd "$e" >"$out/$v.$r.out" 2>"$out/$v.$r.time"
  done
done
python3 - "$out" "$RUNS" <<'P'
import sys, re, os, statistics as st, subprocess, time
out, runs = sys.argv[1], int(sys.argv[2])
def exe(v): return f"{out}/{v}.kexe" if os.path.exists(f"{out}/{v}.kexe") else f"{out}/{v}"
def rss_bytes(tm):
    # macOS `time -l` reports bytes; GNU `time -v` reports kibibytes.
    m = re.search(r"(\d+)\s+maximum resident", tm)
    if m: return int(m.group(1))
    m = re.search(r"Maximum resident set size \(kbytes\):\s*(\d+)", tm)
    if m: return int(m.group(1)) * 1024
    raise SystemExit("no resident-set size in time output:\n" + tm)
res = {}
for v in ("kx", "kn"):
    d = {}
    for r in range(1, runs + 1):
        o = open(f"{out}/{v}.{r}.out").read(); tm = open(f"{out}/{v}.{r}.time").read()
        for k, x in re.findall(r"(\w+_ns)=([\d.]+)", o): d.setdefault(k, []).append(float(x))
        d.setdefault("rss_mib", []).append(rss_bytes(tm) / 2**20)
        d.setdefault("check", []).append(re.search(r"check=(.*)", o).group(1))
    starts = []
    for _ in range(30):
        t = time.perf_counter(); subprocess.run([exe(v + "_start")], stdout=subprocess.DEVNULL); starts.append((time.perf_counter() - t) * 1000)
    time_bin = ["/usr/bin/time", "-l"] if sys.platform == "darwin" else ["/usr/bin/time", "-v"]
    p = subprocess.run(time_bin + [exe(v + "_start")], capture_output=True, text=True)
    res[v] = {k: (st.median(x) if k != "check" else x[0]) for k, x in d.items()}
    res[v]["start_ms"] = st.median(starts)
    res[v]["start_rss_mib"] = rss_bytes(p.stderr) / 2**20
    res[v]["size_kib"] = os.path.getsize(exe(v)) / 1024
    res[v]["start_size_kib"] = os.path.getsize(exe(v + "_start")) / 1024
assert res["kx"]["check"] == res["kn"]["check"], (res["kx"]["check"], res["kn"]["check"])
print(f"check: {res['kx']['check']} (identical)")
print(f"{'metric':<16}{'ZKotlin':>12}{'K/N':>12}{'KX/KN':>8}")
for k in ("add_ns", "scale_ns", "bigptr_ns", "many_ns", "pt_ns", "cb_ns", "str_ns", "rss_mib", "size_kib", "start_ms", "start_rss_mib", "start_size_kib"):
    a, b = res["kx"][k], res["kn"][k]
    print(f"{k:<16}{a:>12.3f}{b:>12.3f}{a / b:>8.2f}")
P
echo "compile_ms ZKotlin=$kx_ct K/N(cinterop+konanc)=$kn_ct"
