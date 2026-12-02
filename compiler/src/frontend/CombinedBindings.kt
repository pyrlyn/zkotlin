package zkotlin

// Combined-mode markers. Must match compiler/tools/kxbindgen.kt and kxbindgen.py.
const val ZK_LINE_PREFIX = "//@zk "
const val ZK_EMPTY_LINE = "//@zk"
const val KN_BEGIN = "// kx:kn-begin"
const val KN_END = "// kx:kn-end"

/**
 * Source-load rewrite for a combined ZKotlin + Kotlin/Native binding file: drop every line from
 * a [KN_BEGIN] line through the matching [KN_END] line, and strip a leading [ZK_LINE_PREFIX]
 * (`//@zk` alone becomes an empty line). Called from [compileToIr] on the user program only;
 * the prelude still lexes its own text with [Lexer] and is not rewritten.
 *
 * When the source has neither `//@zk` nor [KN_BEGIN], the text is returned unchanged so ordinary
 * programs keep the same bytes (and the same line numbers). An unclosed [KN_BEGIN] is a
 * [CompileError]. Marker lines may end in `\r` (CRLF); the `\r` is stripped before the comparison.
 * Line numbers after a dropped block do not match the combined file.
 */
fun stripCombinedBindings(src: String): String {
    if (!src.contains(ZK_EMPTY_LINE) && !src.contains(KN_BEGIN)) return src
    return extractZkFromCombined(src)
}

internal fun extractZkFromCombined(src: String): String {
    val out = StringBuilder()
    var i = 0
    val n = src.length
    var inKn = false
    while (i < n) {
        var j = i
        while (j < n && src[j] != '\n') j++
        val line = src.substring(i, j).removeSuffix("\r")
        val hasNl = j < n
        if (inKn) {
            if (line == KN_END) inKn = false
        } else if (line == KN_BEGIN) {
            inKn = true
        } else {
            out.append(stripZkPrefix(line))
            if (hasNl) out.append('\n')
        }
        i = if (hasNl) j + 1 else n
    }
    if (inKn) throw CompileError("unclosed $KN_BEGIN")
    return out.toString()
}

private fun stripZkPrefix(line: String): String {
    if (line == ZK_EMPTY_LINE) return ""
    if (line.startsWith(ZK_LINE_PREFIX)) return line.substring(ZK_LINE_PREFIX.length)
    return line
}
