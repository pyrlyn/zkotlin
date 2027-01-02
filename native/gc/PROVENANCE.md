# GC provenance

ZKotlin does not vendor collector sources. It pins [pyrlyn/zgc](https://github.com/pyrlyn/zgc)
(Zig package name `zgc`) in [`build.zig.zon`](build.zig.zon) by commit and content hash.

Current pin: `bb0e4816f2d7b3fcc14aca4cf8c97fa215589f40` (zgc `main` after pyrlyn/zgc#64). The package name is `zgc`.
`ZGC_API_VERSION` is 1.

Since the previous pin, `2093b2e` (pyrlyn/zgc#41), the collectors changed in three pull requests:

- zgc#45: a double free in perceus and incremental, and arithmetic on a null pool pointer in the C collectors;
- zgc#46: a use after free in compact when the program ends, and null checks in epoch and in the region allocator;
- zgc#58: budgets in microseconds (`ZGC_*_US`) that are too large saturate instead of overflowing.

The rest is CI, documentation and the website of zgc. The pin also contains the 48-bit epoch page bitmap for
Linux aarch64 (zgc#26), the API rename (zgc#34) and the perceus region work that #276 left off `epoch48-fix`
because it enlarged wasm modules. The size gate for that enlargement is `compiler/tests/wasm/size-budget.txt`, set
from the measurements on `2093b2e`.

## Why a Zig package, not a git submodule

A submodule at `compiler/gc` was used briefly (#184) and replaced the same day (#185)
because every build and CI checkout had to fetch it. A `build.zig.zon` URL plus
content hash is fetched once into Zig's global cache; after that `zig build` and
`bin/zkotlinc` are offline. `native/gc/ensure_pkg.sh` materializes the cached
package at `native/gc/pkg` and writes the `native/gc/zig` and `native/gc/c/<collector>`
symlinks the compiler and the path-adapted C tests already expect.

## What stays in this tree

| Path | Role |
|---|---|
| `build.zig.zon` | The pin (URL + hash). |
| `build.zig` | `zig build prepare` (materialize) and C/Zig smokes. |
| `ensure_pkg.sh` | Fetch (if needed), unpack, symlink. |
| `smoke/` | Small C and Zig integration checks against `runtime.c`. |
| `c/tests/`, `c/bench/` | Path-adapted C/Kotlin GC tests and benches (they run from the ZKotlin repo root and still refer to `native/gc/c`). Collector bodies come from the pin via symlinks. |

Boehm stays under `c/bench/third_party/` as a benchmark-only alternative, not a selectable compiler GC.

## Updating the pin

1. Land the zgc change (do not merge a GC PR without Ivan's go).
2. `zig fetch git+https://github.com/pyrlyn/zgc#<commit>` and copy the printed hash into `build.zig.zon`.
3. Delete `native/gc/pkg` and `native/gc/zig-out-pkg`, run `native/gc/ensure_pkg.sh`.
4. Run `compiler/test.sh` and the GC / wasm / js benches against main.

## License

The collectors are not vendored in this tree. They come from the pinned
[pyrlyn/zgc](https://github.com/pyrlyn/zgc) package, licensed under Apache License 2.0.
