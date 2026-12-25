package zkotlin

/**
 * Names of the library and of built-in types that programs also give to nested classes (`UiState.Error`, `Json.List`).
 * Nested classes become top-level ones ([Parser]), where these would stand for the library's.
 */
val LIBRARY_TYPE_NAMES = PRELUDE_EXCEPTIONS + setOf(
    "Int", "Long", "Short", "Byte", "Char", "Boolean", "Double", "Float", "UInt", "ULong", "UShort", "UByte", "String", "Unit", "Any", "Nothing", "Number",
    "Array", "List", "MutableList", "ArrayList", "Set", "MutableSet", "HashSet", "LinkedHashSet", "Map", "MutableMap", "HashMap", "LinkedHashMap",
    "Collection", "Iterable", "Iterator", "Sequence", "ArrayDeque", "Pair", "Triple", "Result", "Lazy", "Comparable", "Comparator", "CharSequence",
    "StringBuilder", "Regex", "MatchResult", "Random", "IntRange", "LongRange", "CharRange", "ClosedRange", "IndexedValue", "Entry",
    "Job", "Deferred", "Channel", "Flow", "Mutex", "Semaphore",
)

/** The name that the program wrote for a class: `Error` for the unique name `UiState__Error`. */
fun writtenName(name: String): String = compilationContext.uniqueNested[name] ?: name

/**
 * [src], whose tokens are [toks], with unique names of nested classes (`UiState__Error`) where the simple name is not
 * one: a class of the library, another nested class or a top-level one has it too. Works on the source, before the parser
 * makes nested classes top-level ones, as parts of the compiler look at the text too. Lines stay the same.
 */
fun uniqueNestedNames(src: String, toks: List<Tok>): String = NestedNames(src, toks).run()

private class NestedNames(private val src: String, private val toks: List<Tok>) {
    /** A class, object or interface: its name is at [at], and [parent] is the declaration whose body it is in. */
    private class Decl(val name: String, val at: Int, val scope: Scope, val parent: Decl?) {
        val supers = ArrayList<List<String>>()
        val body = Scope(scope, this)
        var unique = name
    }

    /** What the names between two braces mean. A null declaration is something else with the name (an enum entry). */
    private class Scope(val up: Scope?, val owner: Decl? = null) { val names = HashMap<String, Decl?>() }

    private val file = Scope(null)
    private val decls = ArrayList<Decl>()
    /** Inner classes by name: `outer.Entry()` names one through a value. */
    private val inner = HashMap<String, ArrayList<Decl>>()
    /** The scope of the names from an index on. */
    private val scopeFrom = HashMap<Int, Scope>()
    private val out = StringBuilder()
    /** How much of [src] is in [out]. */
    private var done = 0

    private fun op(i: Int, s: String) = toks.getOrNull(i)?.let { it.k == K.OP && it.s == s } == true
    private fun id(i: Int, s: String) = toks.getOrNull(i)?.let { it.k == K.ID && it.s == s } == true
    private fun next(i: Int): Int { var j = i + 1; while (toks.getOrNull(j)?.k == K.NL) j++; return j }

    fun run(): String {
        if (toks.count { it.k == K.ID && it.s in DECLARATIONS } < 2 && toks.none { it.k == K.ID && it.s == "import" }) return src
        findDeclarations()
        val count = decls.filter { it.parent != null || it.scope === file }.groupingBy { it.name }.eachCount()
        val clashing = decls.filter { it.parent != null && (it.name in LIBRARY_TYPE_NAMES || count.getValue(it.name) > 1) }
        // Outer declarations come first, so their unique names are known.
        for (d in clashing) { d.unique = d.parent!!.unique + "__" + d.name; compilationContext.uniqueNested[d.unique] = d.name }
        if (!imports() && clashing.isEmpty()) return src
        rewrite(toks, null, 0)
        return out.append(src, done, src.length).toString()
    }

