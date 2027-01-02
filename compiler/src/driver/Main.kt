@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package zkotlin

import kotlinx.cinterop.*
import platform.posix.*

private const val USAGE = """usage: zkotlinc <input.kt> -o <output> [options]
  --target <t>         native (default; LLVM, native binary), js (JavaScript for node, via wasm32 LLVM IR; Zig GC
                       bitcode from the wasm32-wasi lib directory below), wasm (same LLVM IR for wasm32-wasi,
                       linked with ${'$'}NK_WASM_CC or `zig cc -target wasm32-wasi`; GC perceus, --alloc pool; Zig GC
                       archives from native/gc/zig/zig-out/wasm32-wasi/lib or ${'$'}ZKOTLIN_GC_ZIG_WASM_LIB_DIR),
                       jvm (executable jar; LLVM IR translated to JVM
                       bytecode, needs java 21+; GC perceus, --gc-runtime c, --alloc pool),
                       dotnet (experimental scalar CLR DLL; .NET SDK 10; run with dotnet <output.dll>)
  --runtime <file.c>   C runtime to link (default: ${'$'}ZKOTLIN_RUNTIME or compiler/runtime/runtime.c)
  --emit-llvm          also keep <output>.ll
  --minify             --target=js: minify the output with esbuild or bun (whichever is on PATH; NK_MINIFIER)
  --cc <clang>         C compiler/linker (default: ${'$'}NK_CC, Apple clang, newest mise conda:clang, else clang)
  --cflags "<flags>"   optimization flags for clang (default: -O3 -flto)
  --opt <path>         LLVM opt run on the IR before linking (lto-pre-link<O3> with -flto, else default<O3>);
                       default: ${'$'}NK_OPT, opt on PATH, `xcrun --find opt`, ${'$'}CONDA_PREFIX/bin, Homebrew llvm
                       (llvm, then newest llvm@N), mise conda:llvm-tools and llvm installs
  --no-opt             skip the opt step (clang -O3 -flto still optimizes)
  --leak-check         count live runtime objects; report at exit, exit 3 on a leak
  --alloc <mimalloc|malloc|pool> object allocator: mimalloc (default; found via ${'$'}ZKOTLIN_MIMALLOC_DIR,
                       pkg-config or Homebrew), system malloc/free, or free-list pool
  --gc <name>          collector name (also --gc=<name>; default: ${'$'}ZGC or epoch):
                       epoch (deferred RC + background cycle collection; alias "default"),
                       perceus (RC + synchronous cycle collector), incremental (budgeted
                       cycle steps), compact (RC + small synchronous cycle collector, made for
                       --target=js), rc (RC only, cycles leak). Caps/metadata from native/gc/c/<name>/.
                       --target=js: compact by default; epoch is not available (no threads).
  --memory <gc|arc>    memory management (also --memory=; default gc: the collector chosen with --gc).
                       arc: automatic reference counting with its own runtime (compiler/runtime/arc): an object is
                       destroyed as soon as its last reference goes away, there is no collector and no background
                       thread, and reference cycles are never freed (break them with WeakReference). Native target
                       only; --gc and --gc-runtime do not apply. See compiler/docs/arc.md.
  --arc-cycles <warn|error|allow> --memory=arc: what to do about classes that can form a reference cycle
                       (also --arc-cycles=; default warn)
  --arc-opt <on|off|report> --memory=arc: remove retain/release pairs that cancel out (default on); report also
                       prints how many were removed (also --arc-opt=)
  --gc-runtime <zig|c> collector implementation language (also --gc-runtime=; default:
                       ${'$'}ZKOTLIN_GC_RUNTIME or zig). zig links native/gc/zig/zig-out/lib/libgc-<name>.a
                       (experimental Zig port); c links native/gc/c/<name>/gc.c. Only the collector
                       backend changes; compiler/runtime/runtime.c is always linked.
  --link <arg>         extra linker input for `external fun` (FFI): a .c/.o/.a file, -l<lib>, -L<dir> or a
                       linker flag; repeatable (also --link=<arg>)
  -S                   only write LLVM IR to <output>"""

