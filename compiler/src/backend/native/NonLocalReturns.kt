package zkotlin

/** The exception of a non-local return (Prelude's `KX_NON_LOCAL`). */
internal const val NON_LOCAL = "KxNonLocal"

/** A `return` out of a lambda compiled to a class was found: the pass is redone with its call rewritten ([nonLocalCall]). */
internal class NonLocalReturn : Exception("non-local return")

/** The returns in [b], the body of a lambda with [level] - 1 lambdas around it, that leave the outermost one. */
private fun leaving(b: Block, level: Int = 1): List<RetS> {
    val out = ArrayList<RetS>()
    lateinit var walk: Subst
    walk = Subst(emptyMap(), rw = { x -> when (x) {
        is LambdaE -> { out.addAll(leaving(x.body, level + 1)); x }
        is CallE -> x.lambda?.let { l -> walk.e(x.callee); x.args.forEach { walk.e(it) }; out.addAll(leaving(l, level + 1)); x }
        else -> null
    } }, srw = { x -> if (x is RetS && x.depth >= level) out.add(x); null })
    walk.block(b)
    return out
}

/** [b] with [ret] applied to its [leaving] returns. Parts without one stay the same objects: some nodes are found by identity. */
private fun replaceLeaving(b: Block, level: Int, ret: (RetS) -> S): Block {
    fun has(s: S) = leaving(Block(listOf(s)), level).isNotEmpty()
    lateinit var sub: Subst
    sub = Subst(emptyMap(), rw = { x -> when {
        !has(ExprS(x)) -> x
        x is LambdaE -> LambdaE(replaceLeaving(x.body, level + 1, ret), line = x.line)
        x is CallE && x.lambda != null ->
            CallE(sub.e(x.callee), x.typeArgs, x.args.map { sub.e(it) }, replaceLeaving(x.lambda, level + 1, ret), line = x.line).also { it.infix = x.infix }
        else -> null
    } }, srw = { x -> if (!has(x)) x else if (x is RetS && x.depth >= level) ret(x) else null })
    return if (leaving(b, level).isEmpty()) b else sub.block(b)
}

/** The lambda literals passed to [e]. */
private fun lambdasOf(e: CallE): List<Block> =
    e.args.mapNotNull { a -> ((if (a is NamedE) a.e else a) as? LambdaE)?.body } + listOfNotNull(e.lambda)

/** The body of a lambda about to be compiled to a class: a `return` leaving it needs its call rewritten first. */
internal fun NativeBackend.requireLocalReturns(b: Block) {
    val rs = leaving(b)
    if (rs.isEmpty()) return
    if (!compilationContext.forceNonLocal) throw NeedNonLocal()
    for (r in rs) {
        val key = r.id to r.depth
        // Found by an earlier pass, but no call was rewritten for it.
        if (!compilationContext.nonLocalReturns.add(key) && "\$nonlocal${r.id}" !in missing) { line = r.line; fail("this non-local return is not supported") }
        missing.getOrPut("\$nonlocal${r.id}") { NonLocalReturn() }
    }
    throw NonLocalReturn()
}

/**
 * A call `f(args) { ... return x ... }` whose lambda is a class, for `return` in a lambda of an inline function:
 *
 *     val jump = KxNonLocal(null); val value = ArrayList<R>()
 *     try { f(args) { ... value.add(x); throw jump ... } }
 *     catch (e: KxNonLocal) { if (e !== jump) throw e; return value[0] }
 *
 * `finally` blocks on the way run as usual. Null when [e] is not such a call.
 */
internal fun NativeBackend.nonLocalCall(e: CallE): E? {
    if (compilationContext.nonLocalReturns.isEmpty()) return null
    val lams = lambdasOf(e)
    val first = lams.firstOrNull { b -> leaving(b).any { (it.id to it.depth) in compilationContext.nonLocalReturns } } ?: return null
    return compilationContext.nonLocalCalls.getOrPut(first to retTy) {
        val n = ++compilationContext.nextReturn
        val jump = "\$jump$n"; val value = "\$jval$n"; val exc = "\$jexc$n"
        val l = e.line
        fun <T : E> T.l(): T = also { it.line = l }
        fun name(s: String) = NameE(s).l()
        fun rethrow(s: String, at: Int) = ExprS(CallE(NameE("\$throw", line = at), emptyList(), listOf(NameE(s, line = at)), null, line = at), line = at)
        var depth = 0
        val unit = retTy == Ty.Unit
        fun jumpOut(r: RetS): S {
            depth = r.depth - 1
            val set = r.e?.let { x -> if (unit) x else CallE(MemberE(NameE(value, line = r.line), "add", false, line = r.line), emptyList(), listOf(x), null, line = r.line) }
            return ExprS(WhenE(null, listOf(WhenBranch(null, Block(listOfNotNull(set?.let { ExprS(it, line = r.line) }, rethrow(jump, r.line))))), line = r.line), line = r.line)
        }
        fun lam(b: Block) = replaceLeaving(b, 1, ::jumpOut)
        val call = CallE(e.callee, e.typeArgs, e.args.map { a -> when {
            a is LambdaE -> LambdaE(lam(a.body), line = a.line)
            a is NamedE && a.e is LambdaE -> NamedE(a.name, LambdaE(lam(a.e.body), line = a.line), line = a.line)
            else -> a
        } }, e.lambda?.let { lam(it) }, line = l).also { it.infix = e.infix }
        // A return nested deeper leaves the lambda around this call as well, if that one was expanded in place.
        val ret = RetS(if (unit) null else IndexE(name(value), IntL(0, false).l()).l(), line = l).also { it.depth = depth }
        val other = IfE(BinE(BinOp.NOT_IDENT, name(exc), name(jump)).l(), Block(listOf(rethrow(exc, l))), null).l()
        val body = ArrayList<S>()
        body.add(VarS(jump, false, null, CallE(name(NON_LOCAL), emptyList(), listOf(NullL().l()), null).l(), line = l))
        if (!unit) body.add(VarS(value, false, null, CallE(name("ArrayList"), listOf(returnRef()), emptyList(), null).l(), line = l))
        body.add(ExprS(TryE(Block(listOf(ExprS(call, line = l))), listOf(Catch(exc, TypeRef(NON_LOCAL, emptyList(), false), Block(listOf(ExprS(other, line = l), ret)))), null).l(), line = l))
        WhenE(null, listOf(WhenBranch(null, Block(body)))).l()
    }
}

/** The current function's return type; `Int?` keeps its nullability ([NativeBackend.tyRef] drops it). */
private fun NativeBackend.returnRef(): TypeRef = retTy.let { t -> if (t is Ty.NBox) tyRef(t.inner).let { TypeRef(it.name, it.args, true) } else tyRef(t) }
