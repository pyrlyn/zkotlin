package zkotlin

/**
 * Overload resolution for top-level functions ([Overloads]) and methods (renameMethodOverloads). Candidates are filtered
 * by the shape of the call, scored by the types of its arguments, and ties go to the more specific declaration.
 */

/** The parameter each argument of [e] is passed to, or null when [f] cannot take these arguments. */
private fun NativeBackend.bindArgs(f: FunD, e: CallE): List<Pair<Param, E>>? {
    val ps = f.params
    val out = ArrayList<Pair<Param, E>>()
    val pos = ps.filter { !it.ctx }
    var i = 0
    for ((k, a) in e.args.withIndex()) {
        if (a is NamedE) { out.add((ps.firstOrNull { it.name == a.name } ?: return null) to a.e); continue }
        val p = pos.getOrNull(i) ?: return null
        // `a[i, j] = v` with `operator fun set(vararg i: Int, v: V)`: the value is the last argument.
        val value = p.vararg && f.sourceName == "set" && i == pos.size - 2 && k == e.args.size - 1 && e.lambda == null
        if (value) i++
        out.add(pos[i] to a)
        if (!pos[i].vararg) i++
    }
    e.lambda?.let { out.add((pos.lastOrNull()?.takeIf { !it.vararg } ?: return null) to LambdaE(it, line = e.line)) }
    val given = out.map { it.first }
    if (given.any { p -> !p.vararg && given.count { it === p } > 1 }) return null
    return out.takeIf { ps.all { p -> p in given || p.vararg || p.ctx || p.default != null } }
}

/** How well argument [a] fits parameter [p] of [f]: 4 is the exact type, null does not fit. An unknown type fits anything. */
private fun NativeBackend.fitScore(f: FunD, p: Param, a: E): Int? {
    val pr = if (p.vararg && !(a is UnE && a.op == UnOp.SPREAD)) p.type.args.firstOrNull() ?: p.type else p.type
    val generic = pr.name in f.typeParams
    fun mentions(r: TypeRef): Boolean = r.name in f.typeParams || r.args.any { mentions(it) }
    if (a is NullL) return if (pr.nullable || generic) 1 else null
    if (a is LambdaE) return lambdaScore(pr, a, generic, mentions(pr))
    val at = probeType(if (a is UnE && a.op == UnOp.SPREAD) a.e else a) ?: return 0
    if (at == Ty.Nothing) return 0
    if (generic) return 1
    if (mentions(pr)) return if (extMatches(at, pr, f.typeParams)) 2 else null
    val pt = try { resolve(pr) } catch (x: CompileError) { return null }
    return when {
        at == pt -> 4
        isFnTwin(at, pt) -> 3
        isSuspendConversion(at, pt) || isAny(pt) -> 1
        at is Ty.Cls && (pt is Ty.Cls || pt is Ty.Iface) && classes[at.name]?.let { ci -> pt.toString() in ci.ancestors || pt.toString() in ci.supers } == true -> 2
        at is Ty.Iface && pt is Ty.Iface && fits(at, pt) -> 2
        pt is Ty.NBox && pt.inner == at -> 2
        // Collection<String> fits Collection<Any?> or Iterable<Any?> more
        // specifically than Any, but an exact element match still wins.
        at is Ty.ListTy && pr.name in setOf("Collection", "Iterable", "List") &&
            ((pt as? Ty.ListTy)?.elem ?: iterableElem(pt))?.let { isAny(it) || elemUpcast(at.elem, it) } == true -> 2
        at.isNum && pt.isNum -> 0
        // The element type of a list expression may still depend on the parameter it is passed to.
        at is Ty.ListTy && pt is Ty.ListTy || at is Ty.MapTy && pt is Ty.MapTy || p.vararg && a is UnE && at is Ty.Arr -> 0
        else -> null
    }
}

/** A lambda literal fits a function type or a fun interface with its number of parameters; its result type decides between
 *  several (`{ "" }` prefers `() -> String`, `{ Unit }` prefers `() -> Unit`). */
