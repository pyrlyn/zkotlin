package zkotlin

/**
 * `return@label` out of the lambda [label] names. Lambdas of `forEach`, `map` and the like are expanded in place, so
 * there is no function to return from: at the end of the lambda these returns are rewritten into plain control flow.
 *  - `if (c) return@f a; rest` becomes `if (c) a else { rest }`, likewise for `when` and `x ?: return@f a`;
 *  - returns without a value anywhere else (in a loop, in a nested lambda) jump out of a loop that runs once.
 */
internal class LabeledReturns(val label: String?) {
    var used = false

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
        returns(ss).firstOrNull { it.e != null }?.let { throw CompileError("line ${it.line}: 'return@$label' with a value is not supported here") }
        val end = "\$ret${++compilationContext.nextReturn}"
        val body = Subst(emptyMap(), srw = { x -> if (mine(x)) JumpS(true, line = x.line).also { it.label = end } else null }).block(Block(ss))
        return listOf(WhileS(BoolL(false), body, isDo = true, line = ss[0].line).also { it.label = end })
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
