package zkotlin

/** Is [t] the library's `Sequence<T>` or a class that implements it? */
internal fun NativeBackend.isSequence(t: Ty?): Boolean = implements(t, "Sequence")

/** Does the program's type [t] implement `Iterable<T>`? */
internal fun NativeBackend.isIterable(t: Ty?): Boolean = implements(t, "Iterable")

/** `T` of the library's `Iterable<T>`, or null for another type. */
internal fun NativeBackend.iterableElem(t: Ty): Ty? =
    instOrigin[(t as? Ty.Iface)?.name]?.takeIf { it.first == "Iterable" }?.second?.singleOrNull()?.let { resolveGlobal(it) }

/** The element type of the library's collection [t] that is not a list (a set, a range), or null for another type. */
internal fun NativeBackend.copiedElem(t: Ty): Ty? {
    if (!copiesToList(t)) return null
    val list = probe { method(Val("undef", t), "toList", CallE(NameE("toList", line = line), emptyList(), emptyList(), null, line = line)).t }
    return (list as? Ty.ListTy)?.elem
}

/** The library's collection [v] as the `Iterable` [t]: an object over the list, or over a copy of another collection. */
internal fun NativeBackend.toIterable(v: Val, t: Ty): Val? {
    val el = iterableElem(t) ?: return null
    if (v.t !is Ty.ListTy && !copiesToList(v.t)) return null
    return withTemps(listOf(v)) { (x) ->
        val list = if (v.t is Ty.ListTy) x else CallE(MemberE(x, "toList", false, line = line), emptyList(), emptyList(), null, line = line)
        coerce(genNamedCall("KxListIterable", CallE(NameE("KxListIterable", line = line), listOf(tyRef(el)), listOf(list), null, line = line)), t)
    }
}

private fun NativeBackend.implements(t: Ty?, iface: String): Boolean {
    if ("KxFunSeq" !in compilationContext.libClasses) return false
    fun seq(n: String) = instOrigin[n]?.first == iface
    return when (t) {
        is Ty.Iface -> seq(t.name) || ifaceDecls[t.name]?.supers?.any(::seq) == true
        is Ty.Cls -> classes[t.name]?.let { c -> (listOf(c.name) + c.ancestors).any { a -> classes[a]?.supers?.any(::seq) == true } } == true
        else -> false
    }
}

/**
 * The functions of sequences whose overload depends on the arguments, and `asSequence()` of collections that are not
 * lists. Null if the call [e] of [n] on [r] needs nothing special.
 */
