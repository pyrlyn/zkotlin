# GC provenance

ZKotlin does not vendor collector sources. It pins [pyrlyn/zgc](https://github.com/pyrlyn/zgc)
(Zig package name `kxgc`) in [`build.zig.zon`](build.zig.zon) by commit and content hash.

Current pin: `37267d2887984ac52f228efaed5e923286e4cb4a`, the head of branch
[`epoch48-fix`](https://github.com/pyrlyn/zgc/tree/epoch48-fix). It is the previous pin, zgc#14 on main
(`5180e36`), plus two commits and nothing else:

- zgc#26 (`1688920` on main), with the one line of zgc#18 it builds on: the epoch page bitmap, Zig and C,
  covers the 48-bit user addresses of Linux aarch64 instead of 47 bits, and a test checks it.
- `artifacts/c-baseline/host/kx_runtime_host.c` in the package `paths`: that test compiles it, so without
  it `zig build test` of the fetched package fails. zgc main fixed the same in zgc#34.

The commits between `5180e36` and zgc#26 on main are left out on purpose: zgc#18 and zgc#19 also change the
perceus collector and its regions, which grows every `--target=wasm` module by about 8 KiB past the budgets
of `compiler/tests/wasm/size.sh`. Keep the branch while it is pinned.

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
