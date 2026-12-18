---
title: "FFI: calling C from ZKotlin"
tags:
  - zkotlin
  - guide
---

# FFI: calling C from ZKotlin (prototype)

## Usage

```kotlin
external fun ffi_add(a: Int, b: Int): Int        // C: int32_t ffi_add(int32_t, int32_t);
external fun ffi_now(): Long
external fun make_obj(): CPointer                 // C: void *make_obj(void);
fun main() { println(ffi_add(40, 2)) }
```

```sh
bin/zkotlinc main.kt --link mylib.c -o main          # .c is compiled with the program (LTO: C can inline)
bin/zkotlinc main.kt --link mylib.o --link -lm -o main # objects, archives, -l/-L, linker flags
```

`--link` is repeatable; every argument goes to the final clang/linker command after the runtime and GC.

## Design

ZKotlin already emits LLVM IR and links it with the C runtime and GC through one clang command, and the runtime is
reached from IR by plain `declare`d C symbols. FFI reuses exactly that:

- `external fun name(...): R` (no body) is parsed as a top-level function and recorded in `Externs`.
- The backend emits `declare R @name(...)` (the C symbol has the Kotlin name) and an `alwaysinline` thunk
  `@k.name`, so call sites, overload checks and type inference stay unchanged. After `opt` it is a direct C call:
  no marshalling, no thread-state switch, no wrapper object.
- C ABI attributes: `Boolean` is `zeroext i1` (C `bool`), `Byte` is `signext i8`.
- `--link` appends inputs to the link line. A `.c` input is compiled under the same `-O3 -flto`, so small C
  functions can be inlined into Kotlin (link a prebuilt `.o` to keep a real call).

Not chosen: JNI (ZKotlin has no JVM), Kotlin/Native-style cinterop klibs (needs a stub compiler and klib format;
the header is turned into plain `external fun` text instead, see kxbindgen below).

## Supported types