private fun hasLib(dir: String): Boolean =
    listOf("dylib", "so", "a").any { access("$dir/libmimalloc.$it", F_OK) == 0 }

private fun pkgConfigLibdir(): String? =
    if (onPath("pkg-config") == null) null else execLine(listOf("pkg-config", "--variable=libdir", "mimalloc"))

/** The first of the environment variables `names` that is set and non-empty (earlier names take precedence). */
internal fun envFirst(vararg names: String): String? {
    for (name in names) getenv(name)?.toKString()?.takeIf { it.isNotEmpty() }?.let { return it }
    return null
}

/** `ZKOTLIN_<suffix>`, or the deprecated `NEWKOTLIN_<suffix>` if the new name is unset or empty. */
internal fun envZk(suffix: String): String? = envFirst("ZKOTLIN_$suffix", "NEWKOTLIN_$suffix")

/** Collector name: `ZGC`, then the deprecated `ZKOTLIN_GC`, then the deprecated `NEWKOTLIN_GC` (unset or empty: next). */
internal fun envGc(): String? = envFirst("ZGC", "ZKOTLIN_GC", "NEWKOTLIN_GC")

/** Directory with the collector implementations: `ZGC_DIR`, then the deprecated `ZKOTLIN_GC_DIR`, then `NEWKOTLIN_GC_DIR`. */
internal fun envGcDir(): String? = envFirst("ZGC_DIR", "ZKOTLIN_GC_DIR", "NEWKOTLIN_GC_DIR")

/** Directory with libmimalloc: ${'$'}ZKOTLIN_MIMALLOC_DIR, pkg-config, then Homebrew/system paths (incl. Debian multiarch). */
private fun findMimalloc(): String? {
    envZk("MIMALLOC_DIR")?.let { return if (hasLib(it)) it else null }
    pkgConfigLibdir()?.let { if (hasLib(it)) return it }
    return listOf("/opt/homebrew/opt/mimalloc/lib", "/usr/local/opt/mimalloc/lib", "/usr/local/lib", "/usr/lib",
        "/usr/lib/x86_64-linux-gnu", "/usr/lib/aarch64-linux-gnu", "/usr/lib64")
        .firstOrNull { hasLib(it) }
}

/** Collector used when neither --gc nor ZGC is given (and what --gc=default means). */
const val DEFAULT_GC = "epoch"

/** Name of the `--memory=arc` runtime where a collector name is shown (it is not a `--gc` value). */
const val ARC_NAME = "arc"

/**
 * `--memory=arc`: prints the classes that can form a reference cycle ([arcCycles]), which ARC never frees. Returns
 * false when [mode] is `error` and the program's own classes (not only library ones) can form one.
 */
private fun reportArcCycles(input: String, mode: String): Boolean {
    if (mode == "allow" || arcCycles.isEmpty()) return true
    var own = 0
    for (c in arcCycles) {
        val links = c.fields.take(6).joinToString(", ") + if (c.fields.size > 6) ", ..." else ""
        if (c.library) fprintf(stderr, "%s: note: library classes used here can form a reference cycle (%s; links: %s); --memory=arc never frees a cycle\n",
            input, c.classes.take(6).joinToString(", "), links)
        else {
            own++
            fprintf(stderr, "%s: %s: %s can form a reference cycle (links: %s). --memory=arc never frees a cycle: hold one link in a " +
                "WeakReference or set it to null when done (--arc-cycles=allow hides this)\n",
                input, if (mode == "error") "error" else "warning", c.classes.take(6).joinToString(", "), links)
        }
    }
    return mode != "error" || own == 0
}

/** Collector for --target=wasm when none is given: synchronous cycle collection, no threads. */
const val WASM_GC = "perceus"

/** Install prefix of the wasm32-wasi Zig GC archives and bitcode, relative to native/gc/zig (`zig build gc-libs -p ...`,
 *  `zig build gc-bc -p ...` for --target=js). */
const val WASM_ZIG_PREFIX = "zig-out/wasm32-wasi"

