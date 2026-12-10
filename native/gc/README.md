# Native GC integration (pinned pyrlyn/zgc)

Collectors come from a pinned [pyrlyn/zgc](https://github.com/pyrlyn/zgc) package
(`zgc` in [`build.zig.zon`](build.zig.zon)). See [PROVENANCE.md](PROVENANCE.md).
How they compare with `--memory=arc`, with Apple ARC, and with the collectors in Kotlin/JVM and
Kotlin/Native is in [`compiler/docs/arc.md`](../../compiler/docs/arc.md#comparison-with-apple-arc).

```sh
native/gc/ensure_pkg.sh                 # fetch once, then offline; writes pkg/ + symlinks
cd native/gc/zig && zig build gc-libs   # libgc-{epoch,perceus,incremental,compact,rc}.a
cd native/gc && zig build smoke
bin/zkotlinc Main.kt -o main          # default --gc-runtime=zig, --gc=epoch
bin/zkotlinc --gc-runtime=c Main.kt -o main
```

`bin/zkotlinc` calls `ensure_pkg.sh` and `zig build gc-libs` (or `gc-bc` for
`--target=js`) itself. The wrapper explicitly selects non-generational Zig
Perceus for wasm32 archives/bitcode to retain the existing compact synchronous
collector behavior; native builds keep the default generations. Direct
`compiler/build/zkotlinc.kexe` does not rebuild libraries.

Toolchain: official **Zig 0.17.1**. The legacy C-via-Zig suite under `c/tests/zig`
still expects Zig **0.16.x**.
