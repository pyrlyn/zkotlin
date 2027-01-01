package zkotlin

// Type parameters that only a nested call ties together: in `take(src())` with `fun <X> take(g: G<X>)` and
// `fun <Y : Any> src(): G<Y>` nothing says what X and Y are, but they are equal and one of them has a declared bound. Kotlin
// takes the bound for both. Without a bound it is an error, as is a call with no other type parameter to tie it to.

/** A generic function or constructor as its callers see it: type parameters, arguments with their parameter types, result. */
private class GenericCall(val call: CallE, val line: Int, val tps: List<String>, val args: List<Pair<TypeRef, E>>, val ret: TypeRef?)

/** The call [a] of a generic top-level function or constructor that leaves type arguments to infer, or null. */
private fun NativeBackend.genericCall(a: E): GenericCall? {
    val n = ((a as? CallE)?.callee as? NameE)?.n ?: return null
    if (lookup(n) != null || n in Overloads.map) return null
    genericClasses[n]?.let { cd ->
        val given = a.typeArgs.ifEmpty { cd.typeParams.map { openTypeArg() } }
        if (given.size != cd.typeParams.size || given.none(::isOpenTypeArg)) return null
        val args = cd.typeParams.zip(given) { tp, t -> if (isOpenTypeArg(t)) TypeRef(tp, emptyList(), false) else t }
        return GenericCall(a, cd.line, cd.typeParams.filterIndexed { i, _ -> isOpenTypeArg(given[i]) }, givenArgs(cd.ctorParams, a) ?: return null, TypeRef(n, args, false))
    }
    val f = genericFuns[n]?.takeIf { n !in sigs && a.typeArgs.isEmpty() } ?: return null
    return GenericCall(a, f.line, f.typeParams, givenArgs(f.params, a) ?: return null, f.ret)
}

/** The type parameters of [inner] with the type arguments of the parameter type [pt] that they equal: X and Y for `G<X>` and `G<Y>`. */
private fun NativeBackend.links(pt: TypeRef, inner: GenericCall): List<Pair<TypeRef, String>> {
    val out = ArrayList<Pair<TypeRef, String>>()
    fun walk(p: TypeRef, r: TypeRef) {
        if (p.name != r.name || p.args.size != r.args.size || p.name !in genericClasses && p.name !in genericIfaces) return
        for ((x, y) in p.args.zip(r.args)) if (y.name in inner.tps && y.args.isEmpty()) out.add(x to y.name) else walk(x, y)
    }
    inner.ret?.let { walk(pt, it) }
    return out
}

private fun NativeBackend.linksOf(tp: String, pt: TypeRef, inner: GenericCall): List<String> =
    links(pt, inner).mapNotNull { (x, y) -> y.takeIf { x.name == tp && x.args.isEmpty() } }

/** A type argument to infer, next to ones that are known: `GenericType<_, Int>()`. */
internal fun openTypeArg() = TypeRef("_", emptyList(), false)
internal fun isOpenTypeArg(t: TypeRef) = t.name == "_"

internal fun mentions(t: TypeRef, tp: String): Boolean = t.name == tp || t.args.any { mentions(it, tp) }

/** Do the arguments of [c] say nothing about its type parameter [tp]? A lambda without parameter types takes the type it gets. */
private fun NativeBackend.uninformed(c: GenericCall, tp: String): Boolean = c.args.all { (pt, a) ->
    when {
        !mentions(pt, tp) || a is NullL && pt.nullable -> true
        a is LambdaE -> baseFn(pt.name).let { it == "\$Fn" || it == "\$FnR" } && !mentions(pt.args.last(), tp) && a.body.paramTypes.all { it == null }
        else -> { val inner = genericCall(a); inner != null && linksOf(tp, pt, inner).let { l -> l.isNotEmpty() && l.all { uninformed(inner, it) } } }
    }
}

/** Completes the type arguments [env] of the call with the callee [callee]; a `null` argument alone does not say what T is. */
internal fun NativeBackend.addLinkedTypes(callee: E, env: MutableMap<String, Ty>) {
    for ((tp, t) in linkedTypes[callee].orEmpty()) if (tp !in env || env[tp] == Ty.RawPtr) env[tp] = t
}

/** Is [a] a call with a type parameter that its arguments say nothing about? */
internal fun NativeBackend.uninformedCall(a: E): Boolean = genericCall(a)?.let { c -> c.tps.any { uninformed(c, it) } } == true

/** The declared bounds of [tp] and of the type parameters of nested calls that are equal to it; `Any?` is none. */
private fun NativeBackend.linkedBounds(c: GenericCall, tp: String): List<Ty> {
    val b = TypeParamBounds.bounds["${c.line}:$tp"]?.takeIf { b -> !(b.name == "Any" && b.nullable) && c.tps.none { mentions(b, it) } }
    val own = if (b == null) null else if (b.name == "Any") anyTy() else resolveOrNull(b)
    return listOfNotNull(own, linkedTypes[c.call.callee]?.get(tp)) +
        c.args.flatMap { (pt, a) -> genericCall(a)?.let { inner -> linksOf(tp, pt, inner).flatMap { linkedBounds(inner, it) } }.orEmpty() }
}

/**
 * Generates [a], the argument for a parameter of the type [pt] of the call [outer] of a generic function (at [line], with the
 * type parameters [tps] and the parameter types [params]). The type parameters of [a] that its own arguments leave open take
 * the types known for the ones they are equal to, [env], or else the narrowest declared bound.
 */
internal fun <R> NativeBackend.withLinkedTypes(outer: CallE, line: Int, tps: List<String>, params: List<TypeRef>, args: List<E>, pt: TypeRef, a: E, env: Map<String, Ty>, gen: () -> R): R {
    val inner = genericCall(a) ?: return gen()
    val out = GenericCall(outer, line, tps, params.zip(args), null)
    val types = HashMap<String, Ty>()
    for ((x, y) in links(pt, inner)) {
        if (y in types || !uninformed(inner, y)) continue
        types[y] = if (tps.none { it !in env && mentions(x, it) }) { val sv = tenv; tenv = sv + env; try { resolve(x) } catch (_: CompileError) { continue } finally { tenv = sv } } else {
            if (x.name !in tps || !uninformed(out, x.name)) continue
            val bounds = linkedBounds(out, x.name)
            bounds.firstOrNull { t -> bounds.all { isAny(it) || statically(t, it) } } ?: continue
        }
    }
    if (types.isEmpty()) return gen()
    val callee = inner.call.callee; val old = linkedTypes[callee]
    linkedTypes[callee] = types
    try { return gen() } finally { if (old == null) linkedTypes.remove(callee) else linkedTypes[callee] = old }
}
