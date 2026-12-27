package zkotlin

internal const val RETURN_LOCAL = "\$retv"

/** The local holding the value of a lambda left by `return@label value`, if [e] is such a lambda's body. */
internal fun returnLocal(e: WhenE): String? =
    (e.branches.singleOrNull()?.takeIf { it.conds == null }?.body?.stmts?.firstOrNull() as? VarS)?.name?.takeIf { it.startsWith(RETURN_LOCAL) }

/**
 * `return@label` out of the lambda [label] names. Lambdas of `forEach`, `map` and the like are expanded in place, so
 * there is no function to return from: at the end of the lambda these returns are rewritten into plain control flow.
 *  - `if (c) return@f a; rest` becomes `if (c) a else { rest }`, likewise for `when` and `x ?: return@f a`;
 *  - returns anywhere else (in a loop, in a nested lambda) jump out of a loop that runs once, a value goes through a local.
 */
internal class LabeledReturns(val label: String?) {
    var used = false
    /** The local that holds the receiver of the lambda for the lambdas inside it, if they use `this@label`. */
    var receiver: String? = null

    private fun mine(s: S) = s is RetS && s.target === this

    private fun returns(ss: List<S>): List<RetS> {
        val out = ArrayList<RetS>()
        Subst(emptyMap(), srw = { x -> if (mine(x)) out.add(x as RetS); null }).block(Block(ss))
        return out
    }
    private fun has(s: S) = returns(listOf(s)).isNotEmpty()
    private fun has(e: E) = has(ExprS(e))

    fun lower(ss: List<S>): List<S> {
        tail(ss)?.let { return it }
        if (returns(ss).any { it.e != null }) return listOf(byLocal(ss))
        val end = "\$ret${++compilationContext.nextReturn}"
        val body = Subst(emptyMap(), srw = { x -> if (mine(x)) JumpS(true, line = x.line).also { it.label = end } else null }).block(Block(ss))
        return listOf(WhileS(BoolL(false), body, isDo = true, line = ss[0].line).also { it.label = end })
    }

    /** `{ var r; do { ...r = value; break... } while (false); r }`: the backend finds the type of `r`, see [returnLocal]. */
    private fun byLocal(ss: List<S>): S {
        val line = ss[0].line; val last = ss.last()
        val bad = returns(ss).firstOrNull { it.e == null || has(it.e) } ?: last.takeIf { it !is ExprS && it !is RetS }
        if (bad != null) throw CompileError("line ${bad.line}: 'return@$label' with a value is not supported here")
        val end = "\$ret${++compilationContext.nextReturn}"
        val name = RETURN_LOCAL + compilationContext.nextReturn
        fun local(l: Int) = NameE(name, line = l)
        val body = Subst(emptyMap(), srw = { x ->
            if (!mine(x)) null else ExprS(WhenE(null, listOf(WhenBranch(null, Block(listOf(
                AssignS(local(x.line), "=", (x as RetS).e!!, line = x.line), JumpS(true, line = x.line).also { it.label = end })))), line = x.line), line = x.line)
        }).block(Block(ss.dropLast(1) + if (last is ExprS && !isThrow(last.e)) AssignS(local(last.line), "=", last.e, line = last.line) else last))
        return ExprS(WhenE(null, listOf(WhenBranch(null, Block(listOf(VarS(name, true, null, NullL().also { it.line = line }, line = line),
            WhileS(BoolL(false), body, isDo = true, line = line).also { it.label = end }, ExprS(local(line), line = line))))), line = line), line = line)
    }

    /** Does every path through [b] end in a return of this lambda or leave it otherwise? */
    private fun leaves(b: Block): Boolean = b.stmts.any { s ->
        s is RetS || s is JumpS || (s is ExprS && (branches(s.e)?.let { bs -> bs.all { it != null && leaves(it) } } ?: isThrow(s.e)))
    }
    private fun isThrow(e: E) = e is CallE && (e.callee as? NameE)?.n == "\$throw"

    /** The branches of an `if` or a `when`; null for a missing `else`. */
    private fun branches(e: E): List<Block?>? = when (e) {
        is IfE -> listOf(e.th, e.el)
        is WhenE -> e.branches.map { it.body } + if (e.branches.any { it.conds == null }) emptyList() else listOf(null)
        else -> null
    }
    private fun withBranches(e: E, bs: List<Block?>): E = when (e) {
        is IfE -> IfE(e.cond, bs[0]!!, bs[1], line = e.line)
        is WhenE -> WhenE(e.subj, e.branches.mapIndexed { i, b -> WhenBranch(b.conds, bs[i]!!) } +
            listOfNotNull(bs.getOrNull(e.branches.size)?.let { WhenBranch(null, it) }), line = e.line)
        else -> e
    }
    private fun conditions(e: E): List<E> = if (e is IfE) listOf(e.cond) else (e as WhenE).let { w -> listOfNotNull(w.subj) + w.branches.flatMap { it.conds.orEmpty() } }

    /** [ss] with its returns moved to the ends of the branches, where their values are the lambda's value; null if they cannot be. */
    private fun tail(ss: List<S>): List<S>? {
        val i = ss.indexOfFirst { has(it) }
        if (i < 0) return ss
        val s = ss[i]; val pre = ss.subList(0, i); val rest = ss.subList(i + 1, ss.size)
        if (s is RetS) {
            if (!mine(s) || s.e?.let { has(it) } == true) return null
            // Without a value: an empty block, so that the statement before it is not the value.
            return pre + ExprS(s.e ?: WhenE(null, listOf(WhenBranch(null, Block(emptyList()))), line = s.line), line = s.line)
        }
        val e = (s as? VarS)?.init ?: (s as? ExprS)?.e ?: return null
        if (e is BinE && e.op == BinOp.ELVIS && !has(e.l)) {
            // `val x = e ?: return@f a; rest` is `val t = e; if (t == null) a else { val x = t; rest }`.
            val ret = (e.r as? WhenE)?.branches?.singleOrNull()?.body?.stmts?.singleOrNull()?.takeIf { mine(it) } ?: return null
            val t = "\$ret${++compilationContext.nextReturn}"
            fun name() = NameE(t, line = s.line)
            val go = (if (s is VarS) listOf(VarS(s.name, s.isVar, s.type, name(), line = s.line)) else emptyList()) + rest
            return pre + VarS(t, false, null, e.l, line = s.line) +
                ExprS(IfE(BinE(BinOp.EQ, name(), NullL().also { it.line = s.line }, line = s.line), Block(tail(listOf(ret)) ?: return null), Block(tail(go) ?: return null), line = s.line), line = s.line)
        }
        val bs = branches(e) ?: return null
        if (conditions(e).any { has(it) }) return null
        if (s is ExprS && rest.isEmpty()) return pre + ExprS(withBranches(e, bs.map { b -> b?.let { Block(tail(it.stmts) ?: return null) } }), line = s.line)
        // One branch goes on with the rest, the others leave.
        val on = bs.indices.filter { bs[it].let { b -> b == null || !leaves(b) } }
        if (on.size > 1) return null
        val out = bs.mapIndexed { k, b ->
            if (k !in on) return@mapIndexed Block(tail(b!!.stmts) ?: return null)
            var own = b?.stmts.orEmpty()
            // The branch's own locals must not be seen by the rest.
            if (own.any { it is VarS }) return null
            if (s is VarS) own = own.dropLast(1) + VarS(s.name, s.isVar, s.type, (own.lastOrNull() as? ExprS)?.e ?: return null, line = s.line)
            Block(tail(own + rest) ?: return null)
        }
        return pre + ExprS(withBranches(e, out), line = s.line)
    }
}
