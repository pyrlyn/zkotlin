#!/bin/bash
# Driver regression tests (command line, argv quoting, LTO flags): behaviour of zkotlinc itself, not of the compiled
# program, so they are not golden tests. Run from the repository root by compiler/test.sh (NKC = the compiler,
# RUNTIME_FLAGS = extra flags such as --gc-runtime=c --alloc malloc for hosts without the Zig archives or mimalloc).
set -u
NKC=${NKC:-compiler/build/zkotlinc.kexe}; case "$NKC" in /*) ;; *) NKC="$PWD/$NKC";; esac
root=$PWD
FLAGS=${RUNTIME_FLAGS:-}
out=$(mktemp -d "${TMPDIR:-/tmp}/kx-driver.XXXXXX"); fail=0
trap 'rm -rf "$out"' EXIT
pass() { echo "PASS driver-$1"; }
bad() { echo "FAIL driver-$1: $2"; fail=1; }
printf 'fun main() {\n    println("hi")\n}\n' > "$out/hi.kt"

# LLVM 22 changed both the declaration and the call of llvm.coro.end to void.
# Use version-only tools so both IR dialects are tested with any installed LLVM.
for version in 21 22; do
  tool="$out/opt-$version"
  printf '#!/bin/sh\necho "LLVM version %s.0.0"\n' "$version" > "$tool"
  chmod +x "$tool"
  result=i1
  if [ "$version" = 22 ]; then result=void; fi
  if "$NKC" -S --opt "$tool" compiler/tests/bug_suspend_semicolon.kt -o "$out/coro.ll" 2>"$out/err" &&
     grep -q "^declare $result @llvm.coro.end(" "$out/coro.ll" &&
     grep -q "^  .*call $result @llvm.coro.end(" "$out/coro.ll" &&
     ! grep -q '= call void @llvm.coro.end(' "$out/coro.ll"; then pass "coro-end-$version"
  else bad "coro-end-$version" "$(grep -m2 'llvm.coro.end(' "$out/coro.ll") $(head -c 200 "$out/err")"; fi
done

# bug_args: an option without its value is a usage error (exit 2 and a message), not an index out of bounds.
for opt in -o --target --gc --alloc --cflags --link; do
  "$NKC" "$out/hi.kt" $opt >/dev/null 2>"$out/err"; rc=$?
  if [ $rc = 2 ] && grep -q "option $opt needs a value" "$out/err"; then pass "missing-value$opt"
  else bad "missing-value$opt" "exit $rc: $(head -c 200 "$out/err")"; fi
done
"$NKC" "$out/hi.kt" "$out/hi.kt" -o "$out/x" >/dev/null 2>"$out/err"; rc=$?
if [ $rc = 2 ] && grep -q "unexpected argument" "$out/err"; then pass second-input; else bad second-input "exit $rc: $(head -c 200 "$out/err")"; fi
"$NKC" "$out/hi.kt" --bogus -o "$out/x" >/dev/null 2>"$out/err"; rc=$?
if [ $rc = 2 ] && grep -q "unknown option: --bogus" "$out/err"; then pass unknown-option; else bad unknown-option "exit $rc: $(head -c 200 "$out/err")"; fi
"$NKC" "$out/hi.kt" >/dev/null 2>"$out/err"; rc=$?
if [ $rc = 2 ] && grep -q "no output file" "$out/err"; then pass no-output; else bad no-output "exit $rc: $(head -c 200 "$out/err")"; fi
"$NKC" "$out/hi.kt" --gc ../epoch -o "$out/x" >/dev/null 2>"$out/err"; rc=$?
if [ $rc = 2 ] && grep -q "unknown --gc" "$out/err"; then pass gc-path; else bad gc-path "exit $rc: $(head -c 200 "$out/err")"; fi
"$NKC" "$out/hi.kt" --alloc tcmalloc -o "$out/x" >/dev/null 2>"$out/err"; rc=$?
if [ $rc = 2 ] && grep -q -- "--alloc must be" "$out/err"; then pass bad-alloc; else bad bad-alloc "exit $rc: $(head -c 200 "$out/err")"; fi

# bug_shell_quoting: paths with spaces, quotes and $(...) reach clang/opt literally (no word splitting, no injection).
weird="$out/it's a \$(touch PWNED) dir"; mkdir -p "$weird"; cp "$out/hi.kt" "$weird/in put.kt"
if (cd "$out" && "$NKC" $FLAGS --runtime "$root/compiler/runtime/runtime.c" "$weird/in put.kt" -o "$weird/o'ut" 2>"$out/err") \
    && [ "$("$weird/o'ut")" = hi ] && [ ! -e "$out/PWNED" ] && [ ! -e PWNED ]; then pass shell-quoting
else bad shell-quoting "$(head -c 300 "$out/err")"; fi
if "$NKC" -S "$weird/in put.kt" -o "$weird/o'ut.ll" 2>"$out/err" && grep -q "define" "$weird/o'ut.ll"; then pass shell-quoting-ir
else bad shell-quoting-ir "$(head -c 300 "$out/err")"; fi

# argv: tools are started without a shell, so every value is one argument as written. A --cc whose path has spaces,
# quotes and `$` is run as that one executable; --link and -o paths with `;`, `$(...)` and quotes reach it unchanged.
real_cc=${NK_CC:-$( [ -x /usr/bin/clang ] && echo /usr/bin/clang || command -v clang )}
argv_dir="$out/c c'\$HOME;x"; mkdir -p "$argv_dir"
fake_cc="$argv_dir/my cc \$(touch PWNED)"
printf '#!/bin/sh\nprintf "%%s\\n" "$@" >> "$KX_ARGV_LOG"\nexec %q "$@"\n' "$real_cc" > "$fake_cc"; chmod +x "$fake_cc"
printf 'int kx_unused_argv_test(void) { return 1; }\n' > "$argv_dir/l;ink \$x 'q'.c"
export KX_ARGV_LOG="$out/argv.log"; : > "$KX_ARGV_LOG"
if (cd "$out" && "$NKC" $FLAGS --cc "$fake_cc" --link "$argv_dir/l;ink \$x 'q'.c" --runtime "$root/compiler/runtime/runtime.c" \
      "$out/hi.kt" -o "$argv_dir/o;ut \$HOME" 2>"$out/err") \
    && [ "$("$argv_dir/o;ut \$HOME")" = hi ] && [ ! -e "$out/PWNED" ] && [ ! -e PWNED ] \
    && grep -qxF "$argv_dir/l;ink \$x 'q'.c" "$KX_ARGV_LOG" && grep -qxF "$argv_dir/o;ut \$HOME" "$KX_ARGV_LOG"; then pass argv-cc-link-output
else bad argv-cc-link-output "$(head -c 300 "$out/err") argv: $(tr '\n' ' ' < "$KX_ARGV_LOG" | head -c 300)"; fi
# --cflags is split on whitespace only: each word is one clang argument, nothing else is interpreted.
: > "$KX_ARGV_LOG"
if "$NKC" $FLAGS --cc "$fake_cc" --cflags "-O1  -DKX_A='x' -DKX_B=\$y" "$out/hi.kt" -o "$out/cf" 2>"$out/err" && [ "$("$out/cf")" = hi ] \
    && grep -qxF -- "-DKX_A='x'" "$KX_ARGV_LOG" && grep -qxF -- "-DKX_B=\$y" "$KX_ARGV_LOG" && grep -qxF -- "-O1" "$KX_ARGV_LOG"; then pass argv-cflags-words
else bad argv-cflags-words "$(head -c 300 "$out/err") argv: $(tr '\n' ' ' < "$KX_ARGV_LOG" | head -c 300)"; fi
unset KX_ARGV_LOG
# A tool that cannot be started is a failed compile with the command in the message, not a crash or a hang.
"$NKC" $FLAGS --no-opt --cc "$out/no such cc" "$out/hi.kt" -o "$out/nocc" >/dev/null 2>"$out/err"; rc=$?
if [ $rc = 1 ] && grep -q "no such cc" "$out/err"; then pass argv-missing-tool; else bad argv-missing-tool "exit $rc: $(head -c 300 "$out/err")"; fi
# The js and jvm targets with the same paths, when their toolchains are installed (bin/zkotlinc builds the Zig
# bitcode the js target needs; java 21+ for jvm).
if command -v java >/dev/null 2>&1; then
  if "$NKC" --target jvm "$weird/in put.kt" -o "$argv_dir/j;ar \$HOME" 2>"$out/err" && [ "$("$argv_dir/j;ar \$HOME")" = hi ] \
      && [ ! -e "$out/PWNED" ]; then pass argv-jvm
  else bad argv-jvm "$(head -c 300 "$out/err")"; fi
fi
if command -v node >/dev/null 2>&1 && command -v zig >/dev/null 2>&1 && ls "$root"/native/gc/zig/zig-out/wasm32-wasi/lib/libgc-*.bc >/dev/null 2>&1; then
  if "$NKC" --target js "$weird/in put.kt" -o "$argv_dir/j;s \$HOME.js" 2>"$out/err" && [ "$(node "$argv_dir/j;s \$HOME.js")" = hi ] \
      && [ ! -e "$out/PWNED" ]; then pass argv-js
  # Linux/macOS CI often pin opt to the clang major (20–21); Zig bitcode needs LLVM 22+.
  elif grep -qE "LLVM opt [0-9]+\+|Zig GC bitcode missing" "$out/err"; then echo "SKIP driver-argv-js ($(head -1 "$out/err"))"
  else bad argv-js "$(head -c 300 "$out/err")"; fi
fi

# bug_flto: LTO flags are removed as words for the Zig collector archive (`-flto=thin` used to become `=thin`).
for f in "-O2 -flto=thin" "-O2 -flto=full" "-O3 -flto"; do
  if "$NKC" $FLAGS --cflags "$f" "$out/hi.kt" -o "$out/lto" 2>"$out/err" && [ "$("$out/lto")" = hi ]; then pass "cflags[$f]"
  else bad "cflags[$f]" "$(head -c 300 "$out/err")"; fi
done

# Environment: ZGC (collector name) and ZGC_DIR (collector tree) are canonical. The deprecated ZKOTLIN_GC / NEWKOTLIN_GC
# and ZKOTLIN_GC_DIR / NEWKOTLIN_GC_DIR are read, in that order, when the new name is unset or empty.
# `-S` still validates `--gc` (and therefore these variables) without linking.
# env_case <test name> <expected substring> <forbidden substring or -> <gc args...> -- VAR=value...
# runs the compiler with only the listed GC variables set; it must fail with the expected message.
GC_ENV_VARS="ZGC ZKOTLIN_GC NEWKOTLIN_GC ZGC_DIR ZKOTLIN_GC_DIR NEWKOTLIN_GC_DIR"
env_case() {
  local name=$1 want=$2 deny=$3; shift 3
  local args=() unset_args=() v
  while [ "$1" != "--" ]; do args+=("$1"); shift; done; shift
  for v in $GC_ENV_VARS; do unset_args+=(-u "$v"); done
  if ! env "${unset_args[@]}" "$@" "$NKC" -S "$out/hi.kt" -o "$out/env.ll" ${args[@]+"${args[@]}"} >/dev/null 2>"$out/err"; then
    if grep -q -- "$want" "$out/err" && { [ "$deny" = - ] || ! grep -q -- "$deny" "$out/err"; }; then pass "$name"
    else bad "$name" "$(head -c 200 "$out/err")"; fi
  else bad "$name" "expected a failure mentioning $want"; fi
}
env_case env-zgc "unknown --gc zgc_name" - -- ZGC=zgc_name
env_case env-zgc-wins-over-zkotlin-gc "unknown --gc zgc_name" "zkotlin_gc_name" -- ZGC=zgc_name ZKOTLIN_GC=zkotlin_gc_name
env_case env-zgc-wins-over-newkotlin-gc "unknown --gc zgc_name" "legacy_gc_name" -- ZGC=zgc_name NEWKOTLIN_GC=legacy_gc_name
env_case env-zkotlin-gc-fallback "unknown --gc zkotlin_gc_name" - -- ZKOTLIN_GC=zkotlin_gc_name
env_case env-empty-zgc-falls-back "unknown --gc zkotlin_gc_name" - -- ZGC= ZKOTLIN_GC=zkotlin_gc_name
env_case env-zkotlin-gc-wins-over-newkotlin-gc "unknown --gc zkotlin_gc_name" "legacy_gc_name" -- ZKOTLIN_GC=zkotlin_gc_name NEWKOTLIN_GC=legacy_gc_name
env_case env-newkotlin-gc-fallback "unknown --gc legacy_gc_name" - -- NEWKOTLIN_GC=legacy_gc_name
env_case env-empty-zkotlin-gc-falls-back "unknown --gc legacy_gc_name" - -- ZGC= ZKOTLIN_GC= NEWKOTLIN_GC=legacy_gc_name
env_case env-flag-wins-over-zgc "unknown --gc flag_gc_name" "zgc_name" --gc=flag_gc_name -- ZGC=zgc_name
# ZGC_DIR: the "unknown --gc" message names the directory that was searched.
env_case env-zgc-dir "/nonexistent/zgc-dir" - --gc=epoch -- ZGC_DIR=/nonexistent/zgc-dir
env_case env-zgc-dir-wins-over-zkotlin-gc-dir "/nonexistent/zgc-dir" "/nonexistent/zkotlin-dir" --gc=epoch -- ZGC_DIR=/nonexistent/zgc-dir ZKOTLIN_GC_DIR=/nonexistent/zkotlin-dir
env_case env-zkotlin-gc-dir-fallback "/nonexistent/zkotlin-dir" - --gc=epoch -- ZKOTLIN_GC_DIR=/nonexistent/zkotlin-dir
env_case env-empty-zgc-dir-falls-back "/nonexistent/zkotlin-dir" - --gc=epoch -- ZGC_DIR= ZKOTLIN_GC_DIR=/nonexistent/zkotlin-dir
env_case env-zkotlin-gc-dir-wins-over-newkotlin-gc-dir "/nonexistent/zkotlin-dir" "/nonexistent/legacy-dir" --gc=epoch -- ZKOTLIN_GC_DIR=/nonexistent/zkotlin-dir NEWKOTLIN_GC_DIR=/nonexistent/legacy-dir
env_case env-newkotlin-gc-dir-fallback "/nonexistent/legacy-dir" - --gc=epoch -- NEWKOTLIN_GC_DIR=/nonexistent/legacy-dir
# bin/newkotlinc is a deprecated wrapper for bin/zkotlinc (--gc-runtime=c skips the Zig GC build).
if "$root/bin/newkotlinc" --gc-runtime=c --help >"$out/help" 2>"$out/err" && grep -q "usage: zkotlinc" "$out/help"; then pass wrapper-newkotlinc
else bad wrapper-newkotlinc "$(head -c 200 "$out/err")$(head -c 200 "$out/help")"; fi
exit $fail
