@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package zkotlin

import kotlinx.cinterop.convert
import kotlinx.cinterop.toKString
import platform.posix.*
import zkotlin.jvm.JvmBackend
import zkotlin.jvm.MethodTooLarge

/*
 * `--target jvm` link step. The program IR, compiler/runtime/runtime.c, the collector's gc.c and
 * compiler/runtime/jvm/libc.c are compiled to LLVM bitcode, linked (llvm-link), optimized as one module (opt), and
 * translated to one JVM class by JvmBackend. The Java runtime (compiler/runtime/jvm/KxRt.java) is compiled once
 * with javac and cached next to the compiler build. The output is an executable jar: a short `sh` prefix that runs
 * `java -jar "$0"`, followed by the jar itself (zip readers locate the archive from its end).
 */

/** Class name of the translated program inside the jar. */
private const val MAIN_CLASS = "Main"

/**
 * JVM options of the launcher prefix (sh words, quoted where the shell could glob). The launcher is part of the
 * output program (a `sh` script by design, so the jar runs as `./out`); the driver itself runs no shell. No tiered-JIT size limit
 * (translated functions can be large); the program's own methods are compiled after 1/20 of the usual invocation
 * and loop counts (a translated method is hot from its first call, and short programs otherwise run mostly
 * interpreted); `quiet` keeps the CompileCommand banner off stdout.
 */
private const val JVM_OPTS = "-XX:-DontCompileHugeMethods -XX:CompileCommand=quiet " +
    "'-XX:CompileCommand=CompileThresholdScaling,$MAIN_CLASS::*,0.05'"

/** Runs [argv]; on a non-zero exit runs [cleanup] and throws [CompileError] naming the command. */
private fun run(argv: List<String>, cleanup: () -> Unit) {
    try { execChecked(argv) } catch (e: CompileError) { cleanup(); throw e }
}

/** Runs [step] (file operations); on [CompileError] runs [cleanup] first. */
private inline fun <T> step(cleanup: () -> Unit, step: () -> T): T =
    try { step() } catch (e: CompileError) { cleanup(); throw e }

/** Names of the C functions KxRt.java provides (`public static <type> name(`). */
private fun runtimeFunctions(src: String): Set<String> =
    Regex("""public static (?:final )?[\w.\[\]]+ (\w+)\(""").findAll(src).map { it.groupValues[1] }.toSet()

/** Tool next to [opt] (same LLVM install), else on PATH. */
private fun sibling(opt: String, tool: String): String {
    val p = opt.substringBeforeLast('/', "") + "/" + tool
    return if (opt.contains('/') && access(p, X_OK) == 0) p else tool
}

/** JDK tool from ${'$'}JAVA_HOME/bin, else on PATH. */
private fun jdkTool(tool: String): String =
    getenv("JAVA_HOME")?.toKString()?.let { "$it/bin/$tool" }?.takeIf { access(it, X_OK) == 0 } ?: tool

/**
 * Compiles the Java runtime unless the cached classes in [dir] are newer than [src]. Returns [dir].
 * The cache lives next to the compiler build (shared by all outputs), so javac runs once per KxRt.java change.
 */
private fun runtimeClasses(src: String, dir: String): String {
    if (fileMtime("$dir/KxRt.class") >= fileMtime(src) && fileMtime(src) >= 0) return dir
    mkdirs(dir)
    run(listOf(jdkTool("javac"), "-nowarn", "--add-exports", "java.base/jdk.internal.misc=ALL-UNNAMED", "-d", dir, src)) {}
    return dir
}

/** The program's functions each function of [ir] calls directly, one entry per call. */
internal fun directCalls(ir: String): Map<String, List<String>> {
    val calls = LinkedHashMap<String, ArrayList<String>>()
    var body = ArrayList<String>()
    // `@name(` after [from]; null when the first name is not what is called or defined there.
    fun name(l: String, from: Int): String? {
        val at = l.indexOf('@', from)
        val end = if (at < 0) -1 else l.indexOfAny(charArrayOf('(', ',', ')', ' '), at)
        return if (end > 0 && l[end] == '(') l.substring(at + 1, end) else null
    }
    for (l in ir.lineSequence()) {
        if (l.startsWith("define ")) { body = ArrayList(); name(l, 0)?.let { calls[it] = body } }
        else { val c = l.indexOf("call "); if (c >= 0) name(l, c)?.let { body.add(it) } }
    }
    return calls.mapValues { (_, cs) -> cs.filter { it in calls } }
}

/** Adds to [apart] functions that [function] calls (but not `alwaysinline` ones): those with one call site, or else all. False when there are no more. */
internal fun keepCalleesApart(ir: String, function: String, apart: MutableSet<String>): Boolean {
    val calls = directCalls(ir)
    // LLVM takes a function that is both for a broken module.
    val inlined = ir.lineSequence().filter { it.startsWith("define ") && ") alwaysinline" in it }.map { it.substringAfter('@').substringBefore('(') }.toSet()
    // LLVM names the parts of a split coroutine `f.resume`, `f.destroy`.
    val callees = (calls[function] ?: calls[function.substringBeforeLast('.')] ?: return false).filter { it !in inlined }
    val sites = calls.values.flatten().groupingBy { it }.eachCount()
    return apart.addAll(callees.filter { sites[it] == 1 }) || apart.addAll(callees)
}

