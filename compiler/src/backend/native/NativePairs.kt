package zkotlin

/** Classes that only give their values out (`Pair<out A, out B>`): a `Pair<Int, Nothing?>` is also a `Pair<Int, String?>`. */
private val PAIR_CLASSES = setOf("Pair", "Triple")

/** `Pair(a, b)`, `Triple(a, b, c)` or `a to b`: a new value, which can still be made with wider type arguments. */
internal fun isPairCall(x: E): Boolean {
    if (x !is CallE || x.lambda != null || x.args.any { it is NamedE }) return false
    val c = x.callee
    return if (c is NameE) c.n in PAIR_CLASSES else c is MemberE && c.n == "to" && !c.safe && x.args.size == 1
}

/** The type of which new pairs of the types [ts] all can be (`1 to null` and `2 to "b"`: `Pair<Int, String?>`), or null. */
internal fun NativeBackend.joinPairs(ts: List<Ty>): Ty? {
    val origins = ts.map { t -> (if (t is Ty.Cls) instOrigin[t.name] else null) ?: return null }
    val name = origins.map { it.first }.distinct().singleOrNull()?.takeIf { it in PAIR_CLASSES } ?: return null
    if (ts.distinct().size == 1) return null
    val saved = tenv; tenv = emptyMap()
    val rows = try { origins.map { o -> o.second.map { resolve(it) } } } finally { tenv = saved }
    return instanceTy(name, rows[0].indices.map { i ->
        val column = rows.map { it[i] }
        tyRef(joinPairs(column) ?: joinTypes(column.map { if (it == Ty.RawPtr) NullL() else NameE("") }, column))
    })
}

/** `a to b` where a certain pair type is expected: `Pair(a, b)`, which takes its type arguments from there. */
internal fun NativeBackend.expectedPair(e: CallE): Val? {
    val c = e.callee
    if (c !is MemberE || !isPairCall(e) || extFuns["to"]?.size != 1) return null
    val ex = expected.lastOrNull { it.first === e }?.second
    if (ex !is Ty.Cls || instOrigin[ex.name]?.first != "Pair" || probeType(c.recv)?.let { hasMemberNamed(it, "to") } == true) return null
    val pair = CallE(NameE("Pair", line = e.line), emptyList(), listOf(c.recv, e.args[0]), null, line = e.line)
    return withExpected(pair, ex) { genCall(pair) }
}
