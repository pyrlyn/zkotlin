package zkotlin

// Kept outside driver/ so the JVM build in mutation/jvm compiles exactly the pipeline the native driver runs.

/** Runs a `suspend fun main()` (renamed [SUSPEND_MAIN_NAME] by [renameSuspendMain]); appended after the program. */
private const val SUSPEND_MAIN_RUNNER = "fun main() = runBlocking { kxSuspendMain() }\n"
private const val SUSPEND_MAIN_NAME = "kxSuspendMain"

/**
 * Source text to LLVM IR: lex, apply the token-level rewrites (`suspend fun main()`, `@Serializable` serializers), parse,
 * merge the prelude and `Any` support, then generate code. The rewrites work on tokens, so string literals and
 * comments that merely contain `suspend fun main()` or `X.serializer()` are left alone.
 */
fun compileToIr(src: String, sourceFile: String = DEBUG_DEFAULT_FILE, sourceDir: String = DEBUG_DEFAULT_DIR, emitDebugInfo: Boolean = false, clrExceptions: Boolean = false, clrObjects: Boolean = false, clrExports: MutableSet<String>? = null, companionBlocks: Boolean = true): String {
    var any = false; var nonLocal = false
    val closureVars = HashSet<String>()
    while (true) try {
        return compileOnce(src, sourceFile, sourceDir, emitDebugInfo, clrExceptions, clrObjects, clrExports, any, nonLocal, closureVars, companionBlocks)
    } catch (x: NeedAny) { if (any) throw x; any = true } catch (x: NeedNonLocal) { if (nonLocal) throw x; nonLocal = true }
    catch (x: NeedBoxes) { if (!closureVars.addAll(x.vars)) throw x }
}

/** Thrown by the backend when values of unrelated types share a list or a map and the `Any` support is not loaded. */
class NeedAny : Exception("Any")

/** Thrown by the backend when a `return` leaves a lambda compiled to a class and [KX_NON_LOCAL] is not loaded. */
class NeedNonLocal : Exception("non-local return")

/** Thrown when lambdas taken for inlined ones became closures over the variables [vars], which are not boxed. */
class NeedBoxes(val vars: Set<String>) : Exception("captured variables")

private fun compileOnce(src: String, sourceFile: String, sourceDir: String, emitDebugInfo: Boolean, clrExceptions: Boolean, clrObjects: Boolean, clrExports: MutableSet<String>?, forceAny: Boolean, forceNonLocal: Boolean, closureVars: Set<String>, companionBlocks: Boolean): String {
    val previous = compilationContext
    compilationContext = CompilationContext()
    compilationContext.companionBlocks = companionBlocks
    compilationContext.forceAny = forceAny
    compilationContext.forceNonLocal = forceNonLocal
    compilationContext.closureVars.addAll(closureVars)
    compilationContext.sourceFile = sourceFile
    compilationContext.sourceDir = sourceDir
    compilationContext.emitDebugInfo = emitDebugInfo
    compilationContext.clrExceptions = clrExceptions
    compilationContext.clrObjects = clrObjects
    // stripCombinedBindings is a source-load rewrite only (//@zk prefix, kn-block drop); prelude still uses Lexer directly.
    return try {
        compileInContext(stripCombinedBindings(src), clrExports).also { compilationContext.missingBoxes.let { if (it.isNotEmpty()) throw NeedBoxes(it) } }
    } finally { compilationContext = previous }
}

