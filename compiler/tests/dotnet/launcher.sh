#!/bin/bash
# Isolated routing test, no real compiler/GC/SDK or dependency discovery.
set -euo pipefail
root="$(cd "$(dirname "$0")/../../.." && pwd)"
tmp="$(mktemp -d "${TMPDIR:-/tmp}/zkotlin-dotnet-launcher.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/bin" "$tmp/native/gc" "$tmp/compiler/build"
cp "$root/bin/zkotlinc" "$tmp/bin/"
cat > "$tmp/native/gc/ensure_pkg.sh" <<'STUB'
#!/bin/sh
printf 'native setup\n' >> "$ROUTING_LOG"
STUB
cat > "$tmp/compiler/build/zkotlinc.kexe" <<'STUB'
#!/bin/sh
printf 'driver\n' >> "$ROUTING_LOG"
STUB
chmod +x "$tmp/native/gc/ensure_pkg.sh" "$tmp/compiler/build/zkotlinc.kexe"
export ROUTING_LOG="$tmp/log" NK_OPT=unused-opt
check() {
    local expected="$1"; shift
    : > "$ROUTING_LOG"
    "$tmp/bin/zkotlinc" --gc-runtime=c "$@"
    if [ "$expected" = native ]; then
        printf 'native setup\ndriver\n' > "$tmp/expected"
    else
        printf 'driver\n' > "$tmp/expected"
    fi
    diff -u "$tmp/expected" "$ROUTING_LOG"
}
check dotnet --target dotnet in.kt -o out.dll
check dotnet --target=dotnet in.kt -o out.dll
check native in.kt -o --target=dotnet
check native --cflags --target=dotnet in.kt -o out
check dotnet --runtime --target=native --target=dotnet in.kt -o out.dll
check native --target=dotnet --target native in.kt -o out
check dotnet --target=native --target=dotnet in.kt -o out.dll
echo "PASS CLR launcher option-value routing (7 cases)"
