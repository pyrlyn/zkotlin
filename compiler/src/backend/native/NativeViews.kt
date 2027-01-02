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
    if (view is NameE && (c.n in VIEW_CHANGES || c.n in LIST_CHANGES)) refuseKeptView(view, c.n)
    return if (view is MemberE) mapViewCall(e, c.n, view) else if (view is CallE && c.n in LIST_CHANGES) subListCall(e, c.n, view) else null
}

/** A change of a view kept in a variable would change the copy only. */
private fun NativeBackend.refuseKeptView(view: NameE, change: String) {
    lookup(view.n)?.viewOf?.let { fail("'$change' of '$it' kept in a variable is not supported; change the collection itself") }
}

/**
 * `view[i] = v`, `view[i] += v` or `view += v`: the call that changes the collection itself. The other views, and a view
 * kept in a variable, are refused as for a call. Null when [s] does not change a view.
 */
internal fun NativeBackend.viewAssign(s: AssignS): CallE? = viewChange(s, s.target, if (s.target is IndexE) "set" else s.op, s.line) { part ->
    AssignS(viewTarget(s.target, part), s.op, s.value, line = s.line)
}

/** The same for `view[i]++` and the other forms of [PostIncE]. */
internal fun NativeBackend.viewInc(e: PostIncE): CallE? = viewChange(e, e.target, "set", e.line) { part ->
    ExprS(PostIncE(viewTarget(e.target, part), e.op, line = e.line), line = e.line)
}

private fun viewTarget(target: E, part: E): E = if (target is IndexE) IndexE(part, target.idx, line = target.line) else part

private fun NativeBackend.viewChange(key: Any, target: E, change: String, line: Int, on: (E) -> S): CallE? {
    val view = if (target is IndexE) target.recv else target
    if (view is NameE) refuseKeptView(view, change)
    if (view is MemberE && target === view && change != "=") viewName(view)?.let { fail("'$change' of '$it' is not supported; use remove or removeAll") }
    return if (view is CallE && viewName(view) != null) changePart(key, view, change, line, on) else null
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

private fun NativeBackend.subListCall(e: CallE, n: String, view: CallE): CallE? =
    if (viewName(view) == null) null else changePart(e, view, n, e.line) { part ->
        ExprS(CallE(MemberE(part, n, false, line = e.line), e.typeArgs, e.args, e.lambda, line = e.line), line = e.line)
    }

/** [change] made on the part of a list that [view] (`subList`) copies, which is then put back; `asReversed` is refused. */
private fun NativeBackend.changePart(key: Any, view: CallE, change: String, line: Int, on: (E) -> S): CallE? {
    val c = view.callee as MemberE
    if (c.n == "asReversed") fail("'$change' of 'asReversed' is not supported; change the list itself")
    if (view.args.size != 2 || "kxChangePart" !in extFuns) return null
    // Kept between generation passes: lambda classes are found by the identity of their blocks.
    return compilationContext.subListCalls.getOrPut(key) {
        val part = "\$part${scopeN++}"
        CallE(MemberE(c.recv, "kxChangePart", false, line = line), emptyList(), view.args + LambdaE(Block(listOf(on(NameE(part, line = line))), listOf(part), listOf(null)), line = line), null, line = line)
    }
}
