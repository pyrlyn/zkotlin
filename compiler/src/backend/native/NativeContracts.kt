package zkotlin

/** The function of the program that [call] calls, if it has a contract. Extensions of a class of the program are among its methods. */
private fun NativeBackend.contractOf(call: CallE): FunD? {
    val callee = call.callee
    val n = (callee as? NameE)?.n ?: (callee as? MemberE)?.takeIf { !it.safe }?.n ?: return null
    if (Contracts.byLine.values.none { it?.name == n }) return null
    val f = if (callee is MemberE) {
        val t = probeType(callee.recv) ?: return null
        if (hasMethod(t, n)) methodOverloads(t, n).let { ms -> ms.singleOrNull() ?: chooseOverload(ms, call) }
        else extFuns[n]?.filter { extMatches(t, it.params[0].type, it.typeParams) }?.takeIf { it.isNotEmpty() }?.let { chooseExtension(it, call) }
    } else if (lookup(n) != null) null else Overloads.map[n]?.let { probe { chooseOverload(it, call) } } ?: funDecls[n]
    return f?.takeIf { Contracts.of(it) != null }
}

/** Smart casts that hold after [call] when it [returned] so: its contract with the arguments in place of the parameters. */
internal fun NativeBackend.contractCasts(call: E, returned: Returned): List<Pair<String, TypeRef>> {
    if (call !is CallE || Contracts.byLine.isEmpty()) return emptyList()
    val f = contractOf(call) ?: return emptyList()
    val contract = Contracts.of(f)!!
    val implied = contract.implications.filter { it.returned == returned || it.returned == Returned.ANY }
    if (implied.isEmpty()) return emptyList()
    val args = HashMap<String, E>()
    val receiver = (call.callee as? MemberE)?.recv
    if (receiver != null) args["this"] = receiver
    // An extension is a function whose first parameter is `this`.
    val ps = f.params.filter { !it.ctx && it.name != "this" }
    var next = 0
    for (a in call.args) if (a is NamedE) args[a.name] = a.e else ps.getOrNull(next)?.let { p -> if (!p.vararg) { args[p.name] = a; next++ } }
    val types = if (call.typeArgs.size == contract.typeParams.size) contract.typeParams.zip(call.typeArgs).toMap() else emptyMap()
    fun open(t: TypeRef): Boolean = t.name in contract.typeParams && t.name !in types || t.args.any { open(it) }
    // What is not an argument (an omitted one, a global) gives no cast: a local of the caller may have its name.
    val sub = object : Subst(types, rw = { x ->
        when {
            x is NameE -> args[x.n.substringBefore('@')] ?: NullL()
            x is IsE && x.type.name in contract.typeParams && x.type.name !in types -> NullL()
            else -> null
        }
    }) {
        // `Outer.Nested` is the top-level `Nested`. The arguments in `this is Done<T>` come from the type of the receiver.
        override fun ty(t: TypeRef): TypeRef = super.ty(TypeRef(t.name.substringAfterLast('.'), if (t.args.any { open(it) }) emptyList() else t.args, t.nullable))
    }
    return implied.flatMap { smartCasts(sub.e(it.condition), true) }
}
