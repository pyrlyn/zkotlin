# zpit

Mutation testing on the LLVM IR emitted by ZKotlin (like PIT, on IR instead of JVM bytecode). Written in Zig 0.17 (std only).
Design: [DESIGN.md](DESIGN.md).

```
cd zpit && zig build                            # -> zpit/zig-out/bin/zpit
zpit/zig-out/bin/zpit some.ll                   # standalone IR, run with lli
zpit/run_kt.sh compiler/tests/loop_labels.kt    # a golden test: compile, mutate, relink, compare with .out
cd zpit && zig build test                       # zpit's own tests (needs llvm-as and lli from the repo's mise LLVM tools)
```
