# zpit

Mutation testing on the LLVM IR emitted by ZKotlin (like PIT, on IR instead of JVM bytecode). Written in Zig 0.17 (std only).
Design: [DESIGN.md](DESIGN.md).

```
cd zpit && zig build                            # -> zpit/zig-out/bin/zpit
zpit/zig-out/bin/zpit some.ll                   # standalone IR, run with lli
zpit/zig-out/bin/zpit a.ll b.ll --suite         # PIT-style multi-test runner
zpit/zig-out/bin/zpit some.ll --post-opt --score-min 0.5
zpit/run_kt.sh compiler/tests/loop_labels.kt    # a golden test: compile, mutate, relink, compare with .out
cd zpit && zig build test                       # zpit's own tests (needs llvm-as, lli, and opt from the repo's mise LLVM tools)
zpit/ci.sh                                      # pinned fixtures + --score-min (the CI gate)
```

`newkotlinc --emit-llvm` / `-S` attach `!DILocation` so a mutant can report `loc = "line L"` in the Kotlin source.
Operators: `icmp-flip`, `arith-swap`, `const-step`, `remove-store`, `remove-call`, `br-swap`, `select-swap`, `negate`.
