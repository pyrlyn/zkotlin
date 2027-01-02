// Kotlin evaluates the receiver of a call, then the arguments in the order they are written, then the defaults of the
// parameters that got none. The backend places named arguments in parameter order, so a call with named arguments and
// side effects first stores its receiver and arguments in temporaries.
package zkotlin

/** Calls that only collect their arguments into a new array: the arguments are stored, the call stays in place. */
private val ARRAY_OF = setOf("arrayOf", "emptyArray", "intArrayOf", "longArrayOf", "shortArrayOf", "byteArrayOf", "charArrayOf", "booleanArrayOf",
    "doubleArrayOf", "floatArrayOf", "uintArrayOf", "ulongArrayOf", "ushortArrayOf", "ubyteArrayOf")

private fun arrayOfCall(x: E): CallE? = (x as? CallE)?.takeIf { it.callee is NameE && it.callee.n in ARRAY_OF && it.lambda == null && it.args.none { a -> a is NamedE } }

private fun isSpreadArg(x: E) = x is UnE && x.op == UnOp.SPREAD

/** Arguments kept in place: literals and lambdas. */
private fun constArg(a: E): Boolean = a is LambdaE || a is IntL || a is BoolL || a is CharL || a is DblL || a is NullL || (a is StrL && a.isConstant)

/** Can evaluating [x] have a side effect? */
private fun effectful(x: E): Boolean = when {
    isSpreadArg(x) -> effectful((x as UnE).e)
    else -> arrayOfCall(x)?.args?.any(::effectful) ?: (!constArg(x) && x !is NameE)
}

/** The arguments [args] of a call, reading the temporaries that [pre] declares (in the order of evaluation). */
internal class OrderedArgs(val pre: List<S>, val args: List<E>)

/** [a] in source order; null: the order of evaluation makes no difference. */
internal fun sourceOrder(a: List<E>, line: Int): OrderedArgs? {
    if (a.none { it is NamedE }) return null
    val inner = a.map { if (it is NamedE) it.e else it }
    if (inner.none(::effectful)) return null
    val pre = ArrayList<S>()
    /** [later]: an argument after [v] has a side effect, which may change a variable. */
    fun place(v: E, later: Boolean): E {
        if (constArg(v)) return v
        arrayOfCall(v)?.let { c ->
            return CallE(c.callee, c.typeArgs, c.args.mapIndexed { i, x -> place(x, later || c.args.drop(i + 1).any(::effectful)) }, null, line = c.line)
        }
        // A spread copies the elements where it is written.
        if (isSpreadArg(v)) {
            val xs = (v as UnE).e
            if (arrayOfCall(xs) != null || (xs is NameE && !later)) return UnE(UnOp.SPREAD, place(xs, later), line = v.line)
            return UnE(UnOp.SPREAD, argTemp(CallE(MemberE(xs, "toList", false, line = line), emptyList(), emptyList(), null, line = line), pre, line), line = v.line)
        }
        // A name only needs a temporary when a later argument may change it; keeping it keeps smart casts.
        return if (v is NameE && !later) v else argTemp(v, pre, line)
    }
    val args = a.mapIndexed { i, x ->
        val v = place(inner[i], inner.drop(i + 1).any(::effectful))
        if (x is NamedE) NamedE(x.name, v, line = x.line) else v
    }
    return OrderedArgs(pre, args)
}

private fun argTemp(v: E, pre: MutableList<S>, line: Int): E {
    val tmp = "\$a${argTmp++}"
    pre.add(VarS(tmp, false, null, v, line = line))
    return NameE(tmp, line = line)
}

/**
 * The call `callee<typeArgs>(a) lam`. With named arguments and side effects it becomes
 * `when { else -> { val $a0 = x; val $a1 = y; f(b = $a0, a = $a1) } }`, and for a safe call
 * `recv?.let { $a0 -> val $a1 = x; ...; $a0.f(...) }`, so nothing is evaluated for a null receiver.
 * [vars]: the names that the source declares with `var`, which an argument may assign.
 */
internal fun callInSourceOrder(callee: E, typeArgs: List<TypeRef>, a: List<E>, lam: Block?, line: Int, vars: Set<String>): E {
    val o = sourceOrder(a, line) ?: return CallE(callee, typeArgs, a, lam)
    val pre = ArrayList<S>()
    fun whole(f: E) = Block(pre + o.pre + ExprS(CallE(f, typeArgs, o.args, lam, line = line), line = line))
    if (callee is MemberE && callee.safe) {
        val r = "\$a${argTmp++}"
        val b = whole(MemberE(NameE(r, line = line), callee.n, false, line = callee.line))
        return CallE(MemberE(callee.recv, "let", true, line = line), emptyList(), emptyList(), Block(b.stmts, listOf(r), listOf(null)), line = line)
    }
    // The receiver or the called value comes first. A name may stand for a function, class or package, which is not a value
    // to store, but the name of a `var` does not.
    fun first(x: E): E = if (constArg(x) || (x is NameE && x.n !in vars)) x else argTemp(x, pre, line)
    val f = if (callee is MemberE) MemberE(first(callee.recv), callee.n, false, line = callee.line) else first(callee)
    return WhenE(null, listOf(WhenBranch(null, whole(f))), line = line)
}