`Byte`, `Int`, `Long`, `UInt`, `ULong`, `Boolean`, `Float`, `Double`, `Unit` (return only), `CPointer`
(opaque `void*`/`T*`, never traced or freed by the GC), and `String` / `String?` as described under
[C strings](#c-strings). Anything else is a compile error.

## Limitations

- No arrays or other Kotlin objects across the boundary (no pinning or ownership contract: the GC may free them).
- No varargs. A non-const `char *` stays a `CPointer` (the caller frees it with the library's own function).
- Structs by value and C function-pointer parameters are not written as `external fun` types directly: kxbindgen
  emits a C shim and a Kotlin wrapper (see [Structs](#structs) and [Callbacks](#callbacks)). A pointer to a
  struct stays a `CPointer`; wrap it by hand with `S(ptr)`.
- The C symbol name equals the Kotlin name (no `@CName` rename yet). Wrapper shims are therefore named `kx_w_<fn>`.
- C code must not throw/longjmp through Kotlin frames; ZKotlin exceptions are not checked after C calls. An
  exception thrown from a callback ends the program.
- C functions must not hold Kotlin references past the call; there is no GC safepoint/thread-state contract yet
  (fine for the epoch GC's background thread since only scalars, raw pointers and borrowed/copied strings cross).
- Stored or asynchronous C callbacks (a `user_data` plus `StableRef` dispose) are not generated. By hand they
  work under `--memory=arc`, which has `StableRef<T>` and the handle ABI `zkarc.h` ([arc.md](arc.md#c-abi-compilerruntimearcincludezkarch)).
- In a `--combined` file, zkotlinc drops the kn block before lexing, so diagnostic line numbers after that
  block do not match the combined source. A source that already uses `//@zk` or `// kx:kn-begin` as ordinary
  comments is rewritten the same way.

## kxbindgen

```sh
compiler/tools/kxbindgen header.h -o bindings.kt [--link lib.c] [--cc clang] [--kn | --combined] \
    [--strings] [--structs] [--callbacks] [-- clang args]
python3 compiler/tools/kxbindgen.py header.h -o bindings.kt [--link lib.c] [--cc clang] [--kn | --combined] \
    [--strings] [--structs] [--callbacks] [-- clang args]
compiler/tools/kxbindgen --extract-zk|--extract-kn file.kt
```

Both tools parse the header with clang's own JSON AST (`clang -Xclang -ast-dump=json -fsyntax-only`; no new
dependency) and write `external fun`s for functions with supported signatures, `const val`s for enum constants
and integer `#define`s, and `// skipped:` comments for the rest. Only declarations in that header are bound,
not declarations from its `#include`s. `--link` is recorded as `// kx-link:` (still passed to `zkotlinc` by
hand). When a C shim is generated, it is written next to the Kotlin file as `<out without .kt>.shim.c` and
named in a `// kx-shim:` line; compile that `.c` and pass it to `--link` / `-linker-option` alongside the
library. ZKotlin compiles one input file, so prepend the bindings (`cat bindings.kt main.kt > all.kt`).

The Kotlin tool is `compiler/tools/kxbindgen.kt`, compiled and launched by `compiler/tools/kxbindgen`. It is
written in the subset zkotlinc compiles. That subset can read files (`fopen` / `fread`) but cannot write a
file, spawn a process, or resolve a path, so `compiler/tools/kxspawn.c` (linked only into the tool) does those
three. There is no JSON library, so the tool has its own parser. `main(args: Array<String>)` already exposed
`args.size` but did not index `args`; the compiler keeps `argv` (`@rt_argv`) and `args[i]` is `argv[i + 1]`
copied into a String, which is what the tool's command line uses.

The Python script is the reference. On `compiler/tests/ffi/gen_demo.h` and `compiler/tests/ffi/fixtures/*.h`
the two outputs match except the tool name (`compiler/tests/ffi/compare.sh` rewrites `kxbindgen.kt` to
`kxbindgen.py` globally before diffing, for the default file, `--kn`, `--combined`, and a generated `.shim.c`
when there is one). Feature flags, when present, come from `<header>.flags`.

`--strings`, `--structs` and `--callbacks` are off by default, so existing fixture text stays unchanged. Each
flag is implemented in both generators and the text they emit is the same (apart from the tool name).

Both tools walk the AST once and call a `BindingBackend`. `ZKotlinBackend` and `KnBackend` only override
the pointer type (`CPointer` / `COpaquePointer`), the `external fun` declaration (`@SymbolName` on `--kn`),
the file imports, and how a `String` crosses (raw C types, wrapper vs direct `external fun`, arena /
`toKString` on `--kn`). The file header, `// kx-link:` and `// kx-shim:` hints, `const val` text, type walk,
skipped-struct wording, struct views, callback trampolines and the C shim live on the base, so both targets
get each feature from one implementation.

Three bugs are fixed in both, so the text stays aligned and `gen_demo` does not
change:

- a leading minus on a probed `#define` (`#define N -3` was emitted as `3`)
- a return type that is a typedef (`int32_t` already worked; `typedef int32_t my_i32` did not, because the
  function type often has no `desugaredQualType` — the tools follow `TypedefDecl`, up to 16 steps)
- function and `const val` names that are Kotlin keywords are back-quoted (parameter names already were)

Still skipped, on purpose: function-like macros, expressions (`(1+2)`, `+8`), a trailing comment on a macro,
`unsigned char` / `short` (no `UByte` / `Short` in the supported set), varargs, nested function pointers, and
(without the matching flag) structs by value, `const char *` as `String`, and callbacks. `static inline`
functions are emitted like any other function. Integer values are kept as decimal text, so a constant wider
than 32 bits is a `Long` with an `L` suffix, matching Python's integers.

### C strings

`--strings`: a `const char *` / `char const *` parameter, including a typedef of that type (followed through
`TypedefDecl` or `desugaredQualType`), becomes a Kotlin `String` (UTF-8, NUL-terminated, borrowed for the
call: C must copy it to keep it). A `const char *` result becomes `String?` (copied into a
new Kotlin String by `rt_str_from_c`; NULL is `null`; C keeps its memory and it is not freed). A non-const
`char *` stays a pointer. An embedded NUL truncates the string.

On ZKotlin the `external fun` uses `String` / `String?` directly (no wrapper, no shim). On `--kn` the raw
symbol still takes `COpaquePointer`; a Kotlin wrapper converts with an `Arena` and
`cstr.getPointer` on the way in, and `reinterpret<ByteVar>()?.toKString()` on the way out, and a forwarding
C shim named `kx_w_<fn>` is emitted so the public Kotlin name can stay the C name.

### Structs

`--structs`: each complete struct in the header (a tagged `struct S` or an anonymous record immediately
typedef'd) becomes a view class over a pointer:

- `class S(val ptr: CPointer)` with `var` fields (get/set through `kx_S_get_f` / `kx_S_set_f`) and `val`
  nested structs as views into the parent (`kx_S_addr_f`). Do not `free()` a nested view: it aliases the parent.
- Fixed arrays as `get_f(index)` / `set_f(index, value)`, checked against `const val S_f_SIZE`, throwing
  `IndexOutOfBoundsException`.
- `fun alloc_S(): S` and `S.free()`. `free()` releases what `alloc_S()` or a by-value result allocated
  (`calloc` / `free` in the shim).

A function that takes or returns a struct by value is not an `external fun` of that struct type: a C shim
`kx_w_<fn>` does the ABI (out-pointer for a struct result, pointer-to-struct for a by-value argument) and a
Kotlin wrapper calls `alloc_S()` / passes `x.ptr`. Field names `ptr` and `free`, and Kotlin keywords, are
skipped. Bit-fields, flexible arrays, unions and unnamed fields are skipped.

### Callbacks

`--callbacks`: a C function-pointer parameter whose return and arguments are C scalars or pointers becomes a
Kotlin function type. The wrapper saves the lambda in a global slot, passes `staticCFunction(::kx_tramp_<fn>_<i>)`
(a C-ABI entry `@kx.cfun.<tramp>` that calls the top-level trampoline), and restores the previous slot
afterwards, so a re-entrant call is safe. The lambda may capture; it is only valid while that C call runs
(synchronous callbacks). Stored or async callbacks, and a `user_data` / `StableRef` dispose, are not generated.
A function-pointer *return*, or a pointer to a function pointer, is skipped.

`staticCFunction(::f)` is also available in hand-written ZKotlin: `f` must be a top-level function of C-ABI
scalars or `CPointer` only, with no type parameters or receiver, and must not throw into C.

### Stock Kotlin/Native (`--kn`)

The default file is for ZKotlin. It does not compile on stock Kotlin/Native: a bare `external fun` is
rejected (it wants `@SymbolName`), and `CPointer` is not a Kotlin/Native type. `@CName` exports a Kotlin
function to C; it does not import one. `--kn` leaves the ZKotlin output alone and writes a second shape:

```kotlin
@file:Suppress("OPT_IN_USAGE_ERROR")
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import kotlin.native.SymbolName
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
@SymbolName("demo_add")
external fun demo_add(a: Int, b: Int): Int
```

`CPointer` in that file is `COpaquePointer`. Link the C object with `kotlinc-native -linker-option file.o`
(cinterop is not required). `compiler/tests/ffi/kn.sh` compiles and runs `gen_demo` and every
`fixtures/*.h` this way (feature flags and a `.shim.c` when present). It uses `KN_HOME` when set, otherwise
the Kotlin/Native release `KN_VERSION` (default 2.4.21, the same pin as `compiler/build.sh`) under `~/.konan`.
When `kotlinc-native` is missing it skips, unless `KN_STRICT=1` or `GITHUB_ACTIONS` is set: then 2.4.21 is
required and a missing or different toolchain is a failure. In CI, do not fall back to another install.


### Combined file (`--combined`)

`--combined` writes one Kotlin file that both zkotlinc and stock Kotlin/Native 2.4.21 can compile:

- every line of the default ZKotlin output is prefixed with `//@zk ` (an empty line becomes `//@zk` with no
  trailing space)
- the `--kn` output is wrapped between `// kx:kn-begin` and `// kx:kn-end`, inclusive of those marker lines

Those four marker strings are named constants in both generators and in the compiler (`ZK_LINE_PREFIX`,
`ZK_EMPTY_LINE`, `KN_BEGIN`, `KN_END`). `--combined` cannot be used with `--kn`. The default and `--kn`
outputs are unchanged. Feature flags (`--strings`, `--structs`, `--callbacks`) apply to both halves the same
way they do in the separate modes. A generated `.shim.c`, when there is one, is still written next to the
Kotlin file.

For Kotlin/Native the `//@zk …` lines are comments, so the kn block is the live code (`@file:` annotations
remain valid after leading comments). For zkotlinc, `compileToIr` runs `stripCombinedBindings` on the user
program (not on prelude text) before lexing: it drops every line from `// kx:kn-begin` through `// kx:kn-end`
and strips the `//@zk ` prefix. A source with neither marker is left byte-for-byte unchanged. An unclosed
`// kx:kn-begin` is a compile error. After a dropped block, diagnostic line numbers do not match the combined
file.

`--extract-zk` / `--extract-kn` print one half of a combined file to stdout (the kn extract is the inner
body, not the marker lines). `compare.sh` checks, for every fixture and both generators, that
extract-zk(combined) equals the default file and extract-kn(combined) equals `--kn`, byte-for-byte, and that
the two tools' combined files match each other.

`compiler/tests/ffi/fixtures/combined.*` is a shared scalar fixture (no feature flags). The same
`combined.kt` + main is compiled by zkotlinc and by kotlinc-native 2.4.21 and must print the same
`combined.out`. `compiler/test.sh` and `kn.sh` (`KN_STRICT`) both run that case. `compiler/tests/combined_bindings.kt`
is a golden test that the stripper drops kn-only syntax (`COpaquePointer`, `@file:OptIn`) and unprefixes the
ZKotlin half.

To build a combined file:

```sh
compiler/tools/kxbindgen header.h --combined -o bindings.kt [--link lib.c] [--strings] [--structs] [--callbacks]
```

Omit `--combined` (or `--kn`) for the default ZKotlin file only. There is no other disable flag: a source
without the markers is compiled as usual.

### Tests

`compiler/test.sh` runs both generators on `gen_demo` and on every `fixtures/*.h` (reading `<header>.flags`,
linking a generated shim, under `--leak-check`), diffs them (`compare.sh`, including `--kn`, `--combined`,
extract-zk / extract-kn, and shims), runs `kn.sh`, and checks `args[i]` (`compiler/tests/cli/args.kt`, outside
the `tests/*.kt` golden glob because that loop does not pass argv). It also compiles the `combined` fixture
with `--combined` (zkotlinc strips the kn block). New feature fixtures are `strings`, `structs`, `callbacks`
and `combined`.

The `compiler` workflow's macOS `test` job runs `compiler/test.sh` (with `KN_STRICT=1`). A separate job
`kn.sh (Kotlin/Native 2.4.21)` runs `kn.sh` alone, also strict on 2.4.21, so it can be a required check of
its own. The repository ruleset is not changed by this work; adding that job name as a required check is a
ruleset edit.

Plan:
1. Types: typedef chains via `desugaredQualType` (done); `--strings` maps `const char *` (done); a non-const
   `char *` stays a pointer; fixed-width ints only on LP64 (`long` = Long).
2. Structs: view classes, nested structs, fixed arrays and by-value via a clang C shim (done). Unions,
   bit-fields, flexible arrays and LLVM aggregate lowering inside the compiler itself are not done.
3. Enums as `const val` (done); typed enum classes later.
4. Macros: integer literals (done); expressions via the clang probe; function-like macros skipped.
5. Callbacks: synchronous lambdas as C function pointers, with `staticCFunction` and a saved/restored slot
   (done, re-entrant). Stored or async callbacks with `user_data` / `StableRef` are not generated.
6. Naming: C names kept; Kotlin keywords back-quoted, including function and constant names (done); optional prefix strip (`--strip-prefix demo_`).
7. Linking: `// kx-link:` and `// kx-shim:` header lines (done); next have `zkotlinc` read them so no flags are needed.

## Benchmark

`bench/ffi/run.sh` (RUNS=5, MANY=1000): ZKotlin `external fun` vs Kotlin/Native 2.4.21 cinterop (`-opt`), the same
C object (`clang -O2`, no LTO, so neither side can inline the callee), 100M calls per case (10M for the pointer,
callback and string cases), warm-up, median of interleaved runs, results checked for equality. Also binary size,
peak RSS, startup and compile time. Besides scalar and large-struct-pointer calls, the harness has a small struct
by pointer, a `staticCFunction` callback, and a `const char *` string length. By-value structs (the kxbindgen
C shim) are not timed here. Results from an Apple M3 Max (macOS 27.0.1, arm64) are in
`bench/results/ffi/macos-arm64-m3max.md`.