internal fun NativeBackend.sequenceMethod(r: Val, n: String, e: CallE): Val? {
    val t = r.t
    fun call(recv: Val, name: String, c: CallE = e) = method(recv, name, c)
    fun plain(name: String) = CallE(MemberE((e.callee as? MemberE)?.recv ?: e.callee, name, false, line = line), emptyList(), emptyList(), null, line = line)
    if (n == "asSequence" && allArgs(e).isEmpty() && "KxFunSeq" in compilationContext.libClasses && t !is Ty.ListTy && !hasMember(t, n)) {
        val copy = when {
            mapArgs(t) != null -> "kxEntries"
            t is Ty.Arr || t == Ty.Str || copiesToList(t) && progKind(t) == null -> "toList"
            else -> return null
        }
        return call(call(r, copy, plain(copy)), n)
    }
    if (n == "yieldAll" && e.args.size == 1 && t is Ty.Cls && instOrigin[t.name]?.first == "SequenceScope") {
        val a = probeType(e.args[0])
        return when {
            isSequence(a) -> null
            a is Ty.ListTy -> call(r, "kxYieldAllList")
            a is Ty.Arr || copiesToList(a) -> call(r, "kxYieldAllList", CallE(e.callee, emptyList(), listOf(CallE(MemberE(e.args[0], "toList", false, line = line), emptyList(), emptyList(), null, line = line)), null, line = line))
            isIterable(a) -> call(r, "kxYieldAllIter", CallE(e.callee, emptyList(), listOf(CallE(MemberE(e.args[0], "iterator", false, line = line), emptyList(), emptyList(), null, line = line)), null, line = line))
            a is Ty.Iface || a is Ty.Cls -> call(r, "kxYieldAllIter")
            else -> null
        }
    }
    if (jsonElements(t) != null && !hasMember(t, n) && extFuns[n].orEmpty().none { extMatches(t, it.params[0].type, it.typeParams) }) return call(jsonCollection(r)!!, n)
    // An `Iterable` of the program: what may stop early asks for the elements one by one, the rest works on a list of them.
    if (isIterable(t) && !hasMember(t, n) && n != "asSequence" && extFuns[n].orEmpty().none { it.name !in compilationContext.libFuns && extMatches(t, it.params[0].type, it.typeParams) }) return when {
        n in ITERABLE_EARLY -> call(call(r, "asSequence", plain("asSequence")), n)
        n == "take" || n == "takeWhile" -> call(call(call(r, "asSequence", plain("asSequence")), n), "toList", plain("toList"))
        n in ITERABLE_COPIES -> call(call(r, "asSequence", plain("asSequence")), n)
        n in COLLECTION_FUN_NAMES || n == "plus" || n == "minus" || extFuns[n].orEmpty().any { it.name in compilationContext.libFuns && it.params[0].type.name == "ArrayList" } -> call(call(call(r, "asSequence", plain("asSequence")), "toList", plain("toList")), n)
        else -> null
    }
    if (!isSequence(t) || hasMember(t, n)) return null
    val last = e.lambda ?: e.args.lastOrNull()?.let { if (it is NamedE) it.e else it }
    val fnLast = last != null && (e.lambda != null || last is LambdaE || last is UnE && last.op == UnOp.REF || probeType(last as E)?.let { fnSig(it) } != null)
    return when {
        n in SEQUENCE_AS_LIST || n in SEQUENCE_ENDS || (n == "single" || n == "singleOrNull") && last != null -> call(call(r, "toList", plain("toList")), n)
        "kxp_$n" in SEQUENCE_PREDICATES && fnLast -> call(r, "kxp_$n")
        n in SEQUENCE_OF_MAPPED -> SEQUENCE_OF_MAPPED.getValue(n).let { all -> call(call(call(r, "map"), "toList", plain("toList")), all, plain(all)) }
        // The function returns a sequence or a list: the first overload that compiles.
        n == "flatMap" -> withTemps(listOf(r)) { (x) -> method(genExpr(x), if (probeType(CallE(MemberE(x, "kxFlatMapSeq", false, line = line), e.typeArgs, e.args, e.lambda, line = line)) != null) "kxFlatMapSeq" else "kxFlatMapList", e) }
        n == "flatten" -> if (instOrigin[(t as? Ty.Iface)?.name]?.second?.singleOrNull()?.let { resolve(it) } is Ty.ListTy) call(r, "kxFlattenLists") else null
        (n == "plus" || n == "minus") && e.args.size == 1 -> probeType(e.args[0]).let { a ->
            val all = if (n == "plus") "kxPlus" else "kxMinus"
            when {
                isSequence(a) -> call(r, all + "Seq")
                a is Ty.ListTy -> call(r, all + "List")
                a is Ty.Arr || copiesToList(a) -> call(r, all + "List", CallE(e.callee, emptyList(), listOf(CallE(MemberE(e.args[0], "toList", false, line = line), emptyList(), emptyList(), null, line = line)), null, line = line))
                else -> null
            }
        }
        else -> null
    }
}

/** Functions of sequences with an overload that takes a predicate or a transform. */
private val SEQUENCE_PREDICATES = Regex("""Sequence<T>\.(kxp_\w+)""").findAll(SEQUENCES).map { it.groupValues[1] }.toSet()

private val ITERABLE_COPIES = setOf("toList", "toMutableList", "toSet", "toMutableSet", "toHashSet")
private val ITERABLE_EARLY = setOf("first", "firstOrNull", "find", "any", "none", "all", "contains", "indexOf", "indexOfFirst", "elementAt", "elementAtOrNull", "single", "singleOrNull")