private fun NativeBackend.lambdaScore(pr: TypeRef, a: LambdaE, generic: Boolean, open: Boolean): Int? {
    fun takes(n: Int) = if (a.body.params.isEmpty()) n <= 1 else a.body.params.size == n
    if (generic || pr.name == "Any") return 0
    if (pr.name.startsWith("\$Fn")) {
        val n = pr.args.size - 1
        // The context parameters of `context(C) (A) -> R` are part of the type but not of the lambda.
        if (!takes(if (pr.name.startsWith("\$FnR")) n - 1 else n) && !takes(n) && CtxRecvFnTypes.all.none { it.first.size == pr.args.size }) return null
        if (open) return 1
    }
    val pt = try { resolve(pr) } catch (x: CompileError) { return if (open) 0 else null }
    val sig = fnSig(pt) ?: (pt as? Ty.Iface)?.let { ifaces[it.name]?.methods?.values?.singleOrNull() } ?: return null
    if (fnSig(pt) == null && !takes(sig.params.size)) return null
    if (a.body.params.isNotEmpty()) return 1
    val last = (a.body.stmts.lastOrNull() as? ExprS)?.e
    val ret = if (last == null) Ty.Unit else probeType(last)
    return if (ret != null && ret == sig.ret) 3 else if (sig.ret == Ty.Unit || ret == null) 1 else 0
}

/** The overload in [cands] that Kotlin calls for [e], or null when none takes its arguments. */
internal fun NativeBackend.chooseOverload(cands: List<FunD>, e: CallE): FunD? {
    val fitting = cands.mapNotNull { f -> bindArgs(f, e)?.let { f to it } }
    if (fitting.size <= 1) return fitting.singleOrNull()?.first
    val scored = fitting.mapNotNull { (f, args) ->
        var sum = 0
        for ((p, a) in args) sum += fitScore(f, p, a) ?: return@mapNotNull null
        Triple(f, args, sum)
    }
    val top = scored.maxOfOrNull { it.third } ?: return null
    val best = scored.filter { it.third == top }
    if (best.size == 1) return best[0].first
    fun types(c: Triple<FunD, List<Pair<Param, E>>, Int>) = c.second.map { (p, _) -> if (p.type.name in c.first.typeParams) null else resolveOrNull(if (p.vararg) p.type.args.firstOrNull() ?: p.type else p.type) }
    val tys = best.map { types(it) }
    fun atLeast(i: Int, j: Int) = tys[i].indices.all { k -> val x = tys[i][k]; val y = tys[j][k]; y == null || x != null && (x == y || isAny(y) || statically(x, y)) }
    val specific = best.indices.filter { i -> best.indices.all { j -> atLeast(i, j) } }.ifEmpty { best.indices.toList() }.map { best[it].first }
    return specific.minWith(compareBy({ it.typeParams.size }, { f -> f.params.count { it.vararg } }, { it.params.size }))
}

/** Whether [f] can be called with the arguments of [e]. */
private fun NativeBackend.accepts(f: FunD, e: CallE): Boolean = bindArgs(f, e)?.all { (p, a) -> fitScore(f, p, a) != null } == true

/** The extension called by `x.f(...)`, given the applicable ones in [cands] and the call [e] with `x` as its first argument.
 *  The library's own overloads are told apart by name, so the first one stands. */
internal fun NativeBackend.chooseExtension(cands: List<FunD>, e: CallE): FunD {
    val lib = compilationContext.libFuns
    if (cands.size == 1 || cands[0].name in lib) return cands[0]
    return chooseOverload(cands.filter { it.name !in lib }, e) ?: cands[0]
}

/** Whether `x.copy(...)` means the generated member of data class [t] and not a `copy` the class declares next to it. */
internal fun NativeBackend.isGeneratedCopy(t: Ty, n: String, e: CallE): Boolean =
    n.substringBefore(METHOD_OVERLOAD) == "copy" && isData(t) && methodOverloads(t, "copy").none { accepts(it, e) }

/** The overloads of method [n] (its source name) of [t], the inherited ones included. */
private fun NativeBackend.methodOverloads(t: Ty, n: String): List<FunD> {
    val ms: Collection<FunD> = when (t) { is Ty.Cls -> classes[t.name]?.methods?.values; is Ty.Iface -> ifaceDecls[t.name]?.methods; else -> null } ?: return emptyList()
    return ms.filter { it.name == n || it.name.startsWith(n + METHOD_OVERLOAD) }
}

