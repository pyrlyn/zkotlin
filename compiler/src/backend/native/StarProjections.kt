package zkotlin

// Star projections (`Box<*>`). Generic classes are monomorphized, so a star is the type argument that the value has at this
// use where that is known: in a parameter it is a type parameter of its own, in a cast, a check or a local variable it
// follows from the static type of the value. Elsewhere `Box<*>` is a type of its own (StarTypes.kt).

/** Type parameters made for the stars of a function's parameters ([starParams]); a program cannot name one. */
private const val STAR = "\$star"
internal fun isStarParam(tp: String) = tp.startsWith(STAR)

/** A number, a Char or a Boolean that is not boxed. */
internal fun isPrimitive(t: Ty) = t.isNum || t == Ty.Char || t == Ty.I1

/** Types whose values hold many values of one of their type arguments. Not a set: a `Set<Box<Int>>` is no `Set<Box<*>>` here. */
private val MANY = setOf("List", "MutableList", "ArrayList", "Array", "Collection", "MutableCollection", "Iterable", "Map", "MutableMap", "HashMap", "LinkedHashMap")

internal fun hasStar(t: TypeRef): Boolean = t.name == "*" || t.args.any(::hasStar)

/**
 * `fun f(b: Box<*>)` -> `fun <S> f(b: Box<S>)`, compiled once per kind of box. So are the stars in the result of a
 * function parameter (`() -> Pair<*, T>`); those in its parameters stay, where a caller would have to take any box. So do
 * the boxes in a list (`List<Box<*>>`), which may differ. What stays is a type of its own ([StarTypes]). Methods are
 * rewritten in classes that take no part in inheritance: an override has the parameter types of what it overrides.
 */