/** `kotlin.math.max(a, b)` -> `max(a, b)`, `kotlin.random.Random` -> `Random` and `kotlin.Boolean` -> `Boolean`, unless the program declares that name. */
private fun unqualifyLibrary(toks: List<Tok>): List<Tok> {
    val ts = toks.filter { it.k != K.NL }.map { it.s }
    if ("kotlin" !in ts) return toks
    val declared = ts.indices.filter { it > 0 && ts[it - 1] in setOf("fun", "val", "var", "class", "object", "interface") }.map { ts[it] }.toSet()
    val out = ArrayList<Tok>(toks.size); var i = 0
    while (i < toks.size) {
        if (i + 4 < toks.size && toks[i].k == K.ID && toks[i].s == "kotlin" && toks[i + 1].s == "." && (i == 0 || toks[i - 1].s !in setOf("import", "package", "."))) {
            val at = if (toks[i + 2].s in setOf("math", "random", "collections", "properties", "text", "io", "ranges", "sequences", "comparisons", "reflect", "system") && toks[i + 3].s == ".") i + 4 else i + 2
            if (toks[at].s !in declared && (toks[at].s in LIBRARY_TYPE_NAMES || at == i + 4)) i = at
        }
        out.add(toks[i++])
    }
    return out
}

private fun compileInContext(source: String, clrExports: MutableSet<String>?): String {
    val written = Lexer(source).lex()
    val src = uniqueNestedNames(source, written)
    var toks = unqualifyLibrary(if (src === source) written else Lexer(src).lex())
    // Text whose words decide which prelude parts are merged (withPrelude / withAny scan it), with the generated code.
    var text = src
    renameSuspendMain(toks)?.let { renamed ->
        text = "$src\n$SUSPEND_MAIN_RUNNER"
        toks = appendSource(renamed, SUSPEND_MAIN_RUNNER, src)
    }
    // The parts of the library that the regular expressions are written with.
    if (usesRegex(text)) text = "$text\n$REGEX_LIBRARY"
    withSerializable(text, toks)?.let { (rewritten, gen) ->
        toks = appendSource(rewritten, gen, text)
        text = "$text\n$gen"
    }
    // Match source visibility in declaration order against the names assigned by
    // renameOverloads. Prelude functions and synthetic helpers stay internal.
    val visibility = if (clrExports == null) null else mutableMapOf<String, MutableList<Boolean>>()
    val program = Parser(toks).program(visibility)
    val ir = compileGenerics(withAny(text, withPrelude(text, program)))
    if (clrExports != null && visibility != null) for ((name, flags) in visibility) {
        val overloads = Overloads.map[name]
        if (overloads == null) {
            if (flags.singleOrNull() == true) clrExports.add(name)
        } else if (overloads.size == flags.size) {
            for (i in flags.indices) if (flags[i]) clrExports.add(overloads[i].name)
        }
    }
    return ir
}

/**
 * Tokens of a top-level `suspend fun main()` at the start of a line renamed to [SUSPEND_MAIN_NAME]; null when there is
 * none. Line numbers are unchanged.
 */
private fun renameSuspendMain(toks: List<Tok>): List<Tok>? {
    var depth = 0; var hit = false
    val out = toks.toMutableList()
    for ((i, t) in toks.withIndex()) {
        if (t.k == K.OP && t.s == "{") depth++ else if (t.k == K.OP && t.s == "}") depth--
        if (depth != 0 || t.k != K.ID || t.s != "suspend" || i + 4 >= toks.size) continue
        // A top-level declaration may follow `;` on the same line (`fun f() = 1; suspend fun main()`).
        if (i > 0) {
            val prev = toks[i - 1]
            if (prev.k != K.NL && !(prev.k == K.OP && prev.s == ";")) continue
        }
        val f = toks[i + 1]; val m = toks[i + 2]; val l = toks[i + 3]; val r = toks[i + 4]
        if (f.k == K.ID && f.s == "fun" && m.k == K.ID && m.s == "main" && l.k == K.OP && l.s == "(" && r.k == K.OP && r.s == ")") {
            out[i + 2] = Tok(K.ID, SUSPEND_MAIN_NAME, m.line); hit = true
        }
    }
    return if (hit) out else null
}

/**
 * [toks] (ending with EOF) followed by the tokens of [code], which is numbered as if it were appended to [text] after a
 * newline (the line numbers the former text-level rewrite gave it).
 */
fun appendSource(toks: List<Tok>, code: String, text: String): List<Tok> {
    val line = text.count { it == '\n' } + 2
    return toks.dropLast(1) + Tok(K.NL, "\n", toks.last().line) + Lexer(code, line).lex()
}
