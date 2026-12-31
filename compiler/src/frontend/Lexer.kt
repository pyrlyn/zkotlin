package zkotlin

/** A compile error; the driver prints it as `<input>: error: <message>` and exits 1. */
open class CompileError(msg: String) : Exception(msg)

/** Token kinds. */
enum class K { ID, INT, CHAR, DBL, STR, OP, NL, EOF }

/** A `${...}` or `$name` piece inside a string literal; parsed later as an expression. [at] is the code's offset in the source. */
class TemplateCode(val code: String, val line: Int, val at: Int)

/** One token with its kind, text, line and, for literals, the parsed value; [at] is the offset of a name in the source. */
class Tok(
    val k: K, val s: String, val line: Int,
    val num: Long = 0, val isLong: Boolean = false, val unsigned: Boolean = false,
    val dbl: Double = 0.0, val flt: Boolean = false, val parts: List<Any> = emptyList(),
    val minLongOnly: Boolean = false, val at: Int = -1, val quoted: Boolean = false,
)

private val OPS = listOf(
    "===", "!==", "?.", "?:", "..", "->", "++", "--", "&&", "||", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "::", "!!",
    "+", "-", "*", "/", "%", "<", ">", "=", "!", "(", ")", "{", "}", "[", "]", ",", ".", ":", ";", "?", "@",
)

private val DIAG = Regex("""<![A-Z_]+(\([^)]*\))?(, *[A-Z_]+(\([^)]*\))?)*!>""")

/** Radix of a `0x` literal, and of a `0b` literal. */
private const val HEX_RADIX = 16
private const val BIN_RADIX = 2

private fun hexDigit(c: Char) = c in "0123456789abcdefABCDEF"

/** Turns source text into tokens; [lex] returns them all. */
class Lexer(private val src: String, private var line: Int = 1) {
    private var i = 0
    private val out = ArrayList<Tok>()
    private val jsFunSites = ArrayList<Int>()

    fun lex(): List<Tok> {
        while (i < src.length) {
            val c = src[i]
            when {
                c == '\n' -> { out.add(Tok(K.NL, "\n", line)); line++; i++ }
                c == ' ' || c == '\t' || c == '\r' -> i++
                src.startsWith("//", i) -> while (i < src.length && src[i] != '\n') i++
                src.startsWith("/*", i) -> blockComment()
                c.isDigit() -> number()
                // Annotations (`@Ann`, `@file:Ann(...)`, `@a.b.Ann`, `@[A B]`) have no effect here; labels (`x@`, `break@x`) are glued.
                c == '@' && (i == 0 || !(src[i - 1].isLetterOrDigit() || src[i - 1] == '_' || src[i - 1] == '`')) &&
                    i + 1 < src.length && (src[i + 1].isLetter() || src[i + 1] == '_' || src[i + 1] == '[') -> skipAnnotation()
                c == '`' && src.indexOf('`', i + 1).let { e -> e > i + 1 && '\n' !in src.substring(i + 1, e) } -> {
                    // Backtick identifier: characters outside [A-Za-z0-9_$] are escaped so the name stays a valid symbol.
                    val e = src.indexOf('`', i + 1)
                    val raw = src.substring(i + 1, e)
                    // `_` alone is a placeholder (skipped destructuring entry, unused parameter); `` `_` `` is a real name.
                    val name = if (raw == "_") "_x5f_"
                        else raw.map { ch -> if (ch.isLetterOrDigit() || ch == '_' || ch == '$') ch.toString() else "_x${ch.code.toString(16)}_" }.joinToString("")
                    out.add(Tok(K.ID, if (name[0].isDigit()) "_$name" else name, line, quoted = true))
                    i = e + 1
                }
                c.isLetter() || c == '_' -> {
                    val st = i
                    while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_')) i++
                    out.add(Tok(K.ID, src.substring(st, i), line, at = st))
                }
                src.startsWith("\"\"\"", i) -> rawString()
                c == '"' -> string()
                // Diagnostic markup in upstream test data (`<!NAME!>expr<!>`) is not code.
                src.startsWith("<!>", i) -> i += 3
                c == '<' && DIAG.matchAt(src, i) != null -> i += DIAG.matchAt(src, i)!!.value.length
                src.startsWith("..<", i) -> { out.add(Tok(K.ID, "until", line)); i += 3 }
                c == '\'' -> char()
                else -> {
                    val op = OPS.firstOrNull { src.startsWith(it, i) }
                        ?: throw CompileError("line $line: unexpected character '$c'")
                    out.add(Tok(K.OP, op, line)); i += op.length
                }
            }
        }
        // Dropping @JsFun from an external function would bind a JS expression to a C symbol.
        // Look at tokens so comments, newlines and the annotation argument cannot affect the check.
        for (site in jsFunSites) {
            var j = site
            while (j < out.size && (out[j].k == K.NL || out[j].s in setOf("public", "private", "internal", "inline"))) j++
            if (j < out.size && out[j].k == K.ID && out[j].s == "external")
                throw CompileError("line ${out[j].line}: @JsFun external functions require unsupported JavaScript interop")
        }
        out.add(Tok(K.EOF, "<eof>", line))
        return out
    }