/** Options from the command line only (environment defaults are applied by [main]); built by [parseArgs]. */
data class Options(
    val input: String? = null, val output: String? = null,
    val runtime: String? = null, val target: Target = Target.NATIVE,
    /** `--gc` / `--gc=` (null: ${'$'}ZGC or the target's default). */ val gc: String? = null,
    /** `--gc-runtime` / `--gc-runtime=` (null: not given on the command line). */ val gcRuntime: String? = null,
    val alloc: String? = null, val leakCheck: Boolean = false, val emitLl: Boolean = false, val onlyIr: Boolean = false,
    val minify: Boolean = false, val cc: String? = null, val cflags: String = "-O3 -flto", val opt: String? = null,
    val noOpt: Boolean = false, val links: List<String> = emptyList(), val help: Boolean = false,
    /** `--memory` / `--memory=` (null: gc). */ val memory: String? = null,
    /** `--arc-cycles` / `--arc-cycles=` (null: warn). */ val arcCycles: String? = null,
    /** `--arc-opt` / `--arc-opt=` (null: on). */ val arcOpt: String? = null,
)

/** A bad command line: [main] prints the message and the usage text and exits 2. */
class UsageError(msg: String) : Exception(msg)

private val ALLOCS = listOf("mimalloc", "malloc", "pool")
private val MEMORIES = listOf("gc", "arc")
private val ARC_CYCLES = listOf("warn", "error", "allow")
private val ARC_OPT = listOf("on", "off", "report")

/**
 * Parses the command line. Every option that takes a value checks that one follows (`-o` at the end is a usage error,
 * not an index out of bounds); unknown options, a second input file and bad `--target` / `--alloc` values are
 * [UsageError]s.
 */
fun parseArgs(args: Array<String>): Options {
    var o = Options()
    val links = ArrayList<String>()
    var i = 0
    fun value(opt: String): String {
        if (i + 1 >= args.size) throw UsageError("option $opt needs a value")
        return args[++i]
    }
    fun target(t: String) = Target.parse(t) ?: throw UsageError("unknown target: $t (native, js, wasm, jvm or dotnet)")
    fun alloc(a: String) = a.also { if (it !in ALLOCS) throw UsageError("--alloc must be mimalloc, malloc or pool (got $it)") }
    fun memory(m: String) = m.also { if (it !in MEMORIES) throw UsageError("--memory must be gc or arc (got $it)") }
    fun arcOpt(m: String) = m.also { if (it !in ARC_OPT) throw UsageError("--arc-opt must be on, off or report (got $it)") }
    fun arcCycles(m: String) = m.also { if (it !in ARC_CYCLES) throw UsageError("--arc-cycles must be warn, error or allow (got $it)") }
    while (i < args.size) {
        val a = args[i]
        o = when {
            a == "-o" -> o.copy(output = value(a))
            a == "--target" -> o.copy(target = target(value(a)))
            a.startsWith("--target=") -> o.copy(target = target(a.substringAfter('=')))
            a == "--runtime" -> o.copy(runtime = value(a))
            a == "--gc" -> o.copy(gc = value(a))
            a.startsWith("--gc=") -> o.copy(gc = a.substringAfter('='))
            a == "--memory" -> o.copy(memory = memory(value(a)))
            a.startsWith("--memory=") -> o.copy(memory = memory(a.substringAfter('=')))
            a == "--arc-opt" -> o.copy(arcOpt = arcOpt(value(a)))
            a.startsWith("--arc-opt=") -> o.copy(arcOpt = arcOpt(a.substringAfter('=')))
            a == "--arc-cycles" -> o.copy(arcCycles = arcCycles(value(a)))
            a.startsWith("--arc-cycles=") -> o.copy(arcCycles = arcCycles(a.substringAfter('=')))
            a == "--gc-runtime" -> o.copy(gcRuntime = value(a))
            a.startsWith("--gc-runtime=") -> o.copy(gcRuntime = a.substringAfter('='))
            a == "--emit-llvm" -> o.copy(emitLl = true)
            a == "--minify" -> o.copy(minify = true)
            a == "--leak-check" -> o.copy(leakCheck = true)
            a == "--alloc" -> o.copy(alloc = alloc(value(a)))
            a == "--cc" -> o.copy(cc = value(a))
            a == "--cflags" -> o.copy(cflags = value(a))
            a == "--opt" -> o.copy(opt = value(a))
            a == "--no-opt" -> o.copy(noOpt = true)
            a == "--link" -> { links.add(value(a)); o }
            a.startsWith("--link=") -> { links.add(a.substringAfter('=')); o }
            a == "-S" -> o.copy(onlyIr = true)
            a == "-h" || a == "--help" -> o.copy(help = true)
            a.startsWith("-") && a != "-" -> throw UsageError("unknown option: $a")
            o.input == null -> o.copy(input = a)
            else -> throw UsageError("unexpected argument: $a (input already given: ${o.input})")
        }
        i++
    }
    return o.copy(links = links)
}

