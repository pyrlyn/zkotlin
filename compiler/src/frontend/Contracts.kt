package zkotlin

/** What a contract says of a function that returned: `returns()`, `returns(true)`, `returns(false)`, `returns(null)`, `returnsNotNull()`. */
internal enum class Returned { ANY, TRUE, FALSE, NULL, NOT_NULL }

/** `returns(true) implies (x is T)`: when the function [returned] so, [condition] on its parameters holds. */
internal class Implication(val returned: Returned, val condition: E)

/** The [implications] of the contract of function [name], declared with the type parameters [typeParams]. */
internal class ContractD(val name: String, val typeParams: List<String>, val implications: List<Implication>)

/**
 * The contracts by the line of their function, which every rewritten copy of it keeps; null for a line with several.
 * They only give smart casts (NativeBackend.contractCasts), a `contract` block itself has no code.
 */
internal object Contracts {
    val byLine get() = compilationContext.contracts

    /** The contract of [f], which overloads and extensions have under another name. */
    fun of(f: FunD): ContractD? = byLine[f.line]?.takeIf {
        f.name !in compilationContext.libFuns && (f.name == it.name || f.name.startsWith("${it.name}\$") || "\$${it.name}" in f.name)
    }
}

/** Does the program take `contract` from `kotlin.contracts`, and not from a function of its own? */
internal fun importsContracts(toks: List<Tok>): Boolean {
    var all = false
    for (i in 0 until toks.size - 5) if (isIdTok(toks[i], "import") && isIdTok(toks[i + 1], "kotlin") && isIdTok(toks[i + 3], "contracts")) {
        if (isIdTok(toks[i + 5], "contract")) return true
        if (isOpTok(toks[i + 5], "*")) all = true
    }
    return all && (1 until toks.size).none { isIdTok(toks[it], "contract") && isIdTok(toks[it - 1], "fun") }
}
