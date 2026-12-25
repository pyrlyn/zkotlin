package zkotlin

private val MAP_VIEWS = setOf("keys", "values", "entries")
private val VIEW_CHANGES = setOf("remove", "removeAll", "retainAll", "clear")

/**
 * A call that changes a view of a map or list at once (`m.values.removeAll { }`, `xs.subList(0, 2).sort()`): the call of
 * the library function that changes the collection itself. Null for other calls.
 */
internal fun NativeBackend.viewCall(e: CallE): CallE? {
    val c = e.callee
    if (c !is MemberE || c.safe) return null
    val view = c.recv
    if (view is NameE && (c.n in VIEW_CHANGES || c.n in LIST_CHANGES))
        lookup(view.n)?.viewOf?.let { fail("'${c.n}' of '$it' kept in a variable is not supported; change the collection itself") }
    return if (view is MemberE) mapViewCall(e, c.n, view) else if (view is CallE && c.n in LIST_CHANGES) subListCall(e, c.n, view) else null
}

/** The name of the view of a map or list that [e] is, or null. */
internal fun NativeBackend.viewName(e: E): String? {
    if (e is MemberE) return if (!e.safe && e.n in MAP_VIEWS && mapArgs(probeType(e.recv)) != null) e.n else null
    if (e !is CallE) return null
    val c = e.callee
    return if (c is MemberE && !c.safe && (c.n == "subList" || c.n == "asReversed") && probeType(c.recv) is Ty.ListTy) c.n else null
}

private fun NativeBackend.mapViewCall(e: CallE, n: String, view: MemberE): CallE? {
    if (view.safe || view.n !in MAP_VIEWS || n !in VIEW_CHANGES && n != "iterator" || mapArgs(probeType(view.recv)) == null) return null
    fun call(name: String) = CallE(MemberE(view.recv, name, false, line = e.line), emptyList(), e.args, e.lambda, line = e.line)
    if (n == "clear") return call(n)
    val these = n.endsWith("All") && e.args.singleOrNull()?.let { a -> a !is LambdaE && probeType(a)?.let { fnSig(it) } == null } == true
    val name = "kx" + view.n.replaceFirstChar { it.uppercase() } + if (these) n.removeSuffix("All").replaceFirstChar { it.uppercase() } + "These" else n.replaceFirstChar { it.uppercase() }
    if (name in extFuns) return call(name)
    return if (n == "iterator") null else fail("'${view.n}.$n' of a map with these arguments is not supported")
}

private fun NativeBackend.subListCall(e: CallE, n: String, view: CallE): CallE? {
    val c = view.callee
    if (c is MemberE && c.n == "asReversed" && viewName(view) != null) fail("'$n' of 'asReversed' is not supported; change the list itself")
    if (c !is MemberE || c.safe || c.n != "subList" || view.args.size != 2 || "kxChangePart" !in extFuns || probeType(c.recv) !is Ty.ListTy) return null
    // Kept between generation passes: lambda classes are found by the identity of their blocks.
    return compilationContext.subListCalls.getOrPut(e) {
        val part = "\$part${scopeN++}"
        val change = CallE(MemberE(NameE(part, line = e.line), n, false, line = e.line), e.typeArgs, e.args, e.lambda, line = e.line)
        CallE(MemberE(c.recv, "kxChangePart", false, line = e.line), emptyList(), view.args + LambdaE(Block(listOf(ExprS(change, line = e.line)), listOf(part), listOf(null)), line = e.line), null, line = e.line)
    }
}