/**
 * [cflags] without the LTO flags (`-flto`, `-flto=thin`, `-flto=full`, `-flto-jobs=N`), as whole words: a Zig collector
 * archive is machine code, which clang's LTO cannot read. A plain substring replace turned `-flto=thin` into `=thin`.
 */
fun stripLto(cflags: String): String = cflags.split(' ', '\t').filter { it.isNotEmpty() && it != "-flto" && !it.startsWith("-flto=") && !it.startsWith("-flto-") }.joinToString(" ")

/** Whether [cflags] asks for LTO (a `-flto` or `-flto=<kind>` word, not a substring of another flag). */
fun hasLto(cflags: String): Boolean = cflags.split(' ', '\t').any { it == "-flto" || it.startsWith("-flto=") }

private fun usageExit(msg: String): Nothing {
    fprintf(stderr, "zkotlinc: %s\n%s\n", msg, USAGE); exit(2); throw IllegalStateException()
}

/** The `zkotlinc` command; see docs/usage.md for the options. I/O failures of the driver ([CompileError]) exit 1. */
fun main(args: Array<String>) {
    try { compile(args) } catch (e: CompileError) { fprintf(stderr, "zkotlinc: error: %s\n", e.message); exit(1) }
}

/** Sets [hostTriple] for the machine the driver runs on (the IR used to name arm64 macOS everywhere). */
@OptIn(kotlin.experimental.ExperimentalNativeApi::class)
private fun detectHostTriple() {
    val os = when (Platform.osFamily) { OsFamily.MACOSX -> "macos"; OsFamily.LINUX -> "linux"; else -> return }
    val arch = when (Platform.cpuArchitecture) { CpuArchitecture.ARM64 -> "arm64"; CpuArchitecture.X64 -> "x86_64"; else -> return }
    hostTripleFor(os, arch)?.let { hostTriple = it }
}