/**
 * Links [ir] for the jvm target into the executable jar [output].
 * [runtime] is runtime.c; its directory holds jvm/KxRt.java and jvm/libc.c. [gcSrc] is the collector's gc.c,
 * [cflags] the preprocessor flags shared with the native link (-D..., -I...). [links] are extra C sources (FFI).
 * [cc] is the C compiler as given (a path, or a command with arguments, see [toolArgv]).
 */
internal fun linkJvm(ir: String, output: String, runtime: String, gcSrc: String, cflags: List<String>, links: List<String>,
                     cc: String, opt: String, keepIr: Boolean) {
    val rtDir = runtime.substringBeforeLast('/', ".")
    val kxrt = "$rtDir/jvm/KxRt.java"
    if (access(kxrt, F_OK) != 0) throw CompileError("jvm runtime not found: $kxrt")
    for (l in links) if (!l.endsWith(".c")) throw CompileError("--link $l: the jvm target links C sources (.c) only")

    val tmp = "$output.jvm-tmp"
    val ll = "$output.ll"
    fun cleanup() { removeTree(tmp); if (!keepIr) remove(ll) }
    step(::cleanup) { removeTree(tmp); mkdirs("$tmp/classes") }
    writeFile(ll, ir)

    // C sources -> bitcode. No vectorization (the translator handles scalars), no fortified libc calls, no stack
    // protector: the IR may then only call what KxRt.java provides.
    val cOpts = listOf("-O2", "-c", "-emit-llvm", "-fno-vectorize", "-fno-slp-vectorize", "-fno-stack-protector",
        "-fno-exceptions", "-fno-unwind-tables", "-fno-asynchronous-unwind-tables", "-D_FORTIFY_SOURCE=0",
        "-Wno-override-module") + cflags
    val inputs = arrayListOf(ll)
    val sources = listOf(runtime to emptyList(), gcSrc to emptyList(), "$rtDir/jvm/libc.c" to listOf("-fno-builtin")) +
        links.map { it to emptyList<String>() }
    for ((i, s) in sources.withIndex()) {
        val bc = "$tmp/in$i.bc"
        run(toolArgv(cc) + cOpts + s.second + listOf(s.first, "-o", bc), ::cleanup)
        inputs.add(bc)
    }
    run(listOf(sibling(opt, "llvm-link")) + inputs + listOf("-o", "$tmp/linked.bc"), ::cleanup)
    // Functions that stay methods of their own. LLVM inlines a function with one call site whatever its size, so a
    // `main` that only calls others can outgrow a JVM method: the module is then optimized again with its callees apart.
    val apart = LinkedHashSet<String>()
    var translated: ByteArray? = null
    while (translated == null) {
        // Whole-program optimization: everything but main is internal. Vectorizers off (no vector types on the JVM).
        run(listOf(opt, "-passes=internalize,default<O2>", "-internalize-public-api-list=main,exit", "-vectorize-loops=false",
            "-vectorize-slp=false") + apart.map { "-force-attribute=$it:noinline" } + listOf("$tmp/linked.bc", "-S", "-o", "$tmp/opt.ll"), ::cleanup)
        if (keepIr) step(::cleanup) {
            writeFileBytes("$output.linked.bc", readBytes("$tmp/linked.bc")); writeFileBytes("$output.opt.ll", readBytes("$tmp/opt.ll"))
        }
        try {
            translated = JvmBackend(readFile("$tmp/opt.ll"), MAIN_CLASS, runtimeFunctions(readFile(kxrt))).generate()
        } catch (e: MethodTooLarge) {
            if (e.function == null || !keepCalleesApart(ir, e.function, apart)) { cleanup(); throw e }
        } catch (e: CompileError) { cleanup(); throw e }
    }
    val classBytes = translated
    step(::cleanup) { writeFileBytes("$tmp/classes/$MAIN_CLASS.class", classBytes) }

    val rtClasses = runtimeClasses(kxrt, "$rtDir/../build/jvm-runtime")
    // jdk.internal.misc: Unsafe (memory); jdk.internal.util: Preconditions.checkIndex (bounds checks)
    writeFile("$tmp/manifest.txt", "Main-Class: $MAIN_CLASS\nAdd-Exports: java.base/jdk.internal.misc java.base/jdk.internal.util\n")
    step(::cleanup) {
        // cp <rtClasses>/*.class <tmp>/classes/
        val classes = globPaths(rtClasses, "") { it.endsWith(".class") }
        if (classes.isEmpty()) throw CompileError("no compiled runtime classes in $rtClasses")
        for (c in classes) writeFileBytes("$tmp/classes/${c.substringAfterLast('/')}", readBytes(c))
    }
    run(listOf(jdkTool("jar"), "--create", "--file", "$tmp/out.jar", "--manifest", "$tmp/manifest.txt", "-C", "$tmp/classes", "."), ::cleanup)
    writeFile("$tmp/launcher", "#!/bin/sh\nexec java $JVM_OPTS -jar \"\$0\" \"\$@\"\n")
    step(::cleanup) {
        concatFiles(listOf("$tmp/launcher", "$tmp/out.jar"), output)
        if (chmod(output, 493.convert()) != 0) throw CompileError("cannot make $output executable")
    }
    cleanup()
}
