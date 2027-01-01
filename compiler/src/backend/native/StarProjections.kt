package zkotlin

// Star projections (`Box<*>`). Generic classes are monomorphized, so there is no type that holds every `Box<T>`: a star is
// the type argument that the value has at this use. In a parameter it is a type parameter of its own, in a cast, a check
// or a local variable it follows from the static type of the value.

/** Type parameters made for the stars of a function's parameters ([starParams]); a program cannot name one. */
private const val STAR = "\$star"
internal fun isStarParam(tp: String) = tp.startsWith(STAR)

/** A number, a Char or a Boolean that is not boxed. */
internal fun isPrimitive(t: Ty) = t.isNum || t == Ty.Char || t == Ty.I1

internal fun hasStar(t: TypeRef): Boolean = t.name == "*" || t.args.any(::hasStar)

/**
 * `fun f(b: Box<*>)` -> `fun <S> f(b: Box<S>)`, compiled once per kind of box. So are the stars in the result of a
 * function parameter (`() -> Box<*>`); those in its parameters stay, where a caller would have to take any box. Methods are
 * rewritten in classes that take no part in inheritance: an override has the parameter types of what it overrides.
 */
internal fun starParams(p: Program): Program {
    val supers = (p.classes.flatMap { it.supers } + p.ifaces.flatMap { it.supers }).toSet()
    fun fn(f: FunD): FunD {
        if (f.params.none { hasStar(it.type) }) return f
        val stars = ArrayList<String>()
        fun ty(t: TypeRef): TypeRef = when {
            t.name == "*" -> TypeRef("$STAR${stars.size}".also { stars.add(it) }, emptyList(), false)
            baseFn(t.name) == "\$Fn" || baseFn(t.name) == "\$FnR" -> TypeRef(t.name, t.args.dropLast(1) + ty(t.args.last()), t.nullable)
            else -> TypeRef(t.name, t.args.map(::ty), t.nullable)
        }
        val params = f.params.map { Param(it.name, ty(it.type), it.default, it.vararg, it.ctx) }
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
 * The type of a local variable declared as [t] for a value of the type [from]. Not for a number: `b.v == 1L` is false in
 * Kotlin for a `b: Box<*>` that holds an Int, but the comparison of an Int with a Long compares their values.
 */
internal fun NativeBackend.starLocal(t: TypeRef, from: Ty?): TypeRef {
    val r = starArgs(t, from) ?: return t
    if (t.args.indices.any { t.args[it].name == "*" && isPrimitive(resolve(r.args[it])) })
        fail("a variable of the type ${t.name}<*> that holds a primitive is not supported")
    return r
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
