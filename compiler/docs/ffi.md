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

`Byte`, `Int`, `Long`, `UInt`, `ULong`, `Boolean`, `Float`, `Double`, `Unit` (return only) and `CPointer`
(opaque `void*`/`T*`, never traced or freed by the GC). Anything else is a compile error.

## Limitations

- No strings, arrays or Kotlin objects across the boundary (no pinning or ownership contract: the GC may free them; ZKotlin strings
  are not guaranteed NUL-terminated C strings).
- No structs by value, no callbacks (C -> Kotlin function pointers), no varargs.
- The C symbol name equals the Kotlin name (no `@CName` rename yet).
- C code must not throw/longjmp through Kotlin frames; ZKotlin exceptions are not checked after C calls.
- C functions must not hold Kotlin references; there is no GC safepoint/thread-state contract yet (fine for
  the epoch GC's background thread since only scalars/raw pointers cross).

## kxbindgen

```sh
compiler/tools/kxbindgen header.h -o bindings.kt [--link lib.c] [--cc clang] [--kn] [-- clang args]
python3 compiler/tools/kxbindgen.py header.h -o bindings.kt [--link lib.c] [--cc clang] [-- clang args]
```

Both tools parse the header with clang's own JSON AST (`clang -Xclang -ast-dump=json -fsyntax-only`; no new
dependency) and write `external fun`s for functions with supported signatures, `const val`s for enum constants
and integer `#define`s, and `// skipped:` comments for the rest. Only declarations in that header are bound,
not declarations from its `#include`s. `--link` is recorded as `// kx-link:` (still passed to `zkotlinc` by
hand). ZKotlin compiles one input file, so prepend the bindings (`cat bindings.kt main.kt > all.kt`).

The Kotlin tool is `compiler/tools/kxbindgen.kt`, compiled and launched by `compiler/tools/kxbindgen`. It is
written in the subset zkotlinc compiles. That subset can read files (`fopen` / `fread`) but cannot write a
file, spawn a process, or resolve a path, so `compiler/tools/kxspawn.c` (linked only into the tool) does those
three. There is no JSON library, so the tool has its own parser. `main(args: Array<String>)` already exposed
`args.size` but did not index `args`; the compiler keeps `argv` (`@rt_argv`) and `args[i]` is `argv[i + 1]`
copied into a String, which is what the tool's command line uses.

The Python script is the reference. On `compiler/tests/ffi/gen_demo.h` and `compiler/tests/ffi/fixtures/*.h`
the two outputs match except the tool name in the first comment (`compiler/tests/ffi/compare.sh` rewrites that
one token before diffing, for both the default file and `--kn`).

Both tools walk the AST once and call a `BindingBackend`. `ZKotlinBackend` and `KnBackend` only override
the pointer type (`CPointer` / `COpaquePointer`), the `external fun` declaration (`@SymbolName` on `--kn`),
and the file imports. The file header, `// kx-link:` hint, `const val` text, type walk, and skipped-struct
wording live on the base. Hooks for C strings, structs and callbacks (`mapString` / `emitStruct` /
`emitCallback`) are already on the base so a later feature is added once and both targets receive it.

Three bugs are fixed in both, so the text stays aligned and `gen_demo` does not
change:

- a leading minus on a probed `#define` (`#define N -3` was emitted as `3`)
- a return type that is a typedef (`int32_t` already worked; `typedef int32_t my_i32` did not, because the
  function type often has no `desugaredQualType` — the tools follow `TypedefDecl`, up to 16 steps)
- function and `const val` names that are Kotlin keywords are back-quoted (parameter names already were)

Still skipped, on purpose: function-like macros, expressions (`(1+2)`, `+8`), a trailing comment on a macro,
`unsigned char` / `short` (no `UByte` / `Short` in the supported set), structs by value, varargs, function
pointers. `static inline` functions are emitted like any other function. Integer values are kept as decimal
text, so a constant wider than 32 bits is a `Long` with an `L` suffix, matching Python's integers.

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
(cinterop is not required). `compiler/tests/ffi/kn.sh` compiles and runs `gen_demo` and the edge fixture this
way, and skips when `kotlinc-native` is not on the machine. It uses `KN_HOME` when
set, otherwise the Kotlin/Native release `KN_VERSION` (default 2.4.21, the same pin
as `compiler/build.sh`) under `~/.konan`.

### Tests

`compiler/test.sh` runs both generators on `gen_demo` and on `fixtures/edge.h`, diffs them (`compare.sh`),
runs `kn.sh`, and checks `args[i]` (`compiler/tests/cli/args.kt`, outside the `tests/*.kt` golden glob
because that loop does not pass argv).

Plan:
1. Types: typedef chains via `desugaredQualType` (done), `char*` -> a future `CString` with explicit copy,
   fixed-width ints only on LP64 (`long` = Long).
2. Structs: `CPointer` today; next a generated accessor set (`fun demo_pair_a(p: CPointer): Long` thunks in C
   emitted by the generator), then by-value structs via LLVM aggregate lowering following the AArch64/x86-64 ABI
   (clang's `-emit-llvm` of a generated shim avoids implementing ABI classification in the compiler).
3. Enums as `const val` (done); typed enum classes later.
4. Macros: integer literals (done); expressions via the clang probe; function-like macros skipped.
5. Callbacks: `staticCFunction`-like references to top-level Kotlin functions with scalar signatures (emit an
   exported `define` with the C ABI); closures need a context pointer and GC rooting.
6. Naming: C names kept; Kotlin keywords back-quoted, including function and constant names (done); optional prefix strip (`--strip-prefix demo_`).
7. Linking: `// kx-link:` header line (done); next have `zkotlinc` read it so no flags are needed.

## Benchmark

`bench/ffi/run.sh` (RUNS=5, MANY=1000): ZKotlin `external fun` vs Kotlin/Native 2.4.21 cinterop (`-opt`), the same
C object (`clang -O2`, no LTO, so neither side can inline the callee), 100M calls per case, warm-up, median of
interleaved runs, results checked for equality. Also binary size, peak RSS, startup and compile time.
Results from an Apple M3 Max (macOS 27.0.1, arm64) are in `bench/results/ffi/macos-arm64-m3max.md`.