    private fun findDeclarations() {
        val open = ArrayList<Scope>().apply { add(file) }
        val bodies = HashMap<Int, Scope>()
        for (i in toks.indices) {
            if (op(i, "{")) { val s = bodies[i] ?: Scope(open.last()); open.add(s); scopeFrom[i] = s }
            if (op(i, "}") && open.size > 1) { open.removeAt(open.size - 1); scopeFrom[i + 1] = open.last() }
            if (toks[i].k != K.ID || toks[i].s !in DECLARATIONS || i > 0 && toks[i - 1].s in NOT_A_DECLARATION) continue
            val at = next(i)
            // `object {` and `object : I {` have no name, `companion object` may have none.
            val named = toks.getOrNull(at)?.k == K.ID && !(id(at, "by"))
            val scope = open.last()
            val d = if (named) Decl(toks[at].s, at, scope, scope.owner) else null
            if (d != null) { decls.add(d); scope.names[d.name] = d; if (id(i - 1, "inner")) inner.getOrPut(d.name) { ArrayList() }.add(d) }
            val brace = header(if (named) at + 1 else i + 1, d) ?: continue
            if (d != null) { bodies[brace] = d.body; if (i > 0 && id(i - 1, "enum")) entries(brace, d.body) }
        }
    }

    /** Reads what stands between a declaration's name and its body; the index of the body's brace, or null without one. */
    private fun header(from: Int, d: Decl?): Int? {
        var depth = 0; var supers = false; var i = from
        while (i < toks.size) {
            val t = toks[i]
            if (t.k == K.EOF) return null
            if (t.k == K.NL && depth == 0) {
                val n = next(i)
                if (!(op(n, "{") || op(n, ":") || op(n, "(") || op(n, ",") || id(n, "where")) && !(op(i - 1, ":") || op(i - 1, ","))) return null
            }
            if (t.k == K.OP) when (t.s) {
                // The types of the constructor's parameters may be nested classes of the class itself.
                "(", "[" -> { if (depth++ == 0 && d != null) scopeFrom[i] = d.body }
                "<" -> depth++
                ")", "]", ">" -> { if (--depth == 0 && d != null) scopeFrom[i + 1] = d.scope; if (depth < 0) return null }
                "{" -> if (depth == 0) return i else depth++
                "}" -> if (--depth < 0) return null
                ";" -> if (depth == 0) return null
                ":" -> if (depth == 0) supers = true
            }
            if (supers && depth == 0 && t.k == K.ID && !op(i - 1, ".") && !id(i, "by") && !id(i - 1, "by")) d?.supers?.add(path(i))
            i++
        }
        return null
    }

    /** `A.B.C` starting at [i]. */
    private fun path(i: Int): List<String> {
        val out = arrayListOf(toks[i].s); var j = i
        while (op(j + 1, ".") && toks.getOrNull(j + 2)?.k == K.ID) { j += 2; out.add(toks[j].s) }
        return out
    }

    /** The entries of an enum class whose body starts at [brace] hide classes of the same name. */
    private fun entries(brace: Int, body: Scope) {
        var depth = 0; var i = next(brace)
        var start = true
        while (i < toks.size) {
            val t = toks[i]
            if (start && t.k == K.ID) body.names[t.s] = null
            start = depth == 0 && t.k == K.OP && t.s == ","
            if (t.k == K.OP) when (t.s) {
                "(", "[", "{" -> depth++
                ")", "]", "}" -> if (--depth < 0) return
                ";" -> if (depth == 0) return
            }
            i = next(i)
        }
    }

