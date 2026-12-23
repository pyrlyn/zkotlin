package zkotlin

private val RESULT_RECOVERY = setOf("getOrElse", "getOrDefault", "recover", "recoverCatching")

/**
 * `r.getOrElse { }`, `getOrDefault(x)`, `recover { }` and `recoverCatching { }`, whose type is a common supertype of the
 * result's and the lambda's (`getOrElse { null }` of a `Result<Int>` is an `Int?`): lowered to an `if` expression, which
 * finds that type. The methods of the library class `Result`, limited to the result's own type, remain for lambdas that
 * are not literals. The block is kept between generation passes, since lambda classes are found by the identity of
 * their blocks.
 */
internal fun NativeBackend.resultCall(e: CallE): Block? {
    val c = e.callee as? MemberE ?: return null
    if (c.safe || c.n !in RESULT_RECOVERY || e.typeArgs.isNotEmpty()) return null
    val arg = if (c.n == "getOrDefault") e.args.singleOrNull()?.takeIf { it !is NamedE && e.lambda == null } ?: return null else null
    val body = if (arg == null) e.lambda?.takeIf { e.args.isEmpty() && it.params.size <= 1 } ?: return null else null
    val t = probeType(c.recv) as? Ty.Cls ?: return null
    if (instOrigin[t.name]?.first != "Result" || "Result" !in compilationContext.libClasses || c.n !in classes.getValue(t.name).methods) return null
    return compilationContext.resultCalls.getOrPut(e) { lowerResultCall(c, arg, body, e.line) }
}

private fun NativeBackend.lowerResultCall(c: MemberE, arg: E?, body: Block?, line: Int): Block {
    fun name(n: String) = NameE(n, line = line)
    fun call(recv: E, n: String, vararg args: E) = CallE(MemberE(recv, n, false, line = line), emptyList(), args.toList(), null, line = line)
    fun local(n: String, type: TypeRef?, init: E): S = VarS(n, false, type, init, line = line)
    fun value(e: E): S = ExprS(e, line = line)
    val r = "\$res${scopeN++}"
    val stmts = arrayListOf(local(r, null, c.recv))
    // `null` and `emptyList()` take the type of the other branch; they have no effects to keep in order.
    val typeless = arg is NullL || arg is CallE && arg.callee is NameE && arg.callee.n in genericFuns && arg.args.isEmpty() && arg.lambda == null
    val failed = if (arg != null && typeless) listOf(value(arg)) else if (arg != null) {
        val d = "\$def${scopeN++}"
        stmts.add(local(d, null, arg))
        listOf(value(name(d)))
    } else listOf(local(body!!.params.firstOrNull() ?: "it", body.paramTypes.firstOrNull(), call(name(r), "failure__"))) + body.stmts
    // A block that always throws has no value: the result is the lambda's.
    val either = if (neverSucceeds(c.recv)) CallE(name("run"), emptyList(), emptyList(), Block(failed), line = line) else IfE(MemberE(name(r), "isSuccess", false, line = line), Block(listOf(value(call(name(r), "getOrThrow")))), Block(failed), line = line)
    stmts.add(value(when (c.n) {
        "recover" -> CallE(name("success__"), emptyList(), listOf(either), null, line = line)
        "recoverCatching" -> CallE(name("runCatching"), emptyList(), emptyList(), Block(listOf(value(either))), line = line)
        else -> either
    }))
    return Block(stmts)
}

/** `runCatching { ...; error("m") }` or `runCatching { ...; throw e }`: a `Result<Nothing>`. */
private fun neverSucceeds(e: E): Boolean {
    if (e !is CallE || (e.callee as? NameE)?.n != "runCatching") return false
    val last = (e.lambda?.stmts?.lastOrNull() as? ExprS)?.e as? CallE
    return (last?.callee as? NameE)?.n in setOf("\$throw", "error", "TODO")
}