internal fun starParams(p: Program): Program {
    val supers = (p.classes.flatMap { it.supers } + p.ifaces.flatMap { it.supers }).toSet()
    val open = (p.classes.filter { it.typeParams.isNotEmpty() && !it.isValue }.map { it.name } + p.ifaces.filter { it.typeParams.isNotEmpty() }.map { it.name }).toSet()
    fun fn(f: FunD): FunD {
        if (f.params.none { hasStar(it.type) }) return f
        val stars = ArrayList<String>()
        fun ty(t: TypeRef, each: Boolean = false): TypeRef = when {
            each && t.name in open && t.args.all(::isStar) -> t
            t.name == "*" -> TypeRef("$STAR${stars.size}".also { stars.add(it) }, emptyList(), false)
            baseFn(t.name) == "\$Fn" || baseFn(t.name) == "\$FnR" -> TypeRef(t.name, t.args.dropLast(1) + ty(t.args.last(), true), t.nullable)
            else -> TypeRef(t.name, t.args.map { ty(it, t.name in MANY) }, t.nullable)
        }
        val params = f.params.map { Param(it.name, ty(it.type, it.vararg), it.default, it.vararg, it.ctx) }
        if (stars.isEmpty()) return f
        return FunD(f.name, params, f.ret, f.body, f.exprBody, f.line, f.typeParams + stars, f.recv, isSuspend = f.isSuspend)
    }
    val funs = p.funs.map(::fn)
    val classes = p.classes.map { c ->
        if (c.supers.any { it != "Any" } || c.name in supers) return@map c
        val methods = c.methods.map(::fn)
        if (methods.indices.all { methods[it] === c.methods[it] }) c
        else ClassD(c.name, c.fields, c.supers, methods, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }
    return if (funs.indices.all { funs[it] === p.funs[it] } && classes.indices.all { classes[it] === p.classes[it] }) p
    else Program(funs, classes, p.ifaces, p.globals, p.companions)
}

/**
 * [t] with its stars replaced by what a value of the static type [from] has there, or null if that does not say: `D<*>` is
 * `D<Int>` for a `B<Int>` when `class D<T> : B<T>`, and `B<*>` is `B<Int>` for a `D<Int>`.
 */
internal fun NativeBackend.starArgs(t: TypeRef, from: Ty?): TypeRef? {
    if (from == null || t.args.none { it.name == "*" }) return null
    if (t.name in genericClasses || t.name in genericIfaces) {
        val down = inferTypeArgs(TypeRef(t.name, emptyList(), t.nullable), from)
        if (down.args.isNotEmpty()) return TypeRef(t.name, t.args.mapIndexed { i, a -> if (a.name == "*") down.args[i] else a }, t.nullable)
    }
    val stars = ArrayList<String>()
    val open = TypeRef(t.name, t.args.map { a ->
        if (a.name == "*") TypeRef("$STAR${stars.size}".also { stars.add(it) }, emptyList(), false) else a
    }, t.nullable)
    val env = HashMap<String, Ty>()
    unify(open, from, stars, env)
    return if (stars.all { it in env }) Subst(env.mapValues { tyRef(it.value) }).ty(open) else null
}

/**
 * The type of a local variable declared as [t] for a value of the type [from]: the one of the value, unless the variable
 * can get another box. Not for a number: `b.v == 1L` is false in Kotlin for a `b: Box<*>` that holds an Int, but the
 * comparison of an Int with a Long compares their values.
 */
internal fun NativeBackend.starLocal(t: TypeRef, from: Ty?, isVar: Boolean): TypeRef {
    val r = starArgs(t, from) ?: return t
    if (r.args.any(::isStar)) return t
    val primitive = t.args.indices.any { t.args[it].name == "*" && isPrimitive(resolve(r.args[it])) }
    if ((isVar || primitive) && openStar(t) != null) return t
    if (primitive)
        fail("a variable of the type ${t.name}<*> that holds a primitive is not supported")
    return r
}

/** The type [t] if it is a `Box<*>` of a generic class or interface. Not `Comparable<*>`: a boxed number does not implement it. */
internal fun NativeBackend.openStar(t: TypeRef): Ty? =
    if (t.name != "Comparable" && (t.name in genericClasses && !genericClasses.getValue(t.name).isValue || t.name in genericIfaces) && t.args.all(::isStar)) resolve(TypeRef(t.name, t.args, false)) else null

/** The type `n<*>` ([StarTypes]). */
internal fun NativeBackend.starType(n: String, args: List<TypeRef>): Ty {
    if (!args.all { isStar(it) || tenv[it.name] === STAR_TY }) fail("star projections of some of the type arguments of $n are supported in parameters and casts only")
    val s = starName(n)
    if (s in ifaces) return Ty.Iface(s)
    if (genericClasses[n]?.isValue == true) fail("$n<*> is supported in parameters and casts only")
    anyTy()
    touchedMissing = true
    missing.getOrPut(s) { NeedInstance(n, args.map { TypeRef("*", emptyList(), false) }) }
    return Ty.Iface(s)
}

/** `Any?`, the type of a type parameter that nothing constrains. */
internal fun NativeBackend.anyTy(): Ty = if ("Any" in ifaces) Ty.Iface("Any") else throw NeedAny()

/**
 * Does the builder lambda [b] use its receiver, of the generic type [recv], without saying what the type parameters are?
 * Kotlin takes `Any?` for them. Only for statements that are a star cast of `this` or a call of a method without parameters
 * whose result is not used: any other use might constrain the type in a way that the builder inference does not know.
 */
internal fun NativeBackend.unconstrainedReceiver(b: Block, recv: TypeRef): Boolean {
    val cd = genericClasses[recv.name] ?: return false
    fun names(t: TypeRef): Boolean = t.name in cd.typeParams || t.args.any(::names)
    var used = false
    for (s in b.stmts) {
        val e = (s as? ExprS)?.e
        when {
            e is AsE && (e.e as? NameE)?.n == "this" && e.type.args.isNotEmpty() && e.type.args.all { it.name == "*" } -> {}
            e is CallE && e.callee is NameE && e.args.isEmpty() && e.typeArgs.isEmpty() && e.lambda == null && lookup(e.callee.n) == null -> {
                val m = cd.methods.singleOrNull { it.name == e.callee.n && it.params.isEmpty() && it.typeParams.isEmpty() } ?: return false
                if (m.ret?.let(::names) == true) used = true
            }
            else -> return false
        }
    }
    return used
}
