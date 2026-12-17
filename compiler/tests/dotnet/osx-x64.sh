#!/bin/bash
# Run a published CLR matrix on the macOS x64 runtime. The GitHub macOS runner is arm64;
# Rosetta executes the x64 runtime. A missing runtime is a failure, not a skipped pass.
set -euo pipefail
root="$(cd "$(dirname "$0")/../../.." && pwd)"
publish="${1:?publish directory}"
if [ "$(uname -s)" != Darwin ] || [ "$(uname -m)" != arm64 ]; then
    echo "osx-x64 CRASH host $(uname -s)-$(uname -m) is not the arm64 macOS runner" >&2
    exit 1
fi
if ! arch -x86_64 /usr/bin/true >/dev/null 2>&1; then
    sudo softwareupdate --install-rosetta --agree-to-license
fi
arch -x86_64 /usr/bin/uname -m | grep -qx x86_64
install="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/zkotlin-dotnet-x64"
mkdir -p "$install"
if [ ! -x "$install/dotnet" ]; then
    curl -fsSL https://dot.net/v1/dotnet-install.sh -o "$install/dotnet-install.sh"
    bash "$install/dotnet-install.sh" --channel 10.0 --runtime dotnet --arch x64 --install-dir "$install"
fi
arch -x86_64 "$install/dotnet" --list-runtimes | grep -E '^Microsoft\.NETCore\.App 10\.'
python3 "$root/compiler/tests/dotnet/matrix.py" --execute "$publish" \
    --dotnet "$install/dotnet" --target osx-x64 --runner "arch -x86_64"
