#!/bin/bash
# Builds the ZKotlin compiler: compiler/build/zkotlinc.kexe (launcher: bin/zkotlinc).
exec "$(dirname "$0")/compiler/build.sh" "$@"