/** The name under which [t] declares the method that `x.n(...)` with the arguments of [e] calls: [n] unless it is overloaded. */
internal fun NativeBackend.methodName(t: Ty, n: String, e: CallE): String {
    if (n !in compilationContext.methodOverloads) return n
    val ms = methodOverloads(t, n)
    return if (ms.size == 1 && ms[0].name == n) n else chooseOverload(ms, e)?.name ?: n
}

/** Whether [t] declares or inherits a method with the source name [n], whatever its parameters. */
internal fun NativeBackend.hasMethod(t: Ty, n: String): Boolean = hasMember(t, n) || n in compilationContext.methodOverloads && methodOverloads(t, n).isNotEmpty()

/** Whether [t] has a member extension [n] applicable to a receiver of type [recv]. */
internal fun NativeBackend.hasMemberExt(t: Ty, n: String, recv: Ty): Boolean {
    val m = "mext\$$n"
    val ms = if (m in compilationContext.methodOverloads) methodOverloads(t, m) else
        listOfNotNull(if (t is Ty.Cls) classes[t.name]?.methods?.get(m) else ifaceDecls[(t as? Ty.Iface)?.name]?.methods?.firstOrNull { it.name == m })
    return ms.any { f -> if (t is Ty.Iface) resolveOrNull(f.params[0].type) == recv else extMatches(recv, f.params[0].type, f.typeParams) }
}

/** The names of the captures of a closure that hold an object or receiver around the lambda, the innermost first. */
private val AROUND = listOf("\$recv", "\$thisCap", "\$outer")

/** The objects around the lambda compiled to the class [c] that it captured, with the expressions reading them inside it. */
internal fun NativeBackend.around(c: ClassInfo, path: E? = null): List<Pair<E, Ty>> = AROUND.flatMap { f ->
    val t = c.fields.firstOrNull { it.first == f }?.second ?: return@flatMap emptyList()
    val at: E = path?.let { MemberE(it, f, false, line = line) } ?: NameE(f, line = line)
    listOf(at to t) + ((t as? Ty.Cls)?.let { classes[it.name] }?.let { around(it, at) } ?: emptyList())
}

/** The captured object around the current lambda that has a member extension [n] for receivers of type [recv]. */
internal fun NativeBackend.capturedMext(n: String, recv: Ty): E? =
    owner?.let { around(it) }?.firstOrNull { (_, t) -> (t is Ty.Cls || t is Ty.Iface) && hasMemberExt(t, n, recv) }?.first

/** Whether [b], the body of a lambda, may call a member extension of [c] or of an object that [c], a closure, captured. */
internal fun NativeBackend.callsMemberExt(c: ClassInfo, b: Block): Boolean {
    val names = (listOf(c) + around(c).mapNotNull { (_, t) -> (t as? Ty.Cls)?.let { classes[it.name] } }).flatMap { it.methods.keys }
        .filter { it.startsWith("mext\$") }.map { it.removePrefix("mext\$").substringBefore(METHOD_OVERLOAD) }.toSet()
    if (names.isEmpty()) return false
    // Which operator function an operator stands for is not looked up: at worst the lambda keeps the object for nothing.
    val operators = names.any { it in OPERATOR_FUNS }
    var found = false
    Subst(emptyMap(), rw = { x ->
        val hit = when (x) {
            is MemberE -> x.n in names || "\$prop\$${x.n}" in names || "\$set\$${x.n}" in names
            is CallE -> (x.callee as? NameE)?.n in names
            is BinE, is UnE, is IndexE, is PostIncE -> operators
            else -> false
        }
        if (hit) found = true
        null
    }, srw = { s -> if (operators && (s is IncS || s is ForS || s is AssignS && s.op != "=")) found = true; null }).block(b)
    return found
}

private val OPERATOR_FUNS = setOf("plus", "minus", "times", "div", "rem", "rangeTo", "rangeUntil", "compareTo", "contains", "get", "set", "inc", "dec",
    "not", "unaryPlus", "unaryMinus", "plusAssign", "minusAssign", "timesAssign", "divAssign", "remAssign", "iterator")
