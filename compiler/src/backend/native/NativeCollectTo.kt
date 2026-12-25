package zkotlin

private val NEW_LISTS = setOf("mutableListOf", "arrayListOf", "ArrayList")
private val NEW_SETS = setOf("mutableSetOf", "hashSetOf", "linkedSetOf", "HashSet", "LinkedHashSet")
private val NEW_MAPS = setOf("mutableMapOf", "hashMapOf", "linkedMapOf", "HashMap", "LinkedHashMap")
private val TO_COLLECTION = setOf("mapTo", "mapIndexedTo", "mapNotNullTo", "flatMapTo", "filterTo", "filterNotTo")
private val TO_MAP = setOf("associateTo", "associateByTo", "associateWithTo", "groupByTo")

/**
 * `xs.mapTo(mutableSetOf()) { }`: the type of the new collection comes from what goes into it, so the call is compiled
 * as `xs.map { }.toMutableSet()`, which is the same for a collection nobody else holds. Null for other calls.
 */
internal fun NativeBackend.collectToNew(e: CallE): CallE? {
    val c = e.callee as? MemberE ?: return null
    if (c.safe || c.n != "toCollection" && c.n !in TO_COLLECTION && c.n !in TO_MAP) return null
    val into = e.args.firstOrNull() as? CallE ?: return null
    val kind = (into.callee as? NameE)?.n ?: return null
    if (into.typeArgs.isNotEmpty() || into.args.isNotEmpty() || into.lambda != null || kind in genericFuns && kind !in compilationContext.libFuns) return null
    val copy = when (kind) { in NEW_LISTS -> "toMutableList"; in NEW_SETS -> "toMutableSet"; in NEW_MAPS -> ""; else -> return null }
    if (copy.isEmpty() != (c.n in TO_MAP)) return null
    fun call(recv: E, n: String, args: List<E>, lambda: Block?) = CallE(MemberE(recv, n, false, line = e.line), emptyList(), args, lambda, line = e.line)
    val filled = if (c.n == "toCollection") c.recv else call(c.recv, c.n.removeSuffix("To"), e.args.drop(1), e.lambda)
    return if (copy.isEmpty()) filled as CallE else call(filled, copy, emptyList(), null)
}