    /** `import a.b.UiState.Error`, also `as` another name, and `import UiState.*` of classes of the file; true if one has another name. */
    private fun imports(): Boolean {
        var renamed = false
        for (i in toks.indices) {
            if (!id(i, "import") || i > 0 && toks[i - 1].k != K.NL && !op(i - 1, ";") || toks.getOrNull(i + 1)?.k != K.ID) continue
            val names = path(i + 1)
            val end = i + 2 * names.size
            if (names[0] == "kotlin" && id(end, "as") && names.last() in LIBRARY_TYPE_NAMES) { file.names[toks[end + 1].s] = Decl(names.last(), end - 1, file, null); renamed = true; continue }
            val first = names.indices.firstOrNull { file.names[names[it]] != null } ?: continue
            val d = names.drop(first + 1).fold(file.names[names[first]]) { o, n -> o?.let { nested(it, n) } } ?: continue
            if (id(end, "as")) { file.names[toks[end + 1].s] = d; renamed = true }
            else if (op(end + 1, "*")) d.body.names.forEach { (n, x) -> if (x != null) file.names.getOrPut(n) { x } }
            else if (names.size > first + 1) file.names.getOrPut(names.last()) { d }
        }
        return renamed
    }

    /** The class [n] that `d.n` names. */
    private fun nested(d: Decl, n: String): Decl? = d.body.names[n]

    /** The class that [n] names in [scope]; classes nested in a superclass are found too. */
    private fun find(scope: Scope, n: String, seen: HashSet<Decl> = HashSet()): Decl? {
        var s: Scope? = scope
        while (s != null) {
            if (n in s.names) return s.names[n]
            s.owner?.let { o -> inherited(o, n, seen)?.let { return it } }
            s = s.up
        }
        return null
    }

    private fun inherited(d: Decl, n: String, seen: HashSet<Decl>): Decl? {
        if (!seen.add(d)) return null
        for (p in d.supers) {
            val sup = p.drop(1).fold(find(d.scope, p[0], seen)) { o, x -> o?.let { nested(it, x) } } ?: continue
            nested(sup, n)?.let { return it }
            inherited(sup, n, seen)?.let { return it }
        }
        return null
    }

    /** Copies the source of [ts], which starts at [base], with the unique names; [within] is the scope of the code of a string template. */
    private fun rewrite(ts: List<Tok>, within: Scope?, base: Int) {
        var scope = within ?: file
        /** The class that the path ending at the last token names. */
        var last: Decl? = null
        var importing = false
        for ((i, t) in ts.withIndex()) {
            if (within == null) scopeFrom[i]?.let { scope = it }
            if (t.k == K.NL) importing = false
            for (part in t.parts) if (part is TemplateCode) rewrite(Lexer(part.code, part.line).lex(), scope, base + part.at)
            if (t.k != K.ID) { if (!(t.k == K.OP && (t.s == "." || t.s == "::"))) last = null; continue }
            val before = ts.getOrNull(i - 1)?.takeIf { it.k == K.OP || it.k == K.ID }?.s
            if (t.s == "import" && (i == 0 || ts[i - 1].k == K.NL)) importing = true
            val d = when {
                importing -> null
                before == "." && last == null && ts.getOrNull(i + 1)?.s == "(" -> inner[t.s]?.singleOrNull()
                before == "." -> last?.let { nested(it, t.s) }
                before == "::" && last != null -> nested(last, t.s)
                before == "::" && (ts.getOrNull(i - 2)?.let { it.k == K.ID || it.s == ")" || it.s == ">" || it.s == "?" } == true) -> null
                before == "?." -> null
                // The name of the declaration, unless it is the receiver's type (`fun A.foo()`).
                (before == "fun" || before == "val" || before == "var") && ts.getOrNull(i + 1)?.s !in RECEIVER_ENDS -> null
                before == "@" && ts.getOrNull(i - 2)?.s !in setOf("this", "super") -> null
                else -> find(scope, t.s)
            }
            last = d
            if (d == null || d.unique == t.s || t.at < 0) continue
            out.append(src, done, base + t.at).append(d.unique)
            done = base + t.at + t.s.length
        }
    }

    private companion object {
        val DECLARATIONS = setOf("class", "object", "interface")
        val RECEIVER_ENDS = setOf(".", "?.", "?", "<")
        val NOT_A_DECLARATION = setOf("::", ".", "?.", "import", "package")
    }
}
