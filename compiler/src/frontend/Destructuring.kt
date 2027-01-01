package zkotlin

/** One entry of a destructuring declaration: a local [name], read from [property] or, when null, from `componentN`. */
internal class DestructEntry(val name: String, val isVar: Boolean, val type: TypeRef?, val property: String?)

/**
 * Line of the last token of a program whose short form `val (a, b) = x` is name-based, else 0. Kotlin has one setting
 * per module (`-Xname-based-destructuring=complete`) and only then accepts a renamed entry without its own `val`, as in
 * `val (x = a) = p`: one such entry tells that all the short forms of the program read properties by name.
 */
internal fun nameBasedShortForms(toks: List<Tok>): Int = if (renamesInShortForm(toks)) toks.last().line else 0

private fun renamesInShortForm(toks: List<Tok>): Boolean {
    val t = toks.filter { it.k != K.NL }
    for (i in t.indices) {
        if (t[i].k == K.STR && t[i].parts.any { it is TemplateCode && '=' in it.code && renamesInShortForm(Lexer(it.code, it.line).lex()) }) return true
        if (!isOpTok(t[i], "(") || i == 0) continue
        val before = t[i - 1]
        // `val (`, `for ((`, `{ (` and `{ x, (`: no expression in parentheses starts with `name =` or lists names.
        if (!isIdTok(before, "val", "var") && !isOpTok(before, "{", ",") && !(isOpTok(before, "(") && i > 1 && isIdTok(t[i - 2], "for"))) continue
        var j = i + 1; var nesting = 0; var entry = true
        while (j < t.size - 1) {
            val x = t[j]
            if (nesting == 0) {
                if (isOpTok(x, ")")) break
                if (entry && (x.k != K.ID || isIdTok(x, "val", "var") && t[j + 1].k == K.ID)) break
                if (!entry && isOpTok(x, "=")) return true
                // After the name only a type or the next entry may follow.
                if (!entry && t[j - 1].k == K.ID && !isOpTok(x, ":", ",", "<", "?", ".")) break
            }
            if (isOpTok(x, "(", "<", "[")) nesting++ else if (isOpTok(x, ")", ">", "]")) nesting--
            entry = nesting == 0 && isOpTok(x, ",")
            j++
        }
    }
    return false
}