    private fun skipBalanced(open: Char, close: Char) {
        var d = 0
        while (i < src.length) {
            val ch = src[i]
            when {
                ch == '"' -> { i++; while (i < src.length && src[i] != '"') { if (src[i] == '\\') i++; i++ } }
                ch == '\n' -> line++
                ch == open -> d++
                ch == close -> { d--; if (d == 0) { i++; return } }
            }
            i++
        }
    }

    private fun skipAnnotation() {
        i++
        if (src[i] == '[') { skipBalanced('[', ']'); return }
        fun name() { while (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_' || src[i] == '.')) i++ }
        val start = i
        name()
        if (src.substring(start, i) in setOf("JsFun", "kotlin.js.JsFun", "kotlin.wasm.JsFun"))
            jsFunSites.add(out.size)
        if (i < src.length && src[i] == ':' && (i + 1 < src.length && src[i + 1] != ':')) {
            i++
            if (i < src.length && src[i] == '[') { skipBalanced('[', ']'); return }
            name()
        }
        if (i < src.length && src[i] == '<') skipBalanced('<', '>')
        if (i < src.length && src[i] == '(') skipBalanced('(', ')')
    }

    // A run of underscores is allowed only between digits of the same component.
    private fun checkSeparators(start: Int) {
        if (start < i && (src[start] == '_' || src[i - 1] == '_'))
            throw CompileError("line $line: invalid underscore in numeric literal")
    }

    private fun number() {
        val st = i
        if (src.startsWith("0x", i) || src.startsWith("0X", i)) {
            i += 2
            val ds = i
            while (i < src.length && (hexDigit(src[i]) || src[i] == '_')) i++
            // `0xGG` used to be swallowed by isLetterOrDigit and then crash in toULong; `0x1g` is not a literal plus a name.
            if (i < src.length && (src[i].isLetterOrDigit() || src[i] == '_') && src[i] !in "uUL")
                throw CompileError("line $line: invalid hex literal")
            checkSeparators(ds)
            val body = src.substring(ds, i).replace("_", "")
            if (body.isEmpty()) throw CompileError("line $line: invalid hex literal")
            val v = body.toULongOrNull(HEX_RADIX)?.toLong() ?: throw CompileError("line $line: integer literal out of range: $body")
            suffix(v, st); return
        }
        if (src.startsWith("0b", i) || src.startsWith("0B", i)) {
            i += 2
            val ds = i
            while (i < src.length && (src[i] == '0' || src[i] == '1' || src[i] == '_')) i++
            // `0b102` used to stop at `2` and lex a second decimal literal.
            if (i < src.length && src[i].isDigit()) throw CompileError("line $line: invalid binary literal")
            checkSeparators(ds)
            val body = src.substring(ds, i).replace("_", "")
            if (body.isEmpty()) throw CompileError("line $line: invalid binary literal")
            val v = body.toULongOrNull(BIN_RADIX)?.toLong() ?: throw CompileError("line $line: integer literal out of range: $body")
            suffix(v, st); return
        }
        while (i < src.length && (src[i].isDigit() || src[i] == '_')) i++
        checkSeparators(st)
        val frac = i + 1 < src.length && src[i] == '.' && src[i + 1].isDigit()
        val exp = !frac && i + 1 < src.length && (src[i] == 'e' || src[i] == 'E') && (src[i + 1].isDigit() || src[i + 1] == '-' || src[i + 1] == '+' || src[i + 1] == '_')
        if (frac || exp) {
            if (frac) {
                i++
                val fractionAt = i
                while (i < src.length && (src[i].isDigit() || src[i] == '_')) i++
                checkSeparators(fractionAt)
            }
            if (i < src.length && (src[i] == 'e' || src[i] == 'E')) {
                i++
                if (i < src.length && (src[i] == '+' || src[i] == '-')) i++
                val expAt = i
                while (i < src.length && (src[i].isDigit() || src[i] == '_')) i++
                checkSeparators(expAt)
                if (i == expAt) throw CompileError("line $line: bad floating-point exponent")
            }
            val text = src.substring(st, i).replace("_", "")
            val f = i < src.length && (src[i] == 'f' || src[i] == 'F'); if (f) i++
            val dbl = try {
                // Kotlin/Native can wrap a very long decimal exponent while parsing.
                // Beyond the mantissa length plus 400, even a Double must underflow
                // or overflow (unless its mantissa is zero).
                val mark = text.indexOf('e', ignoreCase = true)
                val normalized = if (mark < 0) text else {
                    val exponent = text.substring(mark + 1)
                    val limit = mark.toLong() + 400
                    val bounded = exponent.toLongOrNull()?.coerceIn(-limit, limit)
                        ?: if (exponent.startsWith('-')) -limit else limit
                    text.substring(0, mark + 1) + bounded
                }
                if (f) normalized.toFloat().toDouble() else normalized.toDouble()
            } catch (_: NumberFormatException) {
                throw CompileError("line $line: bad floating-point literal: $text")
            }
            out.add(Tok(K.DBL, text, line, dbl = dbl, flt = f)); return
        }
        if (i < src.length && (src[i] == 'f' || src[i] == 'F') && !(i + 1 < src.length && (src[i + 1].isLetterOrDigit() || src[i + 1] == '_'))) {
            val text = src.substring(st, i).replace("_", ""); i++
            out.add(Tok(K.DBL, text, line, dbl = text.toFloat().toDouble(), flt = true)); return
        }
        val digits = src.substring(st, i).replace("_", "")
        val v = digits.toULongOrNull()?.toLong() ?: throw CompileError("line $line: integer literal out of range: $digits")
        suffix(v, st, allowMinLong = true)
    }

    private fun suffix(v: Long, st: Int, allowMinLong: Boolean = false) {
        var long = false; var unsigned = false
        if (i < src.length && (src[i] == 'u' || src[i] == 'U')) { unsigned = true; i++ }
        if (i < src.length && src[i] == 'L') { long = true; i++ }
        if (!unsigned && v < 0) {
            if (allowMinLong && v == Long.MIN_VALUE) {
                out.add(Tok(K.INT, src.substring(st, i), line, num = v, isLong = true, unsigned = false, minLongOnly = true))
                return
            }
            throw CompileError("line $line: integer literal out of range: ${src.substring(st, i)}")
        }
        out.add(Tok(K.INT, src.substring(st, i), line, num = v, isLong = long, unsigned = unsigned))
    }

    private fun escape(): Char {
        if (i + 1 >= src.length) throw CompileError("line $line: unterminated escape")
        val e = src[i + 1]; i += 2
        return when (e) {
            'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; 'b' -> '\b'; '0' -> '\u0000'
            '\\', '"', '\'', '$' -> e
            'u' -> {
                // `\uXXXX`: exactly four hex digits, one UTF-16 code unit (surrogate pairs are two escapes, as in Kotlin).
                val hex = if (i + 4 <= src.length) src.substring(i, i + 4) else ""
                if (hex.length != 4 || hex.any { it !in "0123456789abcdefABCDEF" }) throw CompileError("line $line: bad unicode escape \\u$hex")
                i += 4
                hex.toInt(16).toChar().also { if (it.isSurrogate()) compilationContext.surrogateEscapes = true }
            }
            else -> throw CompileError("line $line: unknown escape \\$e")
        }
    }

    /** `/* ... */`, which nests as in Kotlin: `/* a /* b */ still comment */`. */
    private fun blockComment() {
        val startLine = line
        var d = 0
        while (true) {
            if (i >= src.length) throw CompileError("line $startLine: unterminated comment")
            when {
                src.startsWith("/*", i) -> { d++; i += 2 }
                src.startsWith("*/", i) -> { d--; i += 2; if (d == 0) return }
                else -> { if (src[i] == '\n') line++; i++ }
            }
        }
    }

    /**
     * Index just past the `}` that closes a `${'$'}{` template whose code starts at [from]. Braces inside nested string,
     * raw-string and char literals (`"${'$'}{"}"}"`, `"${'$'}{'{'}"`) and comments do not count.
     */
    private fun templateEnd(from: Int): Int {
        var d = 1; var j = from
        fun unterminated(): Nothing = throw CompileError("line $line: unterminated template")
        while (d > 0) {
            if (j >= src.length) unterminated()
            val ch = src[j]
            when {
                src.startsWith("\"\"\"", j) -> {
                    j += 3
                    while (true) {
                        if (j >= src.length) unterminated()
                        if (src.startsWith("\"\"\"", j) && !src.startsWith("\"\"\"\"", j)) { j += 3; break }
                        if (src[j] == '$' && j + 1 < src.length && src[j + 1] == '{') { j = templateEnd(j + 2); continue }
                        j++
                    }
                }
                ch == '"' -> {
                    j++
                    while (true) {
                        if (j >= src.length || src[j] == '\n') unterminated()
                        if (src[j] == '\\') { j += 2; continue }
                        if (src[j] == '"') { j++; break }
                        if (src[j] == '$' && j + 1 < src.length && src[j + 1] == '{') { j = templateEnd(j + 2); continue }
                        j++
                    }
                }
                ch == '\'' -> {
                    // A char literal ('{', '\'', '\u007B'); a lone quote is left to the expression lexer.
                    val e = src.indexOf('\'', j + if (j + 1 < src.length && src[j + 1] == '\\') 3 else 2)
                    j = if (e > j && e - j <= 7) e + 1 else j + 1
                }
                src.startsWith("//", j) -> { while (j < src.length && src[j] != '\n') j++ }
                src.startsWith("/*", j) -> {
                    // Same nesting as blockComment(): the first `*/` does not close `/* outer /* inner */ } */`.
                    var d = 1
                    j += 2
                    while (d > 0) {
                        if (j >= src.length) unterminated()
                        when {
                            src.startsWith("/*", j) -> { d++; j += 2 }
                            src.startsWith("*/", j) -> { d--; j += 2 }
                            else -> j++
                        }
                    }
                }
                ch == '{' -> { d++; j++ }
                ch == '}' -> { d--; j++ }
                else -> j++
            }
        }
        return j
    }

    private fun char() {
        i++
        val ch = when (src.getOrNull(i)) {
            null, '\n', '\r', '\'' -> throw CompileError("line $line: bad char literal")
            '\\' -> escape()
            else -> src[i++]
        }
        if (src.getOrNull(i) != '\'') throw CompileError("line $line: bad char literal")
        i++
        out.add(Tok(K.CHAR, "'$ch'", line, num = ch.code.toLong()))
    }

    /** `"""..."""`: no escapes, may span lines; `$` templates as in ordinary strings. Extra closing quotes belong to the text. */
    private fun rawString() {
        i += 3
        val parts = ArrayList<Any>()
        val sb = StringBuilder()
        val startLine = line
        while (true) {
            if (i >= src.length) throw CompileError("line $startLine: unterminated string")
            val c = src[i]
            when {
                src.startsWith("\"\"\"", i) && !src.startsWith("\"\"\"\"", i) -> { i += 3; break }
                c == '$' && i + 1 < src.length && src[i + 1] == '{' -> {
                    val j = templateEnd(i + 2)
                    if (sb.isNotEmpty()) { parts.add(sb.toString()); sb.clear() }
                    parts.add(TemplateCode(src.substring(i + 2, j - 1), line, i + 2))
                    // A raw string's template may span lines; an ordinary string's cannot hold a newline outside nested raw strings.
                    line += src.substring(i, j).count { it == '\n' }
                    i = j
                }
                c == '$' && nameTemplateEnd() > 0 -> {
                    val j = nameTemplateEnd()
                    if (sb.isNotEmpty()) { parts.add(sb.toString()); sb.clear() }
                    parts.add(TemplateCode(src.substring(i + 1, j), line, i + 1))
                    i = j
                }
                else -> { if (c == '\n') line++; sb.append(c); i++ }
            }
        }
        if (sb.isNotEmpty() || parts.isEmpty()) parts.add(sb.toString())
        out.add(Tok(K.STR, "\"...\"", startLine, parts = parts))
    }

    private fun string() {
        i++
        val parts = ArrayList<Any>()
        val sb = StringBuilder()
        while (true) {
            if (i >= src.length) throw CompileError("line $line: unterminated string")
            val c = src[i]
            when {
                c == '"' -> { i++; break }
                c == '\\' -> sb.append(escape())
                c == '$' && i + 1 < src.length && src[i + 1] == '{' -> {
                    val j = templateEnd(i + 2)
                    if (sb.isNotEmpty()) { parts.add(sb.toString()); sb.clear() }
                    parts.add(TemplateCode(src.substring(i + 2, j - 1), line, i + 2))
                    // A raw string's template may span lines; an ordinary string's cannot hold a newline outside nested raw strings.
                    line += src.substring(i, j).count { it == '\n' }
                    i = j
                }
                c == '$' && nameTemplateEnd() > 0 -> {
                    val j = nameTemplateEnd()
                    if (sb.isNotEmpty()) { parts.add(sb.toString()); sb.clear() }
                    parts.add(TemplateCode(src.substring(i + 1, j), line, i + 1))
                    i = j
                }
                c == '\n' -> throw CompileError("line $line: newline in string")
                else -> { sb.append(c); i++ }
            }
        }
        if (sb.isNotEmpty() || parts.isEmpty()) parts.add(sb.toString())
        out.add(Tok(K.STR, "\"...\"", line, parts = parts))
    }

    /** End of the name in a `$name` / `$`name`` template at [i], or -1 when `$` is literal text. */
    private fun nameTemplateEnd(): Int {
        if (i + 1 >= src.length) return -1
        val c = src[i + 1]
        if (c == '`') return src.indexOf('`', i + 2).let { e -> if (e > i + 2 && '\n' !in src.substring(i + 2, e)) e + 1 else -1 }
        if (!(c.isLetter() || c == '_')) return -1
        var j = i + 1
        while (j < src.length && (src[j].isLetterOrDigit() || src[j] == '_')) j++
        return j
    }
}
