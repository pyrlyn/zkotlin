# ZKotlin ARC runtime

The memory manager of `zkotlinc --memory=arc`: reference counting with no collector, weak references, and
strong and weak handles that C code may use from any thread. Design and rules:
[`compiler/docs/arc.md`](../../docs/arc.md).

| Path | What |
| --- | --- |
| `include/zkarc.h` | The stable C ABI (`ZKARC_ABI_VERSION`). On the include path of every `--link <file>.c`. |
| `src/arc.zig` | The runtime: control blocks, handles, weak references, the owner thread, and the allocation interface `runtime.c` expects (`kxgc.h`, collector entries as no-ops). |
| `src/runtime_host.zig` | What the runtime needs from `runtime.c` (`rt_panic`, the `--leak-check` counters and report lines). |
| `src/tests.zig`, `src/test_host.zig` | Tests, with a host that stands in for `runtime.c`. |

Requires Zig 0.17.1 and nothing else.

```
zig build                  # zig-out/lib/libzkarc.a and libzkarc-lc.a (--leak-check)
zig build test             # the tests
zig build test -Dtsan      # the same under ThreadSanitizer
zig build -Dtarget=x86_64-linux-gnu -p zig-out/x86_64-linux-gnu     # another target
zig build test-bin -Dtarget=aarch64-linux-musl                      # zig-out/bin/zkarc-tests, to run there
```

`bin/zkotlinc` runs `zig build` here when `--memory=arc` is given. The archives are plain machine code (no LTO
bitcode), built without Zig's safety checks; null objects and handles from C are checked explicitly.