private fun compile(args: Array<String>) {
    val o = try { parseArgs(args) } catch (e: UsageError) { usageExit(e.message ?: "bad arguments") }
    detectHostTriple()
    if (o.help) { println(USAGE); return }
    val input = o.input; val output = o.output
    val runtime = o.runtime ?: envZk("RUNTIME") ?: "compiler/runtime/runtime.c"
    val target = o.target
    if (target == Target.DOTNET) {
        if (input == null) usageExit("no input file")
        if (output == null) usageExit("no output file (-o <output>)")
        if (o.gc != null || o.gcRuntime != null || o.alloc != null || o.leakCheck || o.links.isNotEmpty() ||
            o.minify || o.cc != null || o.opt != null || o.noOpt || o.cflags != "-O3 -flto" || o.emitLl)
            usageExit("dotnet scalar prototype does not support native runtime, toolchain or linking options")
        val sourceFile = input.substringAfterLast('/').ifEmpty { DEBUG_DEFAULT_FILE }
        val sourceDir = if ('/' in input) input.substringBeforeLast('/') else DEBUG_DEFAULT_DIR
        val exports = mutableSetOf<String>()
        val frontend = clrMark()
        val ir = compileToIr(readFile(input), sourceFile, sourceDir, emitDebugInfo = true, clrExceptions = true, clrObjects = true, clrExports = exports, companionBlocks = envZk("COMPANION_BLOCKS") != "0")
        clrPhase("frontend_ns", frontend)
        if (o.onlyIr) writeFile(output, ir) else linkDotnet(ir, output, runtime, exports, input, debugPath(sourceDir, sourceFile))
        return
    }
    if (envZk("NO_BORROW_FIELD_LOCALS")?.let { it != "0" } == true) borrowFieldLocals = false
    // --memory=arc replaces the collector with the ARC runtime: the collector options (and ZGC) do not apply.
    val arc = o.memory == "arc"
    if (arc) {
        val bad = when {
            o.gc != null || o.gcRuntime != null -> "--memory=arc has its own runtime: --gc and --gc-runtime do not apply"
            target != Target.NATIVE -> "--memory=arc supports --target=native only"
            o.alloc == "pool" -> "--memory=arc supports --alloc mimalloc or malloc"
            else -> null
        }
        if (bad != null) usageExit(bad)
    } else if (o.arcCycles != null) usageExit("--arc-cycles needs --memory=arc")
    else if (o.arcOpt != null) usageExit("--arc-opt needs --memory=arc")
    arcMode = arc
    arcLeakNames = arc && o.leakCheck
    var gc = if (arc) ARC_NAME else o.gc ?: envGc()
    // --gc-runtime given on the command line (bin/zkotlinc always exports ZKOTLIN_GC_RUNTIME)
    val gcRuntimeSet = o.gcRuntime != null
    var gcRuntime = o.gcRuntime ?: envZk("GC_RUNTIME")
    var alloc = o.alloc; val leakCheck = o.leakCheck; val emitLl = o.emitLl; val onlyIr = o.onlyIr; val minify = o.minify
    var cflags = o.cflags; val optPath = o.opt; val noOpt = o.noOpt
    val links = o.links
    val wasm = target == Target.WASM
    if (target == Target.JVM) {
        // The collector is translated with the program: C sources only, and no collector threads (epoch has one).
        if (gcRuntimeSet && gcRuntime != "c") { fprintf(stderr, "--target jvm needs --gc-runtime c\n"); exit(2); return }
        gcRuntime = "c"
        if (gc == null) gc = "perceus"
        if (alloc == null) alloc = "pool"
        if (alloc == "mimalloc") { fprintf(stderr, "--target jvm supports --alloc pool or malloc\n"); exit(2); return }
    }
    // js: the program, runtime.c and the collector are compiled for wasm32 (4-byte pointers and size_t).
    val wasm32 = wasm || target == Target.JS
    if (target == Target.JS) llvmTarget = LlvmTarget.JS32
    // wasm32-wasi has no threads (epoch collects in the background); js uses the compact collector.
    // js without --gc / ZGC: compact, or rc when the program allocates no possibly cyclic object (below).
    val jsAutoGc = gc == null && target == Target.JS
    if (gc == null) gc = if (wasm) WASM_GC else if (target == Target.JS) JS_DEFAULT_GC else DEFAULT_GC
    if (gc == "default") gc = DEFAULT_GC // "default" names whatever the default collector is (epoch); old one: perceus
    if (gcRuntime == null) gcRuntime = "zig"
    // wasm: the size-class pool, not wasi-libc malloc, which was up to 2x slower on allocation-heavy programs.
    if (alloc == null) alloc = if (wasm) "pool" else "mimalloc"
    if (wasm) {
        llvmTarget = LlvmTarget.WASM32
        val bad = when {
            alloc == "mimalloc" -> "--target=wasm supports --alloc pool or malloc"
            gc == DEFAULT_GC -> "--target=wasm has no threads for the $gc collector; use --gc perceus, incremental or rc"
            links.isNotEmpty() -> "--target=wasm does not support --link"
            else -> null
        }
        if (bad != null) { fprintf(stderr, "%s\n", bad); exit(2); return }
    }
    if (gcRuntime != "zig" && gcRuntime != "c") {
        fprintf(stderr, "--gc-runtime must be zig or c (got %s)\n", gcRuntime); exit(2); return
    }
    val cc = o.cc ?: if (wasm32) (getenv("NK_WASM_CC")?.toKString() ?: "zig cc -target wasm32-wasi") else findCc()
    // A compiler command with arguments (`zig cc ...`) is split into words (toolArgv); majorVersion runs it the same way.
    val ccArgv = toolArgv(cc)
    if (!target.implemented) { fprintf(stderr, "target %s is not supported yet\n", target.flag); exit(1); return }
    if (input == null) usageExit("no input file")
    if (output == null) usageExit("no output file (-o <output>)")
    // GC: caps/metadata and C sources under <gcDir>; Zig static libs under <zigLibDir>/libgc-<name>.a.
    // Only the collector backend is zig|c; runtime.c is always the shared ZKotlin runtime.
    val gcDir = envGcDir() ?: (runtime.substringBeforeLast('/', ".") + "/../../native/gc/c")
    // The collector name is validated before its caps are read (it is a path component).
    fun checkGc(name: String): Boolean {
        if (name.isEmpty() || '/' in name || name == "." || name == "..") { fprintf(stderr, "unknown --gc %s\n", name); exit(2); return false }
        if (access("$gcDir/$name/caps", F_OK) != 0 && access("$gcDir/$name/gc.c", F_OK) != 0) {
            fprintf(stderr, "unknown --gc %s: no %s/%s/caps or %s/%s/gc.c (set ZGC_DIR or use bin/zkotlinc)\n", name, gcDir, name, gcDir, name)
            exit(2); return false
        }
        return true
    }
    if (!arc && !checkGc(gc)) return
    // A GC whose caps file lists "deferred" needs deferred-RC code generation (see NativeBackend.deferredRc).
    if (arc) deferredRc = false else run {
        val caps = if (access("$gcDir/$gc/caps", F_OK) == 0) (try { readFile("$gcDir/$gc/caps") } catch (e: CompileError) { "" }) else ""
        deferredRc = caps.split(Regex("\\s+")).contains("deferred")
    }
    val sourceFile = input.substringAfterLast('/').ifEmpty { DEBUG_DEFAULT_FILE }
    val sourceDir = if ('/' in input) input.substringBeforeLast('/') else DEBUG_DEFAULT_DIR
    val lowered = try { compileToIr(readFile(input), sourceFile, sourceDir, emitDebugInfo = emitLl || onlyIr, companionBlocks = envZk("COMPANION_BLOCKS") != "0") } catch (e: CompileError) {
        fprintf(stderr, "%s: error: %s\n", input, e.message); exit(1); return
    }
    if (arc && !reportArcCycles(input, o.arcCycles ?: "warn")) { exit(1); return }
    val ir = if (arc && o.arcOpt != "off") {
        val (optimized, st) = arcOptimize(lowered)
        if (o.arcOpt == "report") fprintf(stderr, "arc-opt: removed %d retains and %d releases, %d of the retains across basic blocks (%d retains, %d releases before)\n",
            st.removedRetains, st.removedReleases, st.acrossBlocks, st.retains, st.releases)
        optimized
    } else lowered
    // The first tool reading the program IR determines its intrinsic signatures.
    val optTool by lazy { findOpt(optPath, majorVersion(cc)) }
    if (onlyIr) {
        val reader = if (noOpt) cc else optTool ?: cc
        writeFile(output, coroutineIr(ir, majorVersion(reader)))
        return
    }
    // Same IR for compact and rc (neither defers RC); only the linked collector differs.
    if (jsAutoGc && !allocatesCyclic(ir)) { gc = JS_ACYCLIC_GC; if (!checkGc(gc)) return }
    // wasm32 archives (wasm) and bitcode (js) live under their own prefix so they never replace the host ones in zig-out/lib.
    val zigLibDir = envZk(if (wasm32) "GC_ZIG_WASM_LIB_DIR" else "GC_ZIG_LIB_DIR")
        ?: (runtime.substringBeforeLast('/', ".") + "/../../native/gc/zig/" + (if (wasm32) WASM_ZIG_PREFIX else "zig-out") + "/lib")
    val gcFlags = if (arc) "" else if (access("$gcDir/$gc/config.sh", F_OK) == 0) {
        exec(listOf("sh", "$gcDir/$gc/config.sh"), Io.Capture).takeIf { it.status == 0 }
            ?.output?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
            ?: run { fprintf(stderr, "error: %s/%s/config.sh failed\n", gcDir, gc); exit(1); return }
    } else ""
    if (target == Target.JS) {
        if (gcRuntime != "zig") { fprintf(stderr, "--target=js links the Zig collector (--gc-runtime=zig)\n"); exit(2); return }
        if (leakCheck || links.isNotEmpty()) { fprintf(stderr, "--target=js does not support --leak-check or --link\n"); exit(2); return }
        buildJs(ir, output, runtime, gc, gcDir, gcFlags, zigLibDir, cc, optPath, emitLl, minify)
        return
    }
    // The ARC runtime's own archives: one with the --leak-check hook, one without (compiler/runtime/arc/build.zig).
    val arcDir = runtime.substringBeforeLast('/', ".") + "/arc"
    val gcObjPath = if (arc) {
        val lib = (envZk("ARC_LIB_DIR") ?: "$arcDir/zig-out/lib") + (if (leakCheck) "/libzkarc-lc.a" else "/libzkarc.a")
        if (access(lib, F_OK) != 0) {
            fprintf(stderr, "error: ARC runtime archive missing: %s\n" +
                "Direct zkotlinc.kexe does not build it. Use bin/zkotlinc, or cd compiler/runtime/arc && zig build (Zig 0.17.1), " +
                "or set ZKOTLIN_ARC_LIB_DIR\n", lib)
            exit(1); return
        }
        // Machine code, like a Zig collector archive: clang's LTO cannot read it.
        if (hasLto(cflags)) cflags = stripLto(cflags)
        lib
    } else if (gcRuntime == "c") {
        val gcSrc = "$gcDir/$gc/gc.c"
        if (access(gcSrc, F_OK) != 0) {
            fprintf(stderr, "unknown --gc %s: no %s\n", gc, gcSrc); exit(2); return
        }
        gcSrc
    } else {
        val lib = "$zigLibDir/libgc-$gc.a"
        if (access(lib, F_OK) != 0) {
            fprintf(stderr, "error: Zig GC archive missing: %s\n" +
                "Direct zkotlinc.kexe does not rebuild libs. Use bin/zkotlinc (runs zig build gc-libs), or\n" +
                "cd native/gc/zig && zig build gc-libs%s  (Zig 0.17.1), or set %s, or --gc-runtime=c\n", lib,
                if (wasm) " -Dtarget=wasm32-wasi -Dperceus-generations=false -p $WASM_ZIG_PREFIX" else "",
                if (wasm) "ZKOTLIN_GC_ZIG_WASM_LIB_DIR" else "ZKOTLIN_GC_ZIG_LIB_DIR")
            exit(1); return
        }
        // libgc is LLVM machine code: Clang LTO cannot inspect a Zig archive.
        // Keep native code opaque and optimize the generated program only. wasm-ld (lld) links LTO bitcode
        // with a machine-code archive, so wasm keeps -flto for the program and runtime.c.
        if (!wasm && hasLto(cflags)) cflags = stripLto(cflags)
        lib
    }
    val defs = listOfNotNull(if (alloc == "pool") "-DRT_POOL" else null, if (alloc == "malloc") "-DRT_PLAIN_MALLOC" else null,
        if (leakCheck) "-DRT_LEAKCHECK" else null)
    if (target == Target.JVM) {
        val opt = optTool ?: run { fprintf(stderr, "error: LLVM opt not found (--opt <path> or NK_OPT); the jvm target needs it\n"); exit(1); return }
        try { linkJvm(coroutineIr(ir, majorVersion(opt)), output, runtime, gcObjPath, defs + "-I$gcDir" + words(gcFlags), links, cc, opt, emitLl) }
        catch (e: CompileError) { fprintf(stderr, "%s: error: %s\n", input, e.message); exit(1) }
        return
    }
    val ll = "$output.ll"
    val reader = if (noOpt) cc else optTool ?: cc
    val programIr = coroutineIr(ir, majorVersion(reader))
    writeFile(ll, if (wasm) wasmKeepHotCalls(programIr) else programIr)
    val link = if (alloc == "mimalloc") {
        val dir = findMimalloc() ?: run {
            remove(ll)
            fprintf(stderr, "error: mimalloc not found (default --alloc mimalloc). Install it (brew install mimalloc), " +
                "set ZKOTLIN_MIMALLOC_DIR to the directory containing libmimalloc, or use --alloc malloc\n")
            exit(1); return
        }
        listOf("-L$dir", "-lmimalloc", "-Wl,-rpath,$dir")
    } else emptyList()
    var linkLl = ll
    val tmps = ArrayList<String>()
    fun cleanup() { if (!emitLl) { remove(ll); tmps.forEach { remove(it) } } }
    if (!noOpt) {
        val opt = optTool ?: run {
            cleanup()
            fprintf(stderr, "error: LLVM opt not found (or not executable). Pass --opt <path>, set NK_OPT, put opt on PATH, " +
                "install LLVM (e.g. brew install llvm, or mise install in the repo), or use --no-opt\n")
            exit(1); return
        }
        fun run1(argv: List<String>) { val r = exec(argv).status; if (r != 0) { cleanup(); fprintf(stderr, "command failed (%d): %s\n", r, cmdline(argv)); exit(1) } }
        val optMajor = majorVersion(opt); val ccMajor = majorVersion(cc)
        if (optMajor != null && ccMajor != null && optMajor > ccMajor) {
            // The C compiler's LLVM cannot read IR written by a newer opt (attribute syntax changes). Compiling the
            // Kotlin IR with the newer llc instead loses runtime LTO and measured 7-125% slower, so this is an error.
            cleanup()
            fprintf(stderr, "error: opt %s is LLVM %d, newer than %s (LLVM %d), which cannot read its IR. Use an opt of " +
                "LLVM <= %d (e.g. conda:llvm-tools %d.x via mise, or --opt/NK_OPT), or --no-opt\n", opt, optMajor, cc, ccMajor, ccMajor)
            exit(1); return
        }
        linkLl = "$output.opt.ll"; tmps.add(linkLl)
        // With LTO the link step runs the full O3 pipeline once; opt then runs the matching LTO pre-link pipeline
        // (a standalone default<O3> before LTO optimizes twice and was up to 2x slower on closures/dispatch/matmul).
        val pipeline = if (hasLto(cflags)) "lto-pre-link<O3>" else "default<O3>"
        run1(listOf(opt, "-passes=$pipeline", "-S", ll, "-o", linkLl))
        if (wasm) outlineWasmLoops(opt, linkLl, output, tmps)?.let { linkLl = it }
    }
    // wasm: deep recursion lives on the engine stack; the linear-memory shadow stack holds only address-taken
    // locals. 8 MiB matches the native default; -s drops the names section.
    val wasmLd = if (wasm) listOf("-s", "-Wl,-z,stack-size=8388608") else emptyList()
    val cmd = ccArgv + words(cflags) + defs + wasmLd + listOf("-Wno-override-module", "-I$gcDir") + (if (arc) listOf("-I$arcDir/include") else emptyList()) + words(gcFlags) +
        listOf(linkLl, runtime, gcObjPath) + link + links + listOf("-lm", "-o", output)  // kotlin.math: libm is apart from libc on Linux
    val rc = exec(cmd).status
    cleanup()
    if (rc != 0) { fprintf(stderr, "clang failed (%d): %s\n", rc, cmdline(cmd)); exit(1) }
}

/**
 * wasm: outlines the inner loops of the run-once entry ([wasmOutlineLoopBlocks]) from the optimized program [ll];
 * returns the new IR file, or null when there is nothing to outline or a step fails (the program stays as it was).
 */
private fun outlineWasmLoops(opt: String, ll: String, output: String, tmps: MutableList<String>): String? {
    val named = "$output.named.ll"; val blocks = "$output.blocks"; val out = "$output.outlined.ll"
    tmps.add(named); tmps.add(blocks); tmps.add(out)
    val info = execLines(listOf(opt, "-passes=instnamer,print<loops>", "-S", ll, "-o", named), mergeStderr = true)
    val lines = wasmOutlineLoopBlocks(info)
    if (lines.isEmpty()) return null
    writeFile(blocks, lines.joinToString("\n", postfix = "\n"))
    val before = definedFunctions(readFile(named))
    if (exec(listOf(opt, "-passes=extract-blocks", "-extract-blocks-file=$blocks", "-S", named, "-o", out), stderr = Io.Null).status != 0) return null
    writeFile(out, wasmMarkOutlined(readFile(out), before) ?: return null)
    return out
}
