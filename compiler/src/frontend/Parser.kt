package zkotlin

private val ASSIGN_OPS = setOf("=", "+=", "-=", "*=", "/=", "%=")
private val IN_OPS = setOf("in", "!in")
private val INFIX_FUNS = setOf("and", "or", "xor", "shl", "shr", "ushr", "until", "downTo", "step")
private val GENERIC_CALLS = setOf("ArrayList", "mutableListOf", "arrayListOf", "listOf", "HashMap", "hashMapOf", "mutableMapOf")
private val CALL_AFTER_TYPE_ARGS = setOf("(", "{")
private val REF_AFTER_TYPE_ARGS = setOf("::")
private val LAMBDA_METHODS = setOf("usePinned", "map", "filter", "forEach", "sumOf", "count")

/** Names after which `{` does not start a trailing lambda. */
private val NO_TRAILING = setOf("try", "do", "else", "finally", "init", "object", "catch", "return", "this")

/** Types no other type is a subtype of: a value of one is never passed to a parameter of another. */
private val FINAL_TYPES = setOf("Int", "Long", "Short", "Byte", "UInt", "ULong", "UShort", "UByte", "Double", "Float", "Boolean", "Char", "String", "IntRange", "LongRange", "CharRange")
private val VISIBILITIES = setOf("private", "protected", "internal", "public")
private val MEMBER_MODS = setOf("override", "open", "public", "private", "protected", "internal", "final", "abstract", "const", "operator", "infix", "sealed", "lateinit", "tailrec", "suspend")

internal fun isOpTok(x: Tok, vararg ss: String) = x.k == K.OP && x.s in ss
internal fun isIdTok(x: Tok, vararg ss: String) = x.k == K.ID && x.s in ss

/** The parameter of an implicit primary constructor that stands next to a parameterless secondary one. */
internal const val IMPLICIT_PRIMARY = "\$primary"

class Parser(toks: List<Tok>) {
    /** Tokens padded with extra EOF tokens, so lookahead (`t[p + 1]`) at the end of an unclosed file is an error, not a crash. */
    private val t: List<Tok> = companionExtensions(if (toks.isNotEmpty() && toks.last().k == K.EOF) toks + List(8) { toks.last() } else toks)
    /** Names of `infix fun`s declared in the source (`a name b` parses as `a.name(b)`). */
    private val userInfix: MutableSet<String> = hashSetOf("to", "union", "intersect", "subtract", "zip", "matches", "contentEquals", "contentDeepEquals").also { set ->
        for (i in t.indices) if (t[i].k == K.ID && t[i].s == "infix") {
            var j = i + 1
            while (j < t.size && !(t[j].k == K.OP && t[j].s == "(")) j++
            if (j < t.size && t[j - 1].k == K.ID) set.add(t[j - 1].s)
        }
    }
    private var destructN = 0
    /** Extra statements produced by a destructuring declaration, emitted after the one [stmt] returned. */
    private val pendingStmts = ArrayList<S>()
    /** `get` calls produced by multi-argument indexing `a[i, j]` (assignable). */
    private val multiIdx = HashSet<E>()

    /** `a[i, j] op= v` -> `a.set(i, j, v)` / `a.set(i, j, a.get(i, j) op v)`, receiver and indices evaluated once. */
    private fun multiIndexAssign(g: CallE, op: String, v: E): S {
        val m = g.callee as MemberE; val line = g.line
        fun mk(e: E): E = e.also { it.line = line }
        if (op == "=") return ExprS(mk(CallE(mk(MemberE(m.recv, "set", false)), emptyList(), g.args + v, null)), line = line)
        if (bodyLevel == 0) fail("compound assignment to a multi-index outside a body is not supported")
        val tmp = { e: E -> val n = "\$mi${destructN++}"; pendingDecls.add(VarS(n, false, null, e, line = line)); mk(NameE(n)) }
        val r = tmp(m.recv); val a = g.args.map(tmp)
        val cur = mk(CallE(mk(MemberE(r, "get", false)), emptyList(), a, null))
        return ExprS(mk(CallE(mk(MemberE(r, "set", false)), emptyList(), a + mk(BinE(BinOp.of(op.dropLast(1)), cur, v)), null)), line = line)
    }
    /** Classes of anonymous objects (`object : T { }` expressions) declared before the current statement. */
    private var pendingDecls = ArrayList<S>()
    /** Anonymous-object classes outside function bodies (property initializers): top-level classes. */
    private val topAnon = ArrayList<ClassD>()
    private val topAnonNames = HashSet<String>()
    /** Anonymous functions outside function bodies (top-level property initializers): top-level functions. */
    private val topAnonFuns = ArrayList<FunD>()
    private var bodyLevel = 0
    /** [bodyLevel] directly inside the body of a local class: its initializers belong to the class, not to the function around it. */
    private var classLevel = 0
    private var anonN = 0
    /** Name given to the anonymous function being parsed (`fun(x: Int) = ...`, `fun String.(y: String) = ...`). */
    private var anonFun: String? = null
    // Label of the anonymous function being parsed (`l@ fun () { return@l 1 }`): its labeled return is a plain return.
    private var anonLabel: String? = null
    private fun fname(): String = anonFun?.takeIf { isOp("(") } ?: ident()

    /** Data class: generated toString, componentN, hashCode and `$equals` (structural `==`) over the constructor properties. */
    /** Value classes as declared (single- and multi-field), for [checkValueRecursion]. */
    private val valueDecls = ArrayList<ClassD>()

    /** Recursive value classes, and self-bounded multi-field ones, are not supported (unbounded unwrapping / instantiation). */
    private fun checkValueRecursion() {
        val names = valueDecls.map { it.name }.toSet()
        fun mentions(t: TypeRef?): Boolean = t != null && (t.name in names || t.args.any { mentions(it) })
        fun refs(t: TypeRef?): List<String> = if (t == null) emptyList() else listOfNotNull(t.name.takeIf { it in names }) + t.args.flatMap { refs(it) }
        val edges = valueDecls.associate { c -> c.name to c.fields.flatMap { refs(it.type) }.toSet() }
        fun reaches(from: String, to: String, seen: HashSet<String> = HashSet()): Boolean =
            edges[from].orEmpty().any { it == to || (seen.add(it) && reaches(it, to, seen)) }
        for (c in valueDecls) {
            if (reaches(c.name, c.name)) fail("recursive value classes are not supported (${c.name})")
            if (c.fields.size >= 2 && c.typeParams.any { tp -> mentions(TypeParamBounds.bounds["${c.line}:$tp"]) }) fail("self-bounded value classes are not supported (${c.name})")
        }
    }

    /** Classes that declare `final override fun toString()`, and the `toString` generated for data objects. */
    private val finalToString = HashSet<String>()
    private val dataToString = ArrayList<FunD>()

    /** A data object gets no `toString` if a superclass has a final one. */
    private fun keepFinalToString(classes: MutableList<ClassD>) {
        if (finalToString.isEmpty()) return
        val byName = classes.associateBy { it.name }
        for ((i, c) in classes.withIndex()) {
            val generated = c.methods.firstOrNull { m -> dataToString.any { it === m } } ?: continue
            if (generateSequence(byName[c.superClass]) { byName[it.superClass] }.none { it.name in finalToString }) continue
            classes[i] = ClassD(c.name, c.fields, c.supers, c.methods.filter { it !== generated }, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
        }
    }

    private fun dataClass(c: ClassD): ClassD {
        val props = c.ctorParams.filter { p -> c.fields.any { it.name == p.name } }
        // An overload with parameters does not replace the generated member.
        val have = c.methods.filter { it.params.isEmpty() }.map { it.name }.toSet()
        val ms = ArrayList(c.methods)
        val l = c.line
        fun nm(n: String) = NameE(n, line = l)
        fun call(r: E, n: String) = CallE(MemberE(r, n, false, line = l), emptyList(), emptyList(), null, line = l)
        if ("toString" !in have) {
            val parts = ArrayList<StrPart>()
            props.forEachIndexed { i, p -> parts.add(StrText((if (i == 0) writtenName(c.name) + "(" else ", ") + p.name + "=")); parts.add(nm(p.name)) }
            parts.add(StrText(if (props.isEmpty()) writtenName(c.name) + "()" else ")"))
            ms.add(FunD("toString", emptyList(), TypeRef("String", emptyList(), false), null, StrL(parts, line = l), l))
        }
        props.forEachIndexed { i, p -> if ("component${i + 1}" !in have) ms.add(FunD("component${i + 1}", emptyList(), p.type, null, nm(p.name), l)) }
        if ("hashCode" !in have) {
            var h: E = IntL(0, false)
            props.forEachIndexed { i, p ->
                val ph = call(nm(p.name), "hashCode")
                h = if (i == 0) ph else BinE(BinOp.PLUS, BinE(BinOp.TIMES, h, IntL(31, false), line = l), ph, line = l)
            }
            ms.add(FunD("hashCode", emptyList(), TypeRef("Int", emptyList(), false), null, h, l))
        }
        val self = TypeRef(c.name, c.typeParams.map { TypeRef(it, emptyList(), false) }, false)
        var eq: E = BoolL(true)
        props.forEachIndexed { i, p ->
            // Double properties compare like Double.equals (bits: NaN == NaN, 0.0 != -0.0).
            fun bits(e: E): E = if (p.type.name == "Double" || p.type.name == "Float" || p.type.name in c.typeParams) CallE(MemberE(e, "\$bits", false, line = l), emptyList(), emptyList(), null, line = l) else e
            // Arrays compare by identity in Kotlin's data-class equality (`Array<T>` is a list here, whose `==` would
            // compare contents). Short/UByte/UShort arrays share the representation of the arrays they widen to.
            val arr = p.type.name == "Array" || p.type.name in ANY_BOXED_ARRAYS || p.type.name in setOf("ShortArray", "UByteArray", "UShortArray")
            val one = BinE(if (arr) BinOp.IDENT else BinOp.EQ, bits(nm(p.name)), bits(MemberE(nm("other"), p.name, false, line = l)), line = l)
            eq = if (i == 0) one else BinE(BinOp.AND, eq, one, line = l)
        }
        ms.add(FunD("\$equals", listOf(Param("other", self)), TypeRef("Boolean", emptyList(), false), null, eq, l))
        return ClassD(c.name, c.fields, c.supers, ms, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }

    private var p = 0
    /** Newlines are insignificant while inside (...) or [...]; a `{` block resets that. */
    private val depth = ArrayList<Int>().apply { add(0) }

    private fun fail(msg: String, tk: Tok = t[p]): Nothing = throw CompileError("line ${tk.line}: $msg (at '${tk.s}')")
    private fun peek(): Tok { if (depth.last() > 0) while (t[p].k == K.NL) p++; return t[p] }
    private fun next(): Tok { val x = peek(); p++; return x }
    private fun isOp(s: String) = peek().let { it.k == K.OP && it.s == s }
    /** A list item must be followed by a comma or [end]. `f(1 2)` used to be parsed as two arguments. */
    private fun commaOr(end: String) { if (isOp(",")) next() else if (!isOp(end)) fail("expected ',' or '$end'") }
    private fun isId(s: String) = peek().let { it.k == K.ID && it.s == s }
    private fun expectOp(s: String) { val x = next(); if (!(x.k == K.OP && x.s == s)) fail("expected '$s'", x) }
    private fun ident(): String { val x = next(); if (x.k != K.ID) fail("expected identifier", x); return x.s }
    private fun skipNL() { while (t[p].k == K.NL || (t[p].k == K.OP && t[p].s == ";")) p++ }
    private fun skipNL0() { while (t[p].k == K.NL) p++ }
    private fun skipNLOnly() { while (t[p].k == K.NL) p++ }
    private fun skipLine() { while (t[p].k != K.NL && t[p].k != K.EOF) p++ }
    private inline fun <T> nested(d: Int, f: () -> T): T { depth.add(d); try { return f() } finally { depth.removeAt(depth.size - 1) } }

    /**
     * Extension functions on a (non-generic, or generic with the extension's own type parameters as arguments) class
     * of this program become methods of that class (member semantics for `this` and implicit receivers); others become
     * top-level functions `ext$Recv$name(this: Recv, ...)`, which the backend calls for `recv.name(...)`.
     */
    /** `get() = e` / `get() { ... }` after a property declaration (possibly on the next line): the getter as a function. */
    /** `set(v) { ... }` / `set(v) = expr` after a computed property's getter: the setter `$set$n(v)`. */
    private fun setterNoField(n: String, ty: TypeRef): FunD? {
        val save = p
        skipNL()
        if (peek().k == K.ID && peek().s in VISIBILITIES && t[p + 1].k == K.ID && t[p + 1].s == "set") p++
        if (!(isId("set") && t[p + 1].k == K.OP && t[p + 1].s == "(")) { p = save; return null }
        val line = next().line
        expectOp("("); val pn = ident(); if (isOp(":")) { next(); type() }; expectOp(")")
        val unit = TypeRef("Unit", emptyList(), false)
        return if (isOp("=")) { next(); skipNLOnly(); FunD("\$set\$$n", listOf(Param(pn, ty)), unit, Block(listOf(ExprS(expr()))), null, line) }
        else FunD("\$set\$$n", listOf(Param(pn, ty)), unit, block(), null, line)
    }

    /** A function whose expression body follows (after `=`); declarations the expression needs (anonymous objects and functions) go first. */
    private fun exprBodyFun(name: String, params: List<Param>, ret: TypeRef?, line: Int, typeParams: List<String>, recv: TypeRef?, isSuspend: Boolean = false): FunD {
        val outerDecls = pendingDecls; pendingDecls = ArrayList(); bodyLevel++
        val (e, ds) = try { expr() to pendingDecls } finally { pendingDecls = outerDecls; bodyLevel-- }
        if (ds.isEmpty()) return FunD(name, params, ret, null, e, line, typeParams, recv, isSuspend = isSuspend)
        // `= object : T { }`: the anonymous class is declared in a block body; the function returns T.
        val anon = (ds.last() as? LocalDeclS)?.d as? ClassD
        val r = ret ?: if (anon != null && e is CallE && (e.callee as? NameE)?.n == anon.name) TypeRef(anon.supers.firstOrNull() ?: anon.name, anon.superTypeArgs[anon.supers.firstOrNull()] ?: emptyList(), false) else null
        // No declared return type and the body is more than the object itself (`(object : A {}) as A`): keep an
        // expression body (a block-valued `when`) so the return type is inferred from the whole expression.
        return if (r == null) FunD(name, params, null, null, WhenE(null, listOf(WhenBranch(null, Block(ds + ExprS(e, line = line)))), line = line), line, typeParams, recv, isSuspend = isSuspend)
        else FunD(name, params, r, Block(ds + RetS(e, line = line)), null, line, typeParams, recv, isSuspend = isSuspend)
    }

    private fun getter(fname: String, ty: TypeRef?, typeParams: List<String>, recv: TypeRef?): FunD? {
        val save = p
        while (t[p].k == K.NL) p++
        if (!(isId("get") && t[p + 1].k == K.OP && t[p + 1].s == "(")) { p = save; return null }
        val line = next().line
        expectOp("("); expectOp(")")
        val rt = if (isOp(":")) { next(); type() } else ty
        return if (isOp("=")) { next(); skipNLOnly(); exprBodyFun(fname, emptyList(), rt, line, typeParams, recv) }
        else FunD(fname, emptyList(), rt, block(), null, line, typeParams, recv)
    }

    /**
     * Accessors after a body property with an initializer (`var x: T = v` + `get() = ...` / `set(v) { field = v }`):
     * the backing field becomes `$bf$x`, the getter `$prop$x`, the setter `$set$x(v)`; `field` names the backing field.
     */
    private fun accessors(n: String, ty: TypeRef?, f: FieldD, isVar: Boolean): Pair<FieldD, List<FunD>>? {
        val save = p
        var get: FunD? = null; var set: FunD? = null; var bare = false
        while (true) {
            val at = p
            skipNL()
            while (peek().k == K.ID && peek().s in VISIBILITIES && t[p + 1].k == K.ID && t[p + 1].s in setOf("get", "set")) p++
            if (get == null && isId("get") && t[p + 1].k == K.OP && t[p + 1].s == "(") { get = getter("\$prop\$$n", ty, emptyList(), null); continue }
            if (set == null && isId("set") && t[p + 1].k == K.OP && t[p + 1].s == "(") {
                val line = next().line; next()
                val pn = ident(); if (isOp(":")) { next(); type() }
                expectOp(")")
                val body = if (isOp("=")) { next(); skipNLOnly(); Block(listOf(ExprS(expr(), line = line))) } else block()
                set = setter("\$set\$$n", pn, ty, "\$prop\$$n", body, line)
                continue
            }
            // A bare `private set` (visibility only) keeps the default setter.
            if (set == null && !bare && isId("set") && !(t[p + 1].k == K.OP && t[p + 1].s == "(")) { next(); bare = true; continue }
            p = at; break
        }
        if (get == null && set == null) { if (!bare) p = save; return null }
        if ((set != null || bare) && !isVar) fail("val cannot have a setter")
        // The class is part of the name: a property that this one overrides may have a value of its own.
        val bfn = "\$bf\$${curClass ?: "anon$anonN"}\$$n"
        val sub = Subst(emptyMap(), rw = { x: E -> if (x is NameE && x.n == "field") NameE(bfn, line = x.line) else null },
            srw = { st: S -> if (st is AssignS && st.target is NameE && (st.target).n == "field") AssignS(NameE(bfn), st.op, sub0!!.e(st.value), line = st.line) else null })
        sub0 = sub
        val g = get?.let { sub.fn(it) } ?: FunD("\$prop\$$n", emptyList(), ty, null, NameE(bfn), f.init?.line ?: 0)
        val st = set?.let { sub.fn(it) } ?: if (isVar) setter("\$set\$$n", "v\$", ty, "\$prop\$$n", Block(listOf(AssignS(NameE(bfn), "=", NameE("v\$")))), g.line) else null
        val bf = FieldD(bfn, f.type, true, f.init, f.lateinit, f.modifier)
        return bf to listOfNotNull(g, st)
    }
    private var sub0: Subst? = null

    /** `private set` after a delegated property: visibility only. */
    private fun bareSetter() {
        val at = p
        skipNL()
        if (peek().k == K.ID && peek().s in VISIBILITIES && t[p + 1].k == K.ID && t[p + 1].s == "set") p += 2 else p = at
    }

    /**
     * Top-level computed property `val x: T get() = ...` / `var x: T get() ... set(v) ...` (no backing field, possibly
     * with context parameters): the getter `$get$x()` (read like an object accessor), the setter `$tset$x(v)`.
     */
    /**
     * Delegated property `val x: T by d` (see [propertyRef] for the `KProperty` argument): a hidden field `$dg$x = d`, the getter
     * `d.getValue(thisRef, null)` and for `var` the setter `d.setValue(thisRef, null, v)`.
     */
    private fun delegated(n: String, ty: TypeRef?, isVar: Boolean, thisRef: E, gname: String, sname: String, dn: String = "\$dg\$$n",
                          provideRef: E = thisRef): Pair<FieldD, List<FunD>> {
        val line = next().line; skipNLOnly()
        val d = provided(typedNotNull(typedLazy(dropLazyMode(expr()), ty), ty), provideRef, n)
        fun call(m: String, extra: List<E>) = CallE(MemberE(NameE(dn, line = line), m, false, line = line), listOfNotNull(ty), listOf(thisRef, propertyRef(n, line)) + extra, null, line = line)
        // `by lazy { }` (the prelude's Lazy): read its `value`.
        val g = FunD(gname, emptyList(), ty, null, if (isLazyCall(d)) MemberE(NameE(dn, line = line), "value", false, line = line) else call("getValue", emptyList()), line)
        val s = if (!isVar) null else if (ty != null) FunD(sname, listOf(Param("v\$", ty)), TypeRef("Unit", emptyList(), false),
            Block(listOf(ExprS(call("setValue", listOf(NameE("v\$"))), line = line))), null, line)
            // Without a declared type the setter takes the getter's inferred type (resolved by inferReturnTypes).
            else FunD(sname, listOf(Param("v\$", TypeRef(GETTER_TYPE, listOf(TypeRef(gname, emptyList(), false)), false))), null, null, call("setValue", listOf(NameE("v\$"))), line)
        // Without a declared type the getter's type is inferred from `getValue`.
        return FieldD(dn, null, false, d) to listOfNotNull(g, s)
    }
    /** `var x: Int by Delegates.notNull()`: only the property names the type. */
    private fun typedNotNull(d: E, ty: TypeRef?): E = if (ty != null && d is CallE && d.typeArgs.isEmpty() && (d.callee as? MemberE)?.let { it.n == "notNull" && (it.recv as? NameE)?.n == "Delegates" } == true)
        CallE(d.callee, listOf(ty), d.args, d.lambda, line = d.line) else d
    /**
     * A property delegate expression [d] of the property [n] as `d.$provideDelegate(thisRef, property)`: the backend calls `provideDelegate`
     * when the delegate's type has that operator and otherwise yields `d` itself.
     */
    private fun provided(d: E, thisRef: E, n: String): E = if (isLazyCall(d)) d
        else CallE(MemberE(d, "\$provideDelegate", false, line = d.line), emptyList(), listOf(thisRef, propertyRef(n, d.line)), null, line = d.line)
    /** The `property` argument of delegate operators: a `KProperty` with the name if the source uses it, else null. */
    private fun propertyRef(n: String, line: Int): E =
        if (usesKProperty) CallE(NameE("KProperty", line = line), emptyList(), listOf(strL(n)), null, line = line) else NullL()
    private val usesKProperty = t.any { it.k == K.ID && (it.s == "Delegates" || it.s.startsWith("KProperty") || it.s.startsWith("KMutableProperty")) }
    /** `lazy(LazyThreadSafetyMode.X) { }` -> `lazy { }` (single-threaded, the mode does not matter). */
    private fun dropLazyMode(d: E): E = if (isLazyCall(d) && d is CallE && d.lambda != null && d.args.size == 1 && (d.args[0] as? MemberE)?.recv.let { it is NameE && it.n == "LazyThreadSafetyMode" })
        CallE(d.callee, d.typeArgs, emptyList(), d.lambda, line = d.line) else d
    /** `val x: T by lazy { }`: the declared type is lazy's type argument (`lazy { null }` alone cannot be typed). */
    private fun typedLazy(d: E, ty: TypeRef?): E = if (ty != null && isLazyCall(d) && d is CallE && d.typeArgs.isEmpty())
        CallE(d.callee, listOf(ty), d.args, d.lambda, line = d.line) else d
    private fun isLazyCall(d: E) = d is CallE && (d.callee as? NameE)?.n == "lazy"
    /** Delegated locals initialized with `lazy { }`. */
    private var lazyLocals = HashSet<String>()
    /** Top-level delegated property: its hidden global, added by program() in declaration order. */
    private var pendingGlobal: VarS? = null

    /** `lateinit var x: T` of the file: `$tbf$x: T?` starts as null, the getter checks it. */
    private fun topLateinit(funs: MutableList<FunD>): VarS {
        val line = next().line; next()
        val n = ident(); expectOp(":")
        val ty = type(); val v = "\$tbf\$$n"
        funs.add(FunD("\$get\$$n", emptyList(), ty, null, lateValue(n, NameE(v, line = line)), line))
        funs.add(FunD("\$tset\$$n", listOf(Param("v\$", ty)), TypeRef("Unit", emptyList(), false), Block(listOf(AssignS(NameE(v, line = line), "=", NameE("v\$", line = line), line = line))), null, line))
        return VarS(v, true, TypeRef(ty.name, ty.args, true), NullL(), line = line)
    }

    private fun topProperty(funs: MutableList<FunD>): Boolean {
        val save = p
        val isVar = next().s == "var"
        if (peek().k == K.ID && t[p + 1].k == K.ID && t[p + 1].s == "by") {
            val n = ident()
            val (df, acc) = delegated(n, null, isVar, NullL(), "\$get\$$n", "\$tset\$$n")
            pendingGlobal = VarS(df.name, false, null, df.init!!, line = acc[0].line)
            funs.addAll(acc); return true
        }
        if (peek().k == K.ID && t[p + 1].k == K.OP && t[p + 1].s == "=" && pendingCtx == null) return topBackedProperty(funs, ident(), null, isVar, save)
        if (peek().k != K.ID || !(t[p + 1].k == K.OP && t[p + 1].s == ":")) { p = save; return false }
        val n = ident(); next(); val ty = type()
        if (isId("by")) {
            if (pendingCtx != null) noCtx()
            val (df, acc) = delegated(n, ty, isVar, NullL(), "\$get\$$n", "\$tset\$$n")
            pendingGlobal = VarS(df.name, false, null, df.init!!, line = acc[0].line)
            funs.addAll(acc); return true
        }
        if (isOp("=") && pendingCtx == null) return topBackedProperty(funs, n, ty, isVar, save)
        val ctx = pendingCtx ?: emptyList()
        var get: FunD? = null; var set: FunD? = null
        while (true) {
            val at = p
            skipNL()
            if (get == null && isId("get") && t[p + 1].k == K.OP && t[p + 1].s == "(") { get = getter("\$get\$$n", ty, emptyList(), null); continue }
            if (set == null && isVar && isId("set") && t[p + 1].k == K.OP && t[p + 1].s == "(") {
                val line = next().line; next()
                val pn = ident(); if (isOp(":")) { next(); type() }
                expectOp(")")
                val body = if (isOp("=")) { next(); skipNLOnly(); Block(listOf(ExprS(expr(), line = line))) } else block()
                set = FunD("\$tset\$$n", ctx + Param(pn, ty), TypeRef("Unit", emptyList(), false), body, null, line)
                continue
            }
            p = at; break
        }
        if (get == null || (isVar && set == null)) { p = save; return false }
        pendingCtx = null
        funs.add(FunD(get.name, ctx + get.params, get.ret, get.body, get.exprBody, get.line, isSuspend = get.isSuspend))
        set?.let { funs.add(it) }
        return true
    }

    /**
     * Top-level property with an initializer and accessors (`var x: T = v` + `get() = field` / `set(v) { field = v }` /
     * `private set`): a hidden global `$tbf$x` holds the backing field, the accessors become `$get$x` / `$tset$x`.
     * Without accessors the declaration is left to the plain global path.
     */
    private fun topBackedProperty(funs: MutableList<FunD>, n: String, ty: TypeRef?, isVar: Boolean, save: Int): Boolean {
        val line = next().line; skipNLOnly()
        val init = expr()
        var get: FunD? = null; var set: FunD? = null; var bare = false
        while (true) {
            val at = p
            skipNL()
            while (peek().k == K.ID && peek().s in VISIBILITIES && t[p + 1].k == K.ID && t[p + 1].s in setOf("get", "set")) p++
            if (get == null && isId("get") && t[p + 1].k == K.OP && t[p + 1].s == "(") { get = getter("\$get\$$n", ty, emptyList(), null); continue }
            if (set == null && isVar && isId("set") && t[p + 1].k == K.OP && t[p + 1].s == "(") {
                val sl = next().line; next()
                val pn = ident(); if (isOp(":")) { next(); type() }
                expectOp(")")
                val body = if (isOp("=")) { next(); skipNLOnly(); Block(listOf(ExprS(expr(), line = sl))) } else block()
                set = setter("\$tset\$$n", pn, ty, "\$get\$$n", body, sl)
                continue
            }
            // A bare `private set` (visibility only) keeps the default setter.
            if (set == null && isVar && isId("set") && !(t[p + 1].k == K.OP && t[p + 1].s == "(")) { next(); bare = true; continue }
            p = at; break
        }
        if (get == null && set == null && !bare) { p = save; return false }
        val bfn = "\$tbf\$$n"
        val sub = Subst(emptyMap(), rw = { x: E -> if (x is NameE && x.n == "field") NameE(bfn, line = x.line) else null },
            srw = { st: S -> if (st is AssignS && st.target is NameE && (st.target).n == "field") AssignS(NameE(bfn), st.op, sub0!!.e(st.value), line = st.line) else null })
        sub0 = sub
        funs.add(get?.let { sub.fn(it) } ?: FunD("\$get\$$n", emptyList(), ty, null, NameE(bfn, line = line), line))
        if (isVar) funs.add(set?.let { sub.fn(it) } ?: setter("\$tset\$$n", "v\$", ty, "\$get\$$n", Block(listOf(AssignS(NameE(bfn, line = line), "=", NameE("v\$", line = line), line = line))), line))
        pendingGlobal = VarS(bfn, true, ty, init, line = line)
        return true
    }

    /**
     * Collection literals `[a, b]` (parsed as `COLL_LIT(a, b)`) where the expected type is written in the source: a
     * typed `val`/`var`/property, a function's return type, or a parameter of a uniquely named top-level function.
     * Arrays -> `intArrayOf(...)` / `arrayOf<T>(...)`, lists -> `listOf` / `mutableListOf`, a class -> its companion
     * `operator fun of(...)`. Others stay and are reported by the backend.
     */
    private var seenCollLit = false
    private fun collLiterals(funs: MutableList<FunD>, classes: MutableList<ClassD>, globals: MutableList<VarS>) {
        if (!seenCollLit) return
        fun isLit(x: E?) = x is CallE && (x.callee as? NameE)?.n == COLL_LIT
        val prim = mapOf("IntArray" to "intArrayOf", "LongArray" to "longArrayOf", "DoubleArray" to "doubleArrayOf", "FloatArray" to "floatArrayOf",
            "ByteArray" to "byteArrayOf", "BooleanArray" to "booleanArrayOf", "CharArray" to "charArrayOf", "ShortArray" to "shortArrayOf",
            "UIntArray" to "uintArrayOf", "ULongArray" to "ulongArrayOf", "UByteArray" to "ubyteArrayOf", "UShortArray" to "ushortArrayOf")
        val classNames = classes.map { it.name }.toSet()
        lateinit var sub: Subst
        fun lit(t: TypeRef?, x: E): E {
            if (!isLit(x) || t == null) return sub.e(x)
            val c = x as CallE
            val el = t.args.singleOrNull()
            val items = c.args.map { lit(el, it) }
            fun call(n: String, ta: List<TypeRef>) = CallE(NameE(n, line = c.line), ta, items, null, line = c.line)
            return when {
                t.name in prim -> call(prim.getValue(t.name), emptyList())
                t.name == "Array" && el != null -> call("arrayOf", listOf(el))
                t.name in setOf("List", "Collection", "Iterable") && el != null -> call("listOf", listOf(el))
                t.name in setOf("MutableList", "ArrayList", "MutableCollection") && el != null -> call("mutableListOf", listOf(el))
                t.name in classNames && t.args.isEmpty() -> CallE(MemberE(NameE(t.name, line = c.line), "of", false, line = c.line), emptyList(), items, null, line = c.line)
                else -> CallE(c.callee, emptyList(), items, null, line = c.line)
            }
        }
        val top = funs.filter { it.recv == null }.groupBy { it.name }.filterValues { it.size == 1 }.mapValues { it.value[0] }
        var ret: TypeRef? = null
        sub = Subst(emptyMap(), rw = { x ->
            if (x is CallE && x.callee is NameE && (x.callee).n in top && x.args.any { isLit(it) || (it is NamedE && isLit(it.e)) }) {
                val f = top.getValue((x.callee).n)
                CallE(x.callee, x.typeArgs, x.args.mapIndexed { i, a ->
                    if (a is NamedE) NamedE(a.name, lit(f.params.firstOrNull { it.name == a.name && !it.vararg }?.type, a.e), line = a.line)
                    else lit(f.params.getOrNull(i)?.takeIf { !it.vararg }?.type, a)
                }, x.lambda?.let { sub.block(it) }, line = x.line)
            } else null
        }, srw = { st ->
            when {
                st is VarS && st.type != null && isLit(st.init) -> VarS(st.name, st.isVar, st.type, lit(st.type, st.init), line = st.line)
                st is RetS && isLit(st.e) -> RetS(lit(ret, st.e!!), line = st.line).like(st)
                else -> null
            }
        })
        // A parameter's declared type is the target of a literal default value (`xs: List<Int> = []`, `vararg xs: T = []`).
        fun param(q: Param) = if (isLit(q.default)) Param(q.name, q.type, lit(q.type, q.default!!), q.vararg, q.ctx) else q
        fun fn(f: FunD): FunD { val sr = ret; ret = f.ret; try {
            val g = sub.fn(f)
            return FunD(g.name, g.params.map { param(it) }, g.ret, g.body, f.exprBody?.let { lit(f.ret, it) }, g.line, g.typeParams, f.recv, isSuspend = g.isSuspend)
        } finally { ret = sr } }
        for (i in funs.indices) funs[i] = fn(funs[i])
        for (i in classes.indices) { val c = classes[i]
            val fm = c.fields.associateWith { fd -> if (isLit(fd.init) && fd.type != null) FieldD(fd.name, fd.type, fd.isVar, lit(fd.type, fd.init!!), fd.lateinit, fd.modifier) else fd }
            classes[i] = ClassD(c.name, c.fields.map { fm.getValue(it) }, c.supers, c.methods.map { fn(it) }, c.line, c.ctorParams.map { param(it) },
                c.inits.map { if (it is FieldD) fm[it] ?: it else it }, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs) }
        for (i in globals.indices) { val g = globals[i]; if (g.type != null && isLit(g.init)) globals[i] = VarS(g.name, g.isVar, g.type, lit(g.type, g.init), line = g.line) }
    }

    /** Top-level `fun interface` declarations by name. */
    private val funIfaces = LinkedHashMap<String, InterfaceD>()
    /** The single abstract method of each fun interface (possibly inherited, with super type arguments substituted). */
    private val samMethods = HashMap<String, FunD>()

    /**
     * `fun interface I { fun m(a: A): R }`: a class `I$Sam(f$: (A) -> R) : I` whose `m` calls `f$`.
     * `I { ... }` / `I(f)` construct it; a lambda passed where a parameter of a top-level function, constructor or
     * (uniquely named) method has type `I` is wrapped the same way (SAM conversion).
     */
    /** The function type a SAM method takes: an extension method (`fun Int.accept(s: String)`, lowered with the
     *  receiver first) takes `Int.(String) -> R`; a suspend one a suspend function type. */
    private fun samFnName(m: FunD) = (if (m.recv != null) "\$FnR" else "\$Fn") + (if (m.isSuspend) "S" else "")

    private fun samLower(funs: MutableList<FunD>, classes: MutableList<ClassD>, ifaces: MutableList<InterfaceD>, globals: MutableList<VarS>) {
        if (funIfaces.isEmpty()) return
        for ((n, d) in funIfaces) {
            // The single abstract method may be inherited from (non-generic) super-interfaces; a default in the
            // interface or any super-interface implements a method.
            val supers = ifaceSupers[n].orEmpty()
            val superDs = supers.map { sn -> ifaces.firstOrNull { it.name == sn } ?: funIfaces[sn] ?: fnSuperDecl(sn, ifaceSuperRefs[n]?.get(sn)?.size, d.line)
                ?: fail("fun interfaces with super-interfaces are not supported", Tok(K.ID, n, d.line)) }
            // A generic super-interface (`fun interface C : G<Char>`) contributes its methods with the type arguments substituted.
            val superMs = superDs.flatMap { sd ->
                if (sd.typeParams.isEmpty()) sd.methods else {
                    val args = ifaceSuperRefs[n]?.get(sd.name)
                    if (args == null || args.size != sd.typeParams.size || sd.name in genericIfaceTps) fail("fun interfaces with generic super-interfaces are not supported", Tok(K.ID, n, d.line))
                    val sub = Subst(sd.typeParams.zip(args).toMap())
                    sd.methods.map { m -> FunD(m.name, m.params.map { Param(it.name, sub.ty(it.type)) }, m.ret?.let { sub.ty(it) }, null, null, m.line, m.typeParams, m.recv?.let { sub.ty(it) }, isSuspend = m.isSuspend) }
                }
            }
            val defs = (listOf(n) + supers).flatMap { ifaceDefaults[it].orEmpty().map { m -> m.name } }.toSet()
            val abs = (d.methods + superMs).filter { it.name !in defs }.distinctBy { it.name }
            val m = abs.singleOrNull() ?: fail("a fun interface needs exactly one abstract method", Tok(K.ID, n, d.line))
            samMethods[n] = m
            if (m.typeParams.isNotEmpty() || m.name.startsWith("\$")) fail("this fun interface method is not supported", Tok(K.ID, n, d.line))
            val ret = m.ret ?: TypeRef("Unit", emptyList(), false)
            val fnT = TypeRef(samFnName(m), m.params.map { it.type } + ret, false)
            val body = CallE(NameE("f\$", line = d.line), emptyList(), m.params.map { NameE(it.name, line = d.line) }, null, line = d.line)
            val tas = d.typeParams.map { TypeRef(it, emptyList(), false) }
            classes.add(ClassD("$n\$Sam", listOf(FieldD("f\$", fnT, false)), listOf(n), listOf(FunD(m.name, m.params, ret, null, body, d.line, isSuspend = m.isSuspend)), d.line,
                typeParams = d.typeParams, superTypeArgs = if (tas.isEmpty()) emptyMap() else mapOf(n to tas)))
        }
        // Parameter types of callables by name (methods only when the name is declared once).
        val sigs = HashMap<String, List<TypeRef>>()
        val counts = HashMap<String, Int>()
        /** Type parameters of each constructor's class, and of each function with those of the class or interface declaring it. */
        val ownerTps = HashMap<String, List<String>>()
        for (f in funs) if (f.recv == null) { sigs[f.name] = f.params.map { it.type }; counts[f.name] = (counts[f.name] ?: 0) + 1; ownerTps[f.name] = f.typeParams }
        for (c in classes) { sigs[c.name] = c.ctorParams.map { it.type }; counts[c.name] = (counts[c.name] ?: 0) + 1; ownerTps[c.name] = c.typeParams
            for (f in c.methods) { sigs[f.name] = f.params.map { it.type }; counts[f.name] = (counts[f.name] ?: 0) + 1; ownerTps[f.name] = c.typeParams + f.typeParams } }
        for (d in ifaces) for (f in d.methods) { sigs[f.name] = f.params.map { it.type }; counts[f.name] = (counts[f.name] ?: 0) + 1; ownerTps[f.name] = d.typeParams + f.typeParams }
        val topByName = funs.filter { it.recv == null && counts[it.name] == 1 }.associateBy { it.name }
        val samOverloads = HashMap<String, String>()
        fun mentions(t: TypeRef, tps: List<String>): Boolean = t.name in tps || t.args.any { mentions(it, tps) }
        /** `I<A, B>` -> the function type of its abstract method with the interface's type arguments substituted. */
        fun samFnType(t: TypeRef): TypeRef {
            val d = funIfaces.getValue(t.name)
            val m = samMethods.getValue(t.name)
            val sub = Subst(d.typeParams.zip(t.args).toMap())
            return TypeRef(samFnName(m), m.params.map { sub.ty(it.type) } + sub.ty(m.ret ?: TypeRef("Unit", emptyList(), false)), t.nullable)
        }
        // A generic fun interface needs its type arguments from the context (`I<String> { }` or the parameter type).
        fun sam(t: TypeRef?) = t != null && t.name in funIfaces && t.args.size == funIfaces[t.name]!!.typeParams.size
        /**
         * The interface and type arguments of a SAM constructor call `I<A> { }`, also through a typealias
         * (`typealias TA<K> = I<Int, K>`) or with the type arguments read from the lambda's parameter types (`G { a: Char -> }`).
         */
        fun samCtor(cn: String, tas: List<TypeRef>, lam: Block?): Pair<String, List<TypeRef>>? {
            val t = aliases[cn]?.takeIf { tas.isEmpty() } ?: genericAliases[cn]?.takeIf { it.first.size == tas.size }?.let { (tps, rhs) -> Subst(tps.zip(tas).toMap()).ty(rhs) }
                ?: TypeRef(cn, tas, false)
            val d = funIfaces[t.name] ?: return null
            if (t.args.size == d.typeParams.size) return t.name to t.args
            if (t.args.isNotEmpty() || lam == null) return null
            val got = HashMap<String, TypeRef>()
            samMethods.getValue(t.name).params.forEachIndexed { i, q ->
                val lt = lam.paramTypes.getOrNull(i)
                if (lt != null && q.type.name in d.typeParams && q.type.args.isEmpty() && !q.type.nullable) got[q.type.name] = lt
            }
            return if (d.typeParams.all { it in got }) t.name to d.typeParams.map { got.getValue(it) } else null
        }
        var sb: Subst? = null
        fun wrap(i: String, x: E, line: Int, tas: List<TypeRef> = emptyList()) = CallE(NameE("$i\$Sam", line = line), tas, listOf(x), null, line = line)
        sb = Subst(emptyMap(), rw = rw@{ x ->
            // `::I` for a non-generic fun interface: `(fnType) -> I`, a lambda wrapping its argument.
            if (x is UnE && x.op == UnOp.REF && x.e is NullL && funIfaces[x.ref!!]?.typeParams?.isEmpty() == true) {
                val i = x.ref
                return@rw LambdaE(Block(listOf(ExprS(wrap(i, NameE("f\$sam", line = x.line), x.line), line = x.line)),
                    listOf("f\$sam"), listOf(samFnType(TypeRef(i, emptyList(), false)))), line = x.line)
            }
            if (x !is CallE) return@rw null
            val s = sb!!
            val callee = x.callee
            val cn = (callee as? NameE)?.n ?: (callee as? MemberE)?.n ?: return@rw null
            val args = x.args.map { s.e(it) }
            val lam = x.lambda?.let { s.block(it) }
            if (callee is NameE) samCtor(cn, x.typeArgs, lam)?.let { (i, tas) ->
                val a = if (lam != null && args.isEmpty()) LambdaE(lam, line = x.line) else args.singleOrNull() ?: return@rw null
                return@rw wrap(i, a, x.line, tas)
            }
            val ps = sigs[cn] ?: return@rw null
            if (counts[cn] != 1 || args.any { it is NamedE }) return@rw null
            if (ps.indices.none { sam(ps[it]) }) return@rw null
            // A generic function whose fun-interface parameter uses its own type parameters (`f: I<T, R>`): calls
            // passing lambdas there go through an overload taking function types, so the existing inference applies.
            val gf = if (callee is NameE) topByName[cn]?.takeIf { it.typeParams.isNotEmpty() } else null
            if (gf != null) {
                val tpSam = ps.indices.filter { sam(ps[it]) && ps[it].args.any { a -> mentions(a, gf.typeParams) } }
                val all = args + listOfNotNull(lam?.let { LambdaE(it, line = x.line) })
                if (tpSam.isNotEmpty() && all.size == ps.size && tpSam.all { all[it] is LambdaE } && gf.params.none { it.default != null || it.vararg }) {
                    val on = samOverloads.getOrPut(cn) {
                        val name = "$cn\$sam"
                        val fps = gf.params.mapIndexed { i, q -> if (i in tpSam) Param(q.name, samFnType(q.type), null) else q }
                        val cargs = gf.params.mapIndexed { i, q -> if (i in tpSam) wrap(q.type.name, NameE(q.name, line = gf.line), gf.line, q.type.args) else NameE(q.name, line = gf.line) }
                        val call = CallE(NameE(cn, line = gf.line), gf.typeParams.map { TypeRef(it, emptyList(), false) }, cargs, null, line = gf.line)
                        funs.add(FunD(name, fps, gf.ret, null, call, gf.line, gf.typeParams, isSuspend = gf.isSuspend))
                        name
                    }
                    return@rw CallE(NameE(on, line = callee.line), x.typeArgs, args, lam, line = x.line)
                }
            }
            // A parameter typed by type parameters (`fun with(b: Consumer<T>)`, `class H<P>(s: Sink<P>)`, `fun <S> f(p: Fold<S>)`) is
            // only known per receiver or call: substituted from explicit constructor type arguments, else the backend
            // types and wraps the lambda (NativeBackend.samSig).
            val tps = ownerTps[cn].orEmpty()
            val ctorSub = if (callee is NameE && tps.isNotEmpty() && x.typeArgs.size == tps.size) Subst(tps.zip(x.typeArgs).toMap()) else null
            val pts = ps.map { ctorSub?.ty(it) ?: it }
            fun samAt(i: Int) = pts.getOrNull(i).let { pt -> sam(pt) && !mentions(pt!!, tps) }
            val na = args.mapIndexed { i, a -> if (a is LambdaE && samAt(i)) wrap(pts[i].name, a, x.line, pts[i].args) else a }
            val (na2, lam2) = if (lam != null && samAt(na.size)) (na + wrap(pts[na.size].name, LambdaE(lam, line = x.line), x.line, pts[na.size].args)) to null else na to lam
            CallE(if (callee is MemberE) MemberE(s.e(callee.recv), callee.n, callee.safe, line = callee.line) else callee, x.typeArgs, na2, lam2).also { it.line = x.line; it.infix = x.infix }
        })
        val s = sb
        fun fn(f: FunD) = s.fn(f).let { g -> FunD(g.name, g.params, g.ret, g.body, g.exprBody, g.line, f.typeParams, f.recv, isSuspend = g.isSuspend) }
        for (i in funs.indices) funs[i] = fn(funs[i])
        for (i in classes.indices) { val c = classes[i]
            classes[i] = ClassD(c.name, c.fields.map { s.field(it) }, c.supers, c.methods.map { fn(it) }, c.line, c.ctorParams.map { Param(it.name, it.type, it.default?.let { d -> s.e(d) }, it.vararg, it.ctx) },
                c.inits.map { if (it is FieldD) s.field(it) else s.block(it as Block) }, c.superArgs?.map { s.e(it) }, c.typeParams, c.enumEntries?.map { (n, a) -> n to a.map { s.e(it) } }, c.isValue, c.superTypeArgs) }
        for (i in globals.indices) { val g = globals[i]; globals[i] = VarS(g.name, g.isVar, g.type, s.e(g.init), line = g.line) }
    }

    /** (class, name) of private members of classes. */
    private val privateMembers = HashSet<Pair<String, String>>()

    /**
     * Semantics this compiler does not model, rejected instead of miscompiled:
     * - a private member of a superclass with the same name as an interface member of the subclass (Kotlin keeps
     *   them apart; here they would share one slot);
     * - a property initialized to a default value (0, false, null) after an `init` block or initializer that calls a
     *   function (Kotlin does not re-store default values, so a value set by that call survives);
     * (Also: `++`/`--` on a `Short` variable is marked to wrap at 16 bits, since Short is stored as Int.)
     */
    private fun rejectUnmodeled(funs: MutableList<FunD>, classes: MutableList<ClassD>, ifaces: List<InterfaceD>) {
        // Using an enum entry initializes the enum class and its companion in Kotlin; here companion init blocks
        // run only when the companion itself is used.
        for (e in enumClasses) { val co = companionOf[e]?.first ?: continue
            if (classes.any { it.name == co && it.inits.any { i -> i is Block } }) fail("init blocks in companions of enum classes are not supported") }
        val byName = classes.associateBy { it.name }
        val ifByName = ifaces.associateBy { it.name }
        for (c in classes) {
            val anc = generateSequence(c.superClass?.let { byName[it] }) { a -> a.superClass?.let { byName[it] } }.toList()
            val ifNames = c.supers.mapNotNull { ifByName[it] }.flatMap { d -> d.methods.map { it.name.removePrefix("\$prop\$") } }.toSet()
            for (a in anc) for ((pc, n) in privateMembers) if (pc == a.name && n in ifNames) fail("private member '$n' of ${a.name} and an interface member of ${c.name} with the same name are not supported")
            // Methods of the class called (unqualified or on `this`) by initializers so far, and the names they assign.
            val methods = c.methods.associateBy { it.name }
            val writes = HashSet<String>()
            fun scan(x: Any?) {
                val s = Subst(emptyMap(), rw = { e ->
                    if (e is CallE) { val n = (e.callee as? NameE)?.n ?: (e.callee as? MemberE)?.takeIf { (it.recv as? NameE)?.n == "this" }?.n
                        n?.let { methods[it] }?.let { assignedNames(it, writes) } }
                    null })
                when (x) { is E -> s.e(x); is Block -> s.block(x) }
            }
            for (i in c.inits) {
                if (i is FieldD) {
                    val z = i.init
                    if (i.name in writes && !i.lateinit && (z is NullL || z is BoolL && !z.v || z is IntL && z.v == 0L || z is DblL && z.v == 0.0))
                        fail("property '${i.name}' initialized to a default value after an initializer that sets it is not supported")
                    scan(z)
                } else scan(i)
            }
        }
        fun shortsFix(f: FunD): FunD {
            val shorts = HashSet<String>()
            Subst(emptyMap(), srw = { s ->
                if (s is VarS && s.isVar && (s.type?.name == "Short" || (s.init is MemberE && (s.init.recv as? NameE)?.n == "Short") ||
                        (s.init is CallE && (s.init.callee as? MemberE)?.n == "toShort"))) shorts.add(s.name)
                null
            }).fn(f)
            if (shorts.isEmpty()) return f
            // `s++` / `--s` on a Short: the op gets the suffix "s16", so the backend wraps the new value at 16 bits.
            val g = Subst(emptyMap(), rw = { e -> if (e is PostIncE && (e.target as? NameE)?.n in shorts && !e.op.endsWith("s16")) PostIncE(e.target, e.op + "s16", line = e.line) else null },
                srw = { s -> if (s is IncS && (s.target as? NameE)?.n in shorts && !s.op.endsWith("s16")) IncS(s.target, s.op + "s16", line = s.line) else null }).fn(f)
            return FunD(g.name, g.params, g.ret, g.body, g.exprBody, g.line, f.typeParams, f.recv, isSuspend = g.isSuspend)
        }
        for (i in funs.indices) funs[i] = shortsFix(funs[i])
        for (i in classes.indices) { val c = classes[i]; val ms = c.methods.map { shortsFix(it) }
            if (ms.zip(c.methods).any { (a, b) -> a !== b }) classes[i] = ClassD(c.name, c.fields, c.supers, ms, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs) }
    }

    /** Names of member properties with context parameters (accessed through `$cget$x` / `$cset$x` methods). */
    private val ctxProps = HashSet<String>()

    /**
     * Member property with context parameters, `context(c: C) var x: T get() ... set(v) ...` (no backing field):
     * the getter method `$cget$x(c)`, the setter `$cset$x(c, v)`; abstract in interfaces / abstract classes.
     * Reads `r.x` and assignments `r.x = v` are rewritten to these calls by [rewriteCtxProps].
     */
    private fun ctxMemberProp(ms: MutableList<FunD>, abstractOk: Boolean) {
        val line = peek().line
        val isVar = next().s == "var"
        if (isOp("<")) fail("generic properties with context parameters are not supported")
        val n = ident()
        if (!isOp(":")) fail("properties with context parameters need an explicit type")
        next(); val ty = type()
        val ctx = takeCtx()
        var get: FunD? = null; var set: FunD? = null
        while (true) {
            val at = p
            skipNL()
            if (get == null && isId("get") && t[p + 1].k == K.OP && t[p + 1].s == "(") { get = getter("\$cget\$$n", ty, emptyList(), null); continue }
            if (set == null && isVar && isId("set") && t[p + 1].k == K.OP && t[p + 1].s == "(") {
                val sl = next().line; next()
                val pn = ident(); if (isOp(":")) { next(); type() }
                expectOp(")")
                val body = if (isOp("=")) { next(); skipNLOnly(); Block(listOf(ExprS(expr(), line = sl))) } else block()
                set = FunD("\$cset\$$n", ctx + Param(pn, ty), TypeRef("Unit", emptyList(), false), body, null, sl)
                continue
            }
            p = at; break
        }
        if (get == null && set == null) {
            if (!abstractOk) fail("properties with context parameters need a getter")
            ms.add(FunD("\$cget\$$n", ctx, ty, null, null, line))
            if (isVar) ms.add(FunD("\$cset\$$n", ctx + Param("v\$", ty), TypeRef("Unit", emptyList(), false), null, null, line))
        } else {
            if (get == null || (isVar && set == null)) fail("properties with context parameters need both accessors")
            ms.add(FunD(get.name, ctx + get.params, get.ret, get.body, get.exprBody, get.line, isSuspend = get.isSuspend))
            set?.let { ms.add(it) }
        }
        ctxProps.add(n)
    }

    /** `r.x` -> `r.$cget$x()`, `r.x = v` -> `r.$cset$x(v)` (and unqualified `x` inside classes) for [ctxProps]. */
    private fun rewriteCtxProps(funs: MutableList<FunD>, classes: MutableList<ClassD>, ifaces: MutableList<InterfaceD>, globals: MutableList<VarS>) {
        if (ctxProps.isEmpty()) return
        for (c in classes) if (c.fields.any { it.name in ctxProps } || c.ctorParams.any { it.name in ctxProps }) fail("a property '${c.fields.first { it.name in ctxProps }.name}' with and without context parameters is not supported")
        fun get(r: E?, n: String, l: Int): E = CallE((if (r == null) NameE("\$cget\$$n") else MemberE(r, "\$cget\$$n", false)).also { it.line = l }, emptyList(), emptyList(), null, line = l)
        lateinit var sb: Subst
        sb = Subst(emptyMap(), rw = { x ->
            when {
                x is CallE && x.callee is MemberE && x.callee.n in ctxProps -> fail("calling a property with context parameters is not supported")
                x is MemberE && x.n in ctxProps -> { if (x.safe) fail("safe access to a property with context parameters is not supported"); get(sb.e(x.recv), x.n, x.line) }
                x is NameE && x.n in ctxProps -> get(null, x.n, x.line)
                x is PostIncE && ((x.target is MemberE && x.target.n in ctxProps) || (x.target is NameE && x.target.n in ctxProps)) -> fail("++/-- on a property with context parameters is not supported")
                else -> null
            }
        }, srw = { s ->
            val tg = (s as? AssignS)?.target
            val n = when (tg) { is MemberE -> tg.n; is NameE -> tg.n; else -> null }
            if (s !is AssignS || n == null || n !in ctxProps) null
            else {
                if (tg is MemberE && tg.safe) fail("safe assignment to a property with context parameters is not supported")
                val r = (tg as? MemberE)?.recv
                if (s.op != "=" && r != null && r !is NameE) fail("compound assignment to a context property needs a simple receiver")
                val rr = r?.let { sb.e(it) }
                val v = if (s.op == "=") sb.e(s.value) else BinE(BinOp.of(s.op.dropLast(1)), get(rr, n, s.line), sb.e(s.value), line = s.line)
                val callee = (if (rr == null) NameE("\$cset\$$n") else MemberE(rr, "\$cset\$$n", false)).also { it.line = s.line }
                ExprS(CallE(callee, emptyList(), listOf(v), null, line = s.line), line = s.line)
            }
        })
        fun fn(f: FunD) = sb.fn(f).let { g -> FunD(g.name, g.params, g.ret, g.body, g.exprBody, g.line, f.typeParams, f.recv, isSuspend = g.isSuspend) }
        for (i in funs.indices) funs[i] = fn(funs[i])
        for (i in classes.indices) { val c = classes[i]
            classes[i] = ClassD(c.name, c.fields.map { sb.field(it) }, c.supers, c.methods.map { fn(it) }, c.line, c.ctorParams.map { Param(it.name, it.type, it.default?.let { d -> sb.e(d) }, it.vararg, it.ctx) },
                c.inits.map { if (it is FieldD) sb.field(it) else sb.block(it as Block) }, c.superArgs?.map { sb.e(it) }, c.typeParams, c.enumEntries?.map { (n, a) -> n to a.map { sb.e(it) } }, c.isValue, c.superTypeArgs) }
        for (i in ifaces.indices) { val d = ifaces[i]; ifaces[i] = InterfaceD(d.name, d.methods.map { fn(it) }, d.line, d.typeParams, d.supers) }
        for (i in globals.indices) { val g = globals[i]; globals[i] = VarS(g.name, g.isVar, g.type, sb.e(g.init), line = g.line) }
    }

    /**
     * Extension property `val <T> Recv.name: Type get() = ...` / `var Recv.name: Type get() ... set(v) ...`: the getter is an
     * extension function `$prop$name`, the setter (for `var`) an extension function `$set$name(v)`.
     */
    private fun extProperty(): List<FunD> {
        val ctx = takeCtx()
        return extProperty0().map { g -> FunD(g.name, ctx + g.params, g.ret, g.body, g.exprBody, g.line, g.typeParams, g.recv, isSuspend = g.isSuspend) }
    }

    /** The receiver type [name] of an extension, parsed together with the extension's name; it may be an alias. */
    private fun receiverNamed(name: String): TypeRef = aliases[name] ?: TypeRef(name, emptyList(), false)

    private fun extProperty0(abstractOk: Boolean = false): List<FunD> {
        val isVar = next().s == "var"
        val tps = typeParams()
        val rt = type()
        val (recv, name) = if (isOp("?.")) { next(); TypeRef(rt.name, rt.args, true) to ident() } else if (isOp(".")) { next(); rt to ident() }
            else if (rt.args.isEmpty() && rt.name.contains('.')) receiverNamed(rt.name.substringBeforeLast('.')) to rt.name.substringAfterLast('.')
            else fail("expected extension property")
        val ty = if (isOp(":")) { next(); type() } else null
        return extAccessors(name, ty, tps, recv, isVar, abstractOk)
    }

    /**
     * Getter and (for `var`) setter of an extension property, in either order, each optionally with a visibility or `inline`
     * modifier. Without accessors and [abstractOk] (an interface or `abstract` member) they are abstract.
     */
    private fun extAccessors(name: String, ty: TypeRef?, tps: List<String>, recv: TypeRef, isVar: Boolean, abstractOk: Boolean = false): List<FunD> {
        if (isId("by")) {
            // One delegate for all receivers (left in [extDeleg] for the caller to store); `thisRef` is the receiver.
            if (ty == null && isVar) fail("delegated extension var properties need an explicit type")
            val (df, acc) = delegated(name, ty, isVar, NameE("this"), "\$prop\$$name", "\$set\$$name", "\$dg\$${recv.name.replace('.', '_')}\$$name", NullL())
            extDeleg = df
            return acc.map { FunD(it.name, it.params, it.ret, it.body, it.exprBody, it.line, tps, recv, isSuspend = it.isSuspend) }
        }
        var get: FunD? = null; var set: FunD? = null
        while (true) {
            val at = p
            skipNL()
            while (peek().k == K.ID && peek().s in setOf("private", "protected", "internal", "public", "inline") && t[p + 1].k == K.ID && t[p + 1].s in setOf("get", "set")) p++
            if (get == null && isId("get") && t[p + 1].k == K.OP && t[p + 1].s == "(") { get = getter("\$prop\$$name", ty, tps, recv)?.let { labelThis(it, name) }; continue }
            if (set == null && isVar && isId("set") && t[p + 1].k == K.OP && t[p + 1].s == "(") {
                val line = next().line; next()
                val pn = ident(); if (isOp(":")) { next(); type() }
                expectOp(")")
                val body = if (isOp("=")) { next(); skipNLOnly(); Block(listOf(ExprS(expr(), line = line))) } else block()
                set = FunD("\$set\$$name", listOf(Param(pn, ty ?: fail("extension properties with a setter need an explicit type"))), TypeRef("Unit", emptyList(), false), body, null, line, tps, recv)
                continue
            }
            p = at; break
        }
        if (get == null && set == null && abstractOk) {
            val line = peek().line
            val pt = ty ?: fail("abstract extension properties need a type")
            return listOfNotNull(FunD("\$prop\$$name", emptyList(), pt, null, null, line, tps, recv),
                if (isVar) FunD("\$set\$$name", listOf(Param("v", pt)), TypeRef("Unit", emptyList(), false), null, null, line, tps, recv) else null)
        }
        if (get == null) fail("extension properties need a getter")
        if (isVar && set == null) fail("extension var properties need a setter")
        return listOfNotNull(get, set)
    }

    /** The delegate of the delegated extension property just parsed: a global at top level, a field in a class. */
    private var extDeleg: FieldD? = null

    /** Member extension `fun R.f(...)`: method `mext$f($this_ext: R, ...)`; `this` is the extension receiver. */
    private fun memberExt(f: FunD): FunD {
        if (curClass == null && curObject == null && curIface == null) fail("member extension functions are only supported in classes, objects and interfaces")
        return asMemberExt(f)
    }

    private fun asMemberExt(f: FunD): FunD {
        val recv = f.recv!!
        val sub = Subst(emptyMap(), rw = { x -> if (x is NameE && (x.n == "this" || x.n == "this@${f.name}")) NameE("\$this_ext", line = x.line) else null })
        return FunD("mext\$${f.name}", listOf(Param("\$this_ext", recv)) + f.params, f.ret, f.body?.let { sub.block(it) },
            f.exprBody?.let { sub.e(it) }, f.line, f.typeParams, recv, isSuspend = f.isSuspend)
    }

    private fun resolveExtensions(funs: MutableList<FunD>, classes: MutableList<ClassD>, library: Boolean) {
        // A member wins over an extension it can be called instead of; one that takes other arguments is an overload.
        val members = classes.associate { it.name to it.methods }
        fun arity(f: FunD) = f.params.count { it.default == null && !it.vararg }..(if (f.params.any { it.vararg }) Int.MAX_VALUE else f.params.size)
        fun apart(member: TypeRef, ext: TypeRef) = member.name != ext.name && (member.name in FINAL_TYPES || ext.name in FINAL_TYPES && member.name in members)
        // `this::contains` with a member `contains(x: Int)` and an extension `contains(vararg xs: Int)` is the member.
        fun hidden(cls: String, f: FunD) = members.getValue(cls).any { m ->
            m.name == f.name && maxOf(arity(m).first, arity(f).first) <= minOf(arity(m).last, arity(f).last) && (f.params.any { it.vararg } || m.params.zip(f.params).none { (a, b) -> apart(a.type, b.type) })
        }
        // `fun <T> Box<T>.boxed(): Box<Box<T>>`: as a member, every instance of the class would need a bigger one, without end.
        fun mentions(t: TypeRef, tps: List<String>): Boolean = t.name in tps || t.args.any { mentions(it, tps) }
        fun nests(t: TypeRef, cls: String, tps: List<String>): Boolean = t.name == cls && t.args.any { a -> a.args.any { mentions(it, tps) } } || t.args.any { nests(it, cls, tps) }
        for (f in funs.filter { it.recv != null }) {
            val recv = f.recv!!
            funs.remove(f)
            val ci = classes.indexOfFirst { it.name == recv.name }
            val cd = if (ci >= 0) classes[ci] else null
            // The operators of `Flow` are many: as functions, only those a program calls are compiled.
            val asMethod: FunD? = when {
                // A member hides an extension on T for ordinary calls, but cannot
                // handle a nullable receiver after a parenthesized safe call.
                cd == null || recv.nullable && hidden(cd.name, f) || library && cd.name == "Flow" || f.ret?.let { nests(it, cd.name, recv.args.map { a -> a.name }) } == true -> null
                cd.typeParams.isEmpty() && recv.args.isEmpty() -> FunD(f.name, f.params, f.ret, f.body, f.exprBody, f.line, f.typeParams, isSuspend = f.isSuspend)
                cd.typeParams.size == recv.args.size && recv.args.all { it.name in f.typeParams && it.args.isEmpty() } && recv.args.map { it.name }.toSet().size == recv.args.size -> {
                    val m = recv.args.mapIndexed { i, a -> a.name to TypeRef(cd.typeParams[i], emptyList(), false) }.toMap()
                    Subst(m).fn(FunD(f.name, f.params, f.ret, f.body, f.exprBody, f.line, f.typeParams.filter { it !in m }, isSuspend = f.isSuspend))
                }
                else -> null
            }
            if (cd != null && asMethod != null) {
                // Two generic extensions may differ only in the bounds of their type parameters, which are not modeled: the first one stands.
                fun types(m: FunD) = m.params.map { it.type.toString() }
                if (!hidden(cd.name, f) && cd.methods.none { it.name == f.name && types(it) == types(asMethod) }) classes[ci] = ClassD(cd.name, cd.fields, cd.supers, cd.methods + asMethod, cd.line, cd.ctorParams,
                    cd.inits, cd.superArgs, cd.typeParams, cd.enumEntries, cd.isValue, cd.superTypeArgs)
                continue
            }
            funs.add(FunD("ext$" + recv.name.replace('.', '_').replace("$", "") + (if (recv.name.startsWith("\$Fn")) "${recv.args.size}" else "") + "$" + f.name, listOf(Param("this", recv)) + f.params, f.ret, f.body, f.exprBody, f.line, f.typeParams, isSuspend = f.isSuspend))
        }
    }

    /** [library]: the compiler's own library source, whose `equals(o: HashSet<T>)` is what `==` calls. */
    fun program(visibility: MutableMap<String, MutableList<Boolean>>? = null, library: Boolean = false): Program {
        var publicDecl = true
        val globals = ArrayList<VarS>(); val funs = ArrayList<FunD>(); val classes = ArrayList<ClassD>(); val ifaces = ArrayList<InterfaceD>()
        collectAliases()
        while (true) {
            skipNL()
            val visible = publicDecl
            publicDecl = true
            val tk = peek()
            when {
                tk.k == K.EOF -> break
                tk.k == K.OP && tk.s == "@" -> { skipLine(); publicDecl = visible }
                tk.k == K.ID && tk.s == "typealias" && t[p + 1].k == K.ID && t[p + 2].k == K.OP && t[p + 2].s == "=" -> { p += 3; type() }
                tk.k == K.ID && tk.s == "typealias" && t[p + 1].k == K.ID && t[p + 1].s in genericAliases -> { p += 2; typeParams(); expectOp("="); type() }
                tk.k == K.ID && tk.s == "typealias" -> fail("generic type aliases are not supported", tk)
                // Annotation declarations have no runtime effect here.
                tk.k == K.ID && tk.s == "annotation" && t[p + 1].k == K.ID && t[p + 1].s == "class" -> { p++; classDecl() }
                tk.k == K.ID && (tk.s == "import" || tk.s == "package") -> skipLine()
                tk.k == K.ID && (tk.s == "value" || tk.s == "inline") && t[p + 1].k == K.ID && t[p + 1].s == "class" -> {
                    p++
                    val c = byOwnProperty(classDecl())
                    // Multi-field value class (`+FullValueClasses`): no identity, structural equals/hashCode/toString,
                    // so it is compiled like a data class (boxed; the flattened representation is an optimization).
                    valueDecls.add(c)
                    if (c.fields.size >= 2 && c.ctorParams.size == c.fields.size && c.fields.none { it.isVar } && c.superClass == null) { classes.add(dataClass(c)); continue }
                    if (c.fields.size != 1 || c.ctorParams.size != 1) fail("a value class needs exactly one property", tk)
                    // hashCode of a value class is its property's hashCode.
                    // A type parameter counts by its declared bound (`value class Z<T: Int>(val x: T)`).
                    val ft0 = c.fields[0].type
                    val ft = if (ft0 != null && ft0.name in c.typeParams && !ft0.nullable) TypeParamBounds.bounds["${c.line}:${ft0.name}"] else ft0
                    val hashable = ft?.let { it.name in setOf("Int", "Long", "Short", "Byte", "Char", "Boolean", "String", "Double", "Float", "UInt", "ULong") && !it.nullable } == true
                    val ms = if (!hashable || c.methods.any { it.name == "hashCode" && it.params.isEmpty() }) c.methods else c.methods + FunD("hashCode", emptyList(), TypeRef("Int", emptyList(), false), null,
                        CallE(MemberE(NameE(c.fields[0].name, line = c.line), "hashCode", false, line = c.line), emptyList(), emptyList(), null, line = c.line), c.line)
                    classes.add(ClassD(c.name, c.fields, c.supers, ms, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, null, true, c.superTypeArgs))
                }
                tk.k == K.ID && tk.s == "data" && t[p + 1].k == K.ID && t[p + 1].s == "class" -> { p++; classes.add(dataClass(classDecl())) }
                tk.k == K.ID && tk.s in setOf("private", "internal", "public", "inline", "data", "operator", "infix", "tailrec", "const", "open", "final", "abstract", "sealed", "suspend") -> {
                    if (tk.s == "const" && isIdTok(t[p + 1], "val") && t[p + 2].k == K.ID)
                        ConstFields.names.add(t[p + 2].s)
                    publicDecl = visible && tk.s != "private" && tk.s != "internal"
                    p++
                }
                tk.k == K.ID && tk.s == "lateinit" && t[p + 1].k == K.ID && t[p + 1].s == "var" -> globals.add(topLateinit(funs))
                tk.k == K.ID && (tk.s == "val" || tk.s == "var") && topProperty(funs) -> { pendingGlobal?.let { globals.add(it) }; pendingGlobal = null }
                tk.k == K.ID && (tk.s == "val" || tk.s == "var") && (t[p + 1].k == K.OP && (t[p + 1].s == "<" || t[p + 1].s == "(") ||
                    t[p + 1].k == K.ID && t[p + 2].k == K.OP && (t[p + 2].s == "." || t[p + 2].s == "<")) -> {
                    val line = tk.line
                    funs.addAll(extProperty())
                    extDeleg?.let { globals.add(VarS(it.name, false, null, it.init!!, line = line)) }; extDeleg = null
                }
                tk.k == K.ID && (tk.s == "val" || tk.s == "var") -> { noCtx(); globals.add(stmt() as VarS); if (pendingStmts.isNotEmpty()) fail("top-level destructuring declarations are not supported", tk) }
                tk.k == K.ID && tk.s == "fun" && t[p + 1].k == K.ID && t[p + 1].s == "interface" -> { p++; ifaces.add(interfaceDecl().also { funIfaces[it.name] = it }) }
                // `external fun f(x: Int): Int` (no body): a C function of the same name (FFI, see Externs).
                tk.k == K.ID && tk.s == "external" && t[p + 1].k == K.ID && t[p + 1].s == "fun" -> {
                    p++; val f = function()
                    if (f.body != null || f.exprBody != null || f.ret == null || f.typeParams.isNotEmpty() || f.recv != null) fail("an external fun needs an explicit return type and no body, type parameters or receiver", tk)
                    Externs.names.add(f.name); funs.add(f)
                }
                tk.k == K.ID && tk.s == "fun" -> {
                    val f = function()
                    funs.add(f)
                    if (f.recv == null) visibility?.getOrPut(f.name) { ArrayList() }?.add(visible)
                }
                isContextDecl() -> { contextDecl(); publicDecl = visible }
                tk.k == K.ID && (tk.s == "val" || tk.s == "var" || tk.s == "class" || tk.s == "object" || tk.s == "interface") && pendingCtx != null -> noCtx()
                tk.k == K.ID && tk.s == "class" -> classes.add(classDecl())
                tk.k == K.ID && tk.s == "enum" && t[p + 1].k == K.ID && t[p + 1].s == "class" -> { p++; classes.add(classDecl(true)) }
                tk.k == K.ID && tk.s == "interface" -> ifaces.add(interfaceDecl())
                tk.k == K.ID && tk.s == "object" -> { next(); classes.add(objectDecl(ident())) }
                else -> fail("unexpected top-level token")
            }
        }
        checkValueRecursion()
        classes.addAll(companions); funs.addAll(ctorFactories)
        classes.addAll(hoisted); ifaces.addAll(hoistedIfaces)
        keepFinalToString(classes)
        classes.addAll(topAnon); topAnon.mapTo(topAnonNames) { it.name }; topAnon.clear()
        funs.addAll(topAnonFuns); topAnonFuns.clear()
        collLiterals(funs, classes, globals)
        samLower(funs, classes, ifaces, globals)
        rejectUnmodeled(funs, classes, ifaces)
        rewriteCtxProps(funs, classes, ifaces, globals)
        embedAnonymous(funs, classes)
        for (i in classes.indices) classes[i] = readProperties(classes[i])
        liftLocals(funs, classes, ifaces, globals)
        resolveNested(funs, classes, ifaces, globals)
        resolveExtensions(funs, classes, library)
        renameMethodOverloads(library, classes, ifaces, { n -> ifaceSupers[n].orEmpty().map { it to ifaceSuperRefs[n]?.get(it).orEmpty() } }, ifaceDefaults) { old, new -> defaultOwner[old]?.let { defaultOwner[new] = it } }
        if (t.any { it.k == K.ID && it.s == "super" }) {
            val supers = InterfaceSupers(classes.toList(), ifaces.associateBy { it.name }, ifaceDefaults) { n -> ifaceSupers[n].orEmpty().map { it to ifaceSuperRefs[n]?.get(it).orEmpty() } }
            supers.interfaces { f, owner -> defaultOwner[f] = owner }
            for (i in classes.indices) {
                val c = classes[i]
                classes[i] = ClassD(c.name, c.fields, c.supers, supers.classMethods(c), c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
            }
        }
        // Only interfaces declaring a concrete member participate in class initialization.
        // Keep the direct edges and declarations before inherited defaults are flattened.
        val direct = classes.associateBy { it.name }
        val defaults = ifaceDefaults.filterValues { it.isNotEmpty() }.keys
        fun prerequisites(name: String): List<String> {
            if (!compilationContext.companionBlocks) return emptyList()
            val visited = hashSetOf(name)
            val result = ArrayList<String>()
            fun visit(n: String) {
                if (!visited.add(n)) return
                val c = direct[n]
                if (c != null) c.supers.forEach(::visit) else ifaceSupers[n].orEmpty().forEach(::visit)
                // The companion of an enum class reads its entries, and the class of an entry is one of them.
                if (c?.enumEntries == null && (c != null || n in defaults)) companionOf[n]?.first?.let { result.add(it) }
            }
            direct[name]?.supers?.forEach(::visit)
            return result
        }
        fun trigger(n: String, line: Int) =
            ExprS(CallE(NameE("\$init\$$n", line = line), emptyList(), emptyList(), null, line = line), line = line)
        flattenIfaces(classes, ifaces)
        separateOverriddenProperties(classes) { ifaceDefaults[it].orEmpty() }
        implementIfaceProps(classes, ifaces)
        // Creating an instance of a class initializes its companion object first.
        for (i in classes.indices) {
            val c = classes[i]
            if (c.enumEntries != null) continue // Its companion comes after the entries.
            val deps = companionOf[c.name]?.let { listOf(it.first) } ?: prerequisites(c.name)
            if (deps.isEmpty()) continue
            val trigger = Block(deps.map { trigger(it, c.line) })
            classes[i] = ClassD(c.name, c.fields, c.supers, c.methods, c.line, c.ctorParams, listOf<Any>(trigger) + c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
        }
        inlineConsts(funs, classes, globals)
        callCompanions(funs, classes, globals)
        // Objects are created lazily on first access: `$o$N` holds the instance, `$get$N()` creates it once.
        // `$i$N` guards re-entry: constructing a class from inside its own companion's init must not recurse.
        val objGlobals = objects.flatMap { n -> listOf(VarS("\$o\$$n", true, TypeRef(n, emptyList(), true), NullL()), VarS("\$i\$$n", true, TypeRef("Boolean", emptyList(), false), BoolL(false))) }
        for (n in objects) {
            val slot = NameE("\$o\$$n"); val flag = NameE("\$i\$$n")
            val owner = companionOf.entries.firstOrNull { it.value.first == n }?.key
            val before = owner?.let { prerequisites(it) }.orEmpty().map { trigger(it, 0) }
            val create = AssignS(slot, "=", CallE(NameE(n), emptyList(), emptyList(), null))
            val init = IfE(UnE(UnOp.NOT, flag), Block(listOf(AssignS(flag, "=", BoolL(true))) + before + create), null)
            funs.add(FunD("\$init\$$n", emptyList(), TypeRef("Unit", emptyList(), false), Block(listOf(ExprS(init))), null, 0))
            funs.add(FunD("\$get\$$n", emptyList(), TypeRef(n, emptyList(), false), Block(listOf(ExprS(CallE(NameE("\$init\$$n"), emptyList(), emptyList(), null)), RetS(slot))), null, 0))
        }
        // Object slots come first: a top-level property initializer may already access an object.
        // Members a companion gets from its interfaces (`companion object : I by x` forwarders, defaults) exist only now.
        for ((k, v) in companionOf.entries.toList()) classes.firstOrNull { it.name == v.first }?.let { c ->
            companionOf[k] = v.first to (v.second + c.methods.flatMap { listOf(it.name, it.name.removePrefix("\$prop\$").removePrefix("\$set\$")) })
        }
        return Program(funs, classes, ifaces, objGlobals + enumGlobals(classes) + globals, companionOf, ifaceDefaults)
    }

    /**
     * Object declarations (singletons): each is a class plus a top-level instance of the same name, initialized
     * eagerly after the other top-level properties (Kotlin initializes objects lazily on first access).
     */
    private val objects = ArrayList<String>()
    private val companions = ArrayList<ClassD>()
    /** Class name -> (companion object name, companion member names). */
    private val companionOf = HashMap<String, Pair<String, Set<String>>>()
    private var curClass: String? = null
    /** Named object whose body is being parsed (nested classes/objects may be declared there). */
    private var nestOwner: String? = null
    /** Object being parsed (members of objects see no [curClass]). */
    private var curObject: String? = null

    private fun objectDecl(name: String): ClassD {
        val line = t[p - 1].line
        // `data object Name`: the parser stands after the name.
        val isData = p >= 3 && t[p - 3].k == K.ID && t[p - 3].s == "data"
        val supers = ArrayList<String>()
        val fields = ArrayList<FieldD>(); val inits = ArrayList<Any>()
        val superArgs = superList(supers, fields, inits)
        val sta = takeSuperArgs()
        val savedIface = curIface; curIface = null
        val saved = curClass; curClass = null
        val savedNestOwner = nestOwner; nestOwner = name
        val savedObj = curObject; curObject = name
        val own = try { braceOnNextLine(); if (isOp("{")) enclosed(name) { members(fields, inits) } else emptyList() } finally { curIface = savedIface; curClass = saved; curObject = savedObj; nestOwner = savedNestOwner }
        val ms = if (!isData || own.any { it.name == "toString" && it.params.isEmpty() }) own else
            own + FunD("toString", emptyList(), TypeRef("String", emptyList(), false), null, StrL(listOf(StrText(writtenName(name))), line = line), line).also { dataToString.add(it) }
        if (name !in objects) objects.add(name)
        // During its own initialization the object's global is not assigned yet: `Obj.x` in initializers means `this.x`.
        val self = Subst(emptyMap(), rw = { x: E -> if (x is NameE && x.n == name) NameE("this", line = x.line) else null })
        val remap = fields.associateWith { f -> FieldD(f.name, f.type, f.isVar, f.init?.let { self.e(it) }, f.lateinit, f.modifier) }
        val inits2 = inits.map { i -> when (i) { is FieldD -> remap[i] ?: i; is Block -> self.block(i); else -> i } }
        return ClassD(name, fields.map { remap.getValue(it) }, supers, ms, line, emptyList(), inits2, superArgs, superTypeArgs = sta)
    }

    /**
     * The supertype list after `:` (if any) into [supers], the superclass first; returns the superclass constructor
     * arguments. Class delegation `I by expr` becomes a hidden field `$by$I` holding the delegate (added to [fields] and
     * [inits]); implementIfaceProps adds the forwarders.
     */
    private fun superList(supers: MutableList<String>, fields: MutableList<FieldD>, inits: MutableList<Any>): List<E>? {
        if (!isOp(":")) return null
        next()
        var superArgs: List<E>? = null
        while (true) {
            if (fnSuper(supers)) { if (isOp(",")) { next(); continue } else break }
            // Nested classes become top-level ones, so the last name of `Outer.Nested` is enough.
            var sn = ident()
            while (isOp(".")) { next(); sn = ident() }
            superTypeArgs(sn)
            if (isId("by")) {
                next()
                // `{` after the delegate starts the class body, not a trailing lambda.
                noBraceCall = true
                val de = try { expr() } finally { noBraceCall = false }
                val f = FieldD("\$by\$$sn", TypeRef(sn, superTA[sn].orEmpty(), false), false, de)
                fields.add(f); inits.add(f)
                supers.add(sn)
            } else if (isOp("(")) {
                if (superArgs != null) fail("only one superclass is allowed")
                next()
                superArgs = nested(1) { val xs = ArrayList<E>(); while (!isOp(")")) { xs.add(expr()); commaOr(")") }; xs }
                expectOp(")")
                supers.add(0, sn)
            } else supers.add(sn)
            if (isOp(",")) next() else break
        }
        return superArgs
    }

    /** Value class -> interfaces delegated to one of its own `val` properties (`I by i`), with that property. */
    private val byOwnProp = HashMap<String, HashMap<String, String>>()

    /**
     * `value class IC(val i: I) : I by i`: the delegate is the class's own (only) property, so no hidden `$by$I` field
     * is added (a value class has exactly one field); the forwarders call the property.
     */
    private fun byOwnProperty(c: ClassD): ClassD {
        val alias = c.fields.filter { f -> f.name.startsWith("\$by\$") && (f.init as? NameE)?.n.let { n -> c.fields.any { it.name == n && !it.isVar } } }
        if (alias.isEmpty()) return c
        for (f in alias) byOwnProp.getOrPut(c.name) { HashMap() }[f.name.removePrefix("\$by\$")] = (f.init as NameE).n
        return ClassD(c.name, c.fields - alias.toSet(), c.supers, c.methods, c.line, c.ctorParams, c.inits.filter { it !in alias }, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }

    /** `object : Supers { body }` as an expression: a fresh local class, instantiated in place. */
    private fun anonObject(line: Int): E {
        val name = "\$anon${anonN++}"
        val supers = ArrayList<String>()
        val fields = ArrayList<FieldD>(); val inits = ArrayList<Any>()
        val superArgs = superList(supers, fields, inits)
        // Delegates are evaluated where the object is created (`super.f()` and `this` there are the outer ones): they
        // are passed as constructor arguments.
        val byArgs = ArrayList<E>(); val ctorParams = ArrayList<Param>()
        for ((i, f) in fields.withIndex()) {
            val pn = "\$bya${f.name}"
            byArgs.add(f.init!!); ctorParams.add(Param(pn, f.type!!))
            fields[i] = FieldD(f.name, f.type, false, NameE(pn, line = line))
            inits[inits.indexOf(f)] = fields[i]
        }
        // Inside its own class body, names would resolve to the outer instance's (also private) members.
        if (curClass != null && curClass in supers) fail("anonymous objects extending their enclosing class are not supported")
        val sta = takeSuperArgs()
        val saved = curClass; curClass = null
        val outerDecls = pendingDecls; pendingDecls = ArrayList(); val lvl = bodyLevel; val cl = classLevel; bodyLevel = 0; classLevel = 0
        val ms = try { nested(0) { if (isOp("{")) members(fields, inits) else emptyList() } } finally { curClass = saved; pendingDecls = outerDecls; bodyLevel = lvl; classLevel = cl }
        val c0 = ClassD(name, fields, supers, ms, line, ctorParams, inits, superArgs, superTypeArgs = sta)
        // Inside a lambda its body may use the lambda's receiver, like a local class (outerThis).
        val inBody = bodyLevel > classLevel
        val c = if (inBody) outerThis(c0, line) as ClassD else c0
        if (inBody) { pendingDecls.add(LocalDeclS(c, line = line)); sawLocal = true } else topAnon.add(c)
        return CallE(NameE(name, line = line), emptyList(), byArgs, null, line = line)
    }

    /** Enum entry ("E$A") -> hidden subclass holding its body. */
    private val enumBodies = HashMap<String, String>()

    /** Enum entries become top-level immortal instances `E$A` (initialized first, in order) plus the list `E$values`. */
    private fun enumGlobals(classes: List<ClassD>): List<VarS> {
        val gs = ArrayList<VarS>()
        for (c in classes) {
            val es = c.enumEntries ?: continue
            es.forEachIndexed { i, (n, args) ->
                val call = CallE(NameE(enumBodies["${c.name}$$n"] ?: c.name), emptyList(), listOf(strL(n), IntL(i.toLong(), false)) + args, null, line = c.line)
                gs.add(VarS("${c.name}$$n", false, TypeRef(c.name, emptyList(), false), call, line = c.line))
            }
            val list = CallE(NameE("arrayListOf"), listOf(TypeRef(c.name, emptyList(), false)), es.map { NameE("${c.name}$${it.first}") }, null, line = c.line)
            gs.add(VarS("${c.name}\$values", false, null, list, line = c.line))
            companionOf[c.name]?.first?.let { gs.add(VarS("${c.name}\$companion", false, TypeRef(it, emptyList(), false), CallE(NameE("\$get\$$it"), emptyList(), emptyList(), null, line = c.line), line = c.line)) }
        }
        return gs
    }

    private fun members(props: MutableList<FieldD>? = null, inits: MutableList<Any>? = null, open: Boolean = true): List<FunD> {
        // `this@f` and `return@f` of the lambdas around a class do not mean its own code.
        val around = lambdas; lambdas = ArrayList()
        try { return membersInside(props, inits, open) } finally { lambdas = around }
    }

    private fun membersInside(props: MutableList<FieldD>?, inits: MutableList<Any>?, open: Boolean): List<FunD> {
        val ms = ArrayList<FunD>()
        if (open) expectOp("{")
        nested(0) {
            while (true) {
                skipNL()
                if (isOp("}")) break
                var isConst = false; var isLate = false
                var isPrivate = false; var isAbstract = false; var isOverride = false; var isFinal = false
                if (isContextDecl()) { contextDecl(); continue }
                if (pendingCtx != null && !isId("fun") && !isId("val") && !isId("var") && !(peek().k == K.ID && peek().s in MEMBER_MODS)) noCtx()
                // `inline` on a member function (not `inline class`) only affects inlining, which we don't model.
                while (true) {
                    if (isId("inline") && t[p + 1].k == K.ID && (t[p + 1].s == "fun" || t[p + 1].s in MEMBER_MODS)) { p++; continue }
                    if (!(peek().k == K.ID && peek().s in MEMBER_MODS && t[p + 1].k == K.ID)) break
                    if (peek().s == "const") isConst = true; if (peek().s == "lateinit") isLate = true; if (peek().s == "private") isPrivate = true; if (peek().s == "abstract") isAbstract = true
                    if (peek().s == "override") isOverride = true; if (peek().s == "final") isFinal = true; p++ }
                if (isFinal && isId("fun") && t[p + 1].k == K.ID && t[p + 1].s == "toString") curClass?.let { finalToString.add(it) }
                if (pendingCtx != null && (isId("val") || isId("var"))) { ctxMemberProp(ms, props == null || isAbstract); continue }
                if (isPrivate && curClass != null && (isId("val") || isId("var") || isId("fun")) && t[p + 1].k == K.ID) privateMembers.add(curClass!! to t[p + 1].s)
                if (isPrivate && curIface != null && isId("fun") && t[p + 1].k == K.ID) privateIfaceFuns.getOrPut(curIface!!) { HashSet() }.add(t[p + 1].s)
                // Member extension property `val R.x: T get() = ...` (optionally `var` with a setter): member extensions `$prop$x` / `$set$x`.
                if ((isId("val") || isId("var")) && t[p + 1].k == K.ID && t[p + 2].k == K.OP && (t[p + 2].s == "." || t[p + 2].s == "?.")) {
                    for (f in extProperty0(props == null || isAbstract)) ms.add(memberExt(f))
                    extDeleg?.let { if (props == null || inits == null) fail("delegated extension properties are not supported here"); props.add(it); inits.add(it) }; extDeleg = null
                    continue
                }
                if (props != null && inits != null && (isId("val") || isId("var"))) {
                    val isVar = next().s == "var"
                    val n = ident()
                    val ty = if (isOp(":")) { next(); type() } else null
                    if (isId("by")) { val (df, acc) = delegated(n, ty, isVar, NameE("this"), "\$prop\$$n", "\$set\$$n"); bareSetter(); props.add(df); inits.add(df); ms.addAll(acc); continue }
                    // A computed property (no backing field): a getter, and for `var` an optional setter on the next line.
                    getter("\$prop\$$n", ty, emptyList(), null)?.let { g ->
                        ms.add(g)
                        if (isVar) setterNoField(n, ty ?: g.ret ?: fail("a var property with accessors needs a type"))?.let { ms.add(it) }
                        continue
                    }
                    // `abstract val x: T` in a class: an abstract getter, like an interface property.
                    if (isAbstract && !isVar && ty != null && !isOp("=")) { ms.add(FunD("\$prop\$$n", emptyList(), ty, null, null, peek().line)); continue }
                    // Without an initializer (`lateinit var x: T`, or assigned in an `init` block) the property starts at
                    // the type's zero value (null for references) and is assignable during construction.
                    val modifier = if (isPrivate) "private" else if (isOverride) "override" else null
                    val f = if (!isOp("=")) {
                        if (ty == null) fail("body properties need an initializer")
                        FieldD(n, ty, true, zeroOf(ty), isLate, modifier)
                    } else { next(); skipNLOnly(); FieldD(n, ty, isVar, expr(), modifier = modifier) }
                    accessors(n, ty, f, isVar)?.let { (bf, acc) -> props.add(bf); inits.add(bf); ms.addAll(acc); continue }
                    props.add(f); inits.add(f)
                    val constOwner = curClass ?: curObject
                    if (isConst && constOwner != null) ConstFields.names.add("$constOwner.$n")
                    if (isConst && constOwner != null && (f.init is IntL || f.init is BoolL || f.init is CharL || f.init is DblL || (f.init is StrL && f.init.isConstant)))
                        {
                            constVals["$constOwner.$n"] = f.init; if ('$' in constOwner) constVals["${constOwner.substringBefore('$')}.$n"] = f.init
                            // A compile-time constant has its value before any initializer runs (`val x = foo()`,
                            // `fun foo() = y` with `y` declared later): it is stored first.
                            inits.remove(f)
                            inits.add(inits.indexOfFirst { !(it is FieldD && "$constOwner.${it.name}" in constVals) }.let { if (it < 0) inits.size else it }, f)
                        }
                    continue
                }
                if (props == null && (isId("val") || isId("var"))) {
                    // Interface property: an abstract getter `$prop$name` (or a default getter); `var` adds an abstract setter `$set$name(v)`.
                    val isVar = isId("var")
                    val line = next().line
                    val n = ident()
                    val ty = if (isOp(":")) { next(); type() } else null
                    val g = getter("\$prop\$$n", ty, emptyList(), null)
                    if (isVar && g != null) fail("interface var properties with accessors are not supported")
                    // Without a type: `inferIfaceRets` finds that of the getter.
                    if (ty == null) { if (g?.exprBody == null) fail("interface properties need a type"); ms.add(g); continue }
                    ms.add(g ?: FunD("\$prop\$$n", emptyList(), ty, null, null, line))
                    if (isVar) ms.add(FunD("\$set\$$n", listOf(Param("v", ty)), TypeRef("Unit", emptyList(), false), null, null, line))
                    continue
                }
                if (inits != null && isId("init")) { next(); skipNLOnly(); inits.add(block()); continue }
                if (isId("companion") && (t[p + 1].k == K.ID && t[p + 1].s == "object" || t[p + 1].k == K.OP && t[p + 1].s == "{")) {
                    val cls = curClass ?: curIface ?: fail("companion objects are only supported in classes and interfaces")
                    val prevComp = companionOf[cls]
                    // Enum companion blocks would need the entries initialized first.
                    if ((t[p + 1].k == K.OP && t[p + 1].s == "{") && cls in enumClasses) fail("companion blocks in enum classes are not supported")
                    // Companion blocks initialize supertypes' companion blocks first; not modeled.
                    if ((t[p + 1].k == K.OP && t[p + 1].s == "{") && (headerSupers[cls].orEmpty().isNotEmpty() || ifaceSupers[cls].orEmpty().isNotEmpty()))
                        fail("companion blocks in classes with supertypes are not supported")
                    next(); if (isId("object")) next()
                    val cn = if (peek().k == K.ID) ident() else "Companion"
                    val od0 = objectDecl("$cls$$cn")
                    // Several companion blocks / a block and the companion object: one object whose members and
                    // initializers follow program order. Shadowing between them and two supertype lists are refused.
                    val od = if (prevComp == null) od0 else {
                        val prev = companions.single { it.name == prevComp.first }
                        if (prev.name != od0.name) fail("a named companion object next to companion blocks is not supported")
                        val names = (od0.fields.map { it.name } + od0.methods.map { it.name }).toSet()
                        if ((prev.fields.map { it.name } + prev.methods.map { it.name }).any { it in names }) fail("companion members declared in two companion declarations are not supported")
                        if (prev.supers.isNotEmpty() && od0.supers.isNotEmpty()) fail("two companion declarations with supertypes are not supported")
                        companions.remove(prev)
                        val withSupers = if (od0.supers.isNotEmpty()) od0 else prev
                        ClassD(prev.name, prev.fields + od0.fields, withSupers.supers, prev.methods + od0.methods, prev.line, emptyList(), prev.inits + od0.inits,
                            withSupers.superArgs, superTypeArgs = withSupers.superTypeArgs)
                    }
                    companions.add(od)
                    // Properties with accessors are methods `$prop$x` / `$set$x`; `C.x` resolves through the property name.
                    companionOf[cls] = od.name to (od.fields.map { it.name } + od.methods.map { it.name } +
                        od.methods.map { it.name.removePrefix("\$prop\$").removePrefix("\$set\$") }).toSet() + cn
                    continue
                }
                if (nestedDecl()) continue
                if (isId("constructor") && curClass != null && props != null) { secondaryCtor(); continue }
                if (!isId("fun")) fail("only member functions are supported in class/interface bodies")
                val f = function()
                if (f.recv != null) {
                    // Operator member extensions are lowered like other member extensions; operator syntax resolves them in the backend.
                    // `componentN` member extensions are called by destructuring as `d.componentN()` (an ordinary call).
                    ms.add(memberExt(f))
                    continue
                }
                ms.add(f)
            }
        }
        expectOp("}")
        return ms
    }

    /**
     * A class implementing an interface property with a stored property (own or inherited) gets the getter
     * `$prop$name() = name`, so calls through the interface dispatch to the field.
     */
    /** Interface name -> directly declared super-interfaces. */
    private val ifaceSupers = HashMap<String, List<String>>()

    /**
     * Interface inheritance: each interface gets its ancestors' methods and defaults (unless redeclared) and records
     * all ancestors; classes implementing an interface also implement its ancestors.
     */
    /** Interface -> type arguments of its directly declared generic super-interfaces. */
    private val ifaceSuperRefs = HashMap<String, HashMap<String, List<TypeRef>>>()

    /**
     * A function type as a super-interface (`interface Foo : () -> Int`, `fun interface G<P> : suspend (P) -> Unit`):
     * a generic interface named like the type (`$Fn`/`$FnS`) with one `invoke`, whose type arguments are the
     * parameter and return types; Generics points the instance at the backend's function interface (`$Fn$Int`).
     * [line] is the declaring interface's; `invoke` of `$FnS` / `$FnRS` is a suspend function.
     */
    private fun fnSuperDecl(s: String, arity: Int?, line: Int): InterfaceD? {
        if (s !in setOf("\$Fn", "\$FnS", "\$FnR", "\$FnRS") || arity == null || arity < 1) return null
        val tps = (1 until arity).map { "\$P$it" } + "\$R"
        val ps = (1 until arity).map { Param("p$it", TypeRef("\$P$it", emptyList(), false)) }
        return InterfaceD(s, listOf(FunD("invoke", ps, TypeRef("\$R", emptyList(), false), null, null, line, isSuspend = s == "\$FnS" || s == "\$FnRS")), line, tps)
    }

    private fun flattenIfaces(classes: MutableList<ClassD>, ifaces: MutableList<InterfaceD>) {
        if (ifaceSupers.isEmpty()) return
        val byName = ifaces.associateBy { it.name }
        // Function-type supers have no declaration: synthesized per arity (the declaring interface's type arguments).
        // Those of AutoCloseable, Iterator, Iterable and Comparable are in the library, which joins the program only after
        // it is parsed.
        fun decl(s: String, args: List<TypeRef>?, line: Int): InterfaceD? = byName[s] ?: fnSuperDecl(s, args?.size, line)
            ?: if (s == "AutoCloseable") InterfaceD(s, listOf(FunD("close", emptyList(), TypeRef("Unit", emptyList(), false), null, null, line)), line)
            else if (s == "Iterator") InterfaceD(s, listOf(FunD("next", emptyList(), TypeRef("T", emptyList(), false), null, null, line), FunD("hasNext", emptyList(), TypeRef("Boolean", emptyList(), false), null, null, line)), line, listOf("T"))
            else if (s == "Comparable") InterfaceD(s, listOf(FunD("compareTo", listOf(Param("other", TypeRef("T", emptyList(), false))), TypeRef("Int", emptyList(), false), null, null, line)), line, listOf("T"))
            else if (s == "Iterable") InterfaceD(s, listOf(FunD("iterator", emptyList(), TypeRef("Iterator", listOf(TypeRef("T", emptyList(), false)), false), null, null, line)), line, listOf("T"))
            else null
        /** Type arguments of every generic ancestor of [n], in terms of [n]'s own type parameters. */
        val ancArgs = HashMap<String, HashMap<String, List<TypeRef>>>()
        fun anc(n: String, seen: MutableSet<String> = LinkedHashSet(), sub: Map<String, TypeRef> = emptyMap(), top: String = n): Set<String> {
            for (s in ifaceSupers[n].orEmpty()) {
                val args = ifaceSuperRefs[n]?.get(s)?.map { Subst(sub).ty(it) }
                val sd = decl(s, args, byName[n]?.line ?: 0) ?: fail("unknown interface $s")
                if (sd.typeParams.isNotEmpty() && args == null) fail("generic interface $s needs type arguments in $top")
                if (args != null) {
                    if (args.size != sd.typeParams.size) fail("wrong number of type arguments for $s")
                    val prev = ancArgs.getOrPut(top) { HashMap() }.put(s, args)
                    if (prev != null && prev.toString() != args.toString()) fail("$top inherits $s with different type arguments")
                }
                if (seen.add(s)) anc(s, seen, if (args != null) sd.typeParams.zip(args).toMap() else emptyMap(), top)
            }
            return seen
        }
        val ancestors = ifaces.associate { it.name to anc(it.name).toList() }
        for ((n, m) in ancArgs) IfaceSuperArgs.map[n] = m
        ifaceAnc.putAll(ancestors)
        for (i in ifaces.indices) {
            val d = ifaces[i]; val a = ancestors.getValue(d.name)
            if (a.isEmpty()) continue
            val ms = ArrayList(d.methods)
            val defs = ArrayList(ifaceDefaults[d.name].orEmpty())
            for (s in a) {
                val sd = decl(s, ancArgs[d.name]?.get(s), d.line)!!
                val sub = ancArgs[d.name]?.get(s)?.let { Subst(sd.typeParams.zip(it).toMap()) }
                for (m in sd.methods) if (ms.none { it.name == m.name }) ms.add(sub?.fn(m) ?: m)
                if (s in genericIfaceTps) fail("default methods inherited from a generic super-interface are not supported")
            }
            // Inherited defaults: the most specific declaration wins (`interface D : B, C` with `C : A` overriding A's).
            for (m in mostSpecificDefaults(a)) if (defs.none { it.name == m.name } && d.methods.none { it.name == m.name }) defs.add(m)
            if (defs.isNotEmpty()) ifaceDefaults[d.name] = defs
            ifaces[i] = InterfaceD(d.name, ms, d.line, d.typeParams, a)
        }
        for (i in classes.indices) {
            val c = classes[i]
            val extra = c.supers.flatMap { ancestors[it].orEmpty() }.filter { it !in c.supers }.distinct()
            // Inherited generic interfaces: their type arguments, through the direct super's own arguments.
            val sta = HashMap(c.superTypeArgs)
            for (d in c.supers) {
                val dd = byName[d] ?: continue
                val dsub = Subst(dd.typeParams.zip(c.superTypeArgs[d].orEmpty()).toMap())
                for ((s, args) in ancArgs[d].orEmpty()) {
                    val a = args.map { dsub.ty(it) }
                    val prev = sta.put(s, a)
                    if (prev != null && prev.toString() != a.toString()) fail("${c.name} inherits $s with different type arguments")
                }
            }
            if (extra.isNotEmpty() || sta.size != c.superTypeArgs.size) classes[i] = ClassD(c.name, c.fields, c.supers + extra, c.methods, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, sta)
        }
    }

    /** Set while parsing a `by` delegate in a class header: `{` starts the class body, not a trailing lambda. */
    private var noBraceCall = false
    /** Interface whose body is being parsed (for its companion object). */
    private var curIface: String? = null
    private val enumClasses = HashSet<String>()
    /** A parameter default; trailing lambdas there are re-synthesized per call site, which the backend does not support. */
    private fun defaultArg(): E {
        val st = p
        val x = expr()
        for (k in st + 1 until p) if (t[k].k == K.OP && t[k].s == "{" && (t[k - 1].k == K.ID || t[k - 1].k == K.OP && t[k - 1].s == ")"))
            fail("trailing lambdas in default arguments are not supported", t[k])
        return x
    }
    private val headerSupers = HashMap<String, List<String>>()

    /** Interface name -> its default method bodies. */
    private val ifaceDefaults = HashMap<String, List<FunD>>()
    /** Interface -> all its super-interfaces. */
    private val ifaceAnc = HashMap<String, List<String>>()
    /** Interface that declares each default body (defaults are shared by reference with sub-interfaces). */
    private val defaultOwner = HashMap<FunD, String>()

    /**
     * Default methods visible through the interfaces [ss]: for each name, the declarations whose interface is not a
     * super-interface of another declaring interface (Kotlin's most specific implementation).
     */
    private fun mostSpecificDefaults(ss: List<String>): List<FunD> {
        val cands = LinkedHashSet<FunD>()
        for (s in ss) cands.addAll(ifaceDefaults[s].orEmpty())
        return cands.filter { m ->
            val o = defaultOwner[m] ?: return@filter true
            cands.none { x -> x !== m && x.name == m.name && defaultOwner[x]?.let { ox -> o in ifaceAnc[ox].orEmpty() } == true }
        }
    }
    /** Generic interfaces with default methods -> their type parameters (copies are substituted per implementation). */
    private val genericIfaceTps = HashMap<String, List<String>>()

    private fun implementIfaceProps(classes: MutableList<ClassD>, ifaces: List<InterfaceD>) {
        val byName = classes.associateBy { it.name }
        fun chain(c: ClassD): List<ClassD> = generateSequence(c) { x -> x.superClass?.let { byName[it] } }.toList()
        for (i in classes.indices) {
            val c = classes[i]
            val ch = chain(c)
            // Generic interfaces: the getter's type is the property type with the class's type arguments substituted.
            val props = ch.flatMap { x -> x.supers.map { x to it } }.mapNotNull { (x, s) -> ifaces.firstOrNull { it.name == s }?.let { x to it } }
                .flatMap { (x, d) ->
                    val targs = x.superTypeArgs[d.name].orEmpty()
                    val sub = if (d.typeParams.isNotEmpty() && targs.size == d.typeParams.size) Subst(d.typeParams.zip(targs).toMap()) else null
                    d.methods.filter { (it.name.startsWith("\$prop\$") && it.params.isEmpty() || it.name.startsWith("\$set\$") && it.params.size == 1) && it.body == null && it.exprBody == null }
                        .map { m -> sub?.let { FunD(m.name, m.params.map { q -> Param(q.name, it.ty(q.type)) }, m.ret?.let { r -> it.ty(r) }, null, null, m.line, isSuspend = m.isSuspend) } ?: m }
                }
            val add = ArrayList<FunD>()
            for (m in props) {
                val isSet = m.name.startsWith("\$set\$")
                val n = m.name.removePrefix(if (isSet) "\$set\$" else "\$prop\$")
                if (ch.any { x -> x.methods.any { it.name == m.name } } || add.any { it.name == m.name }) continue
                val fd = ch.firstNotNullOfOrNull { x -> x.fields.firstOrNull { it.name == n } } ?: continue
                if (isSet) {
                    if (!fd.isVar) fail("val ${c.name}.$n cannot implement an interface var")
                    // Setter through the interface: stores into the field (`this.x = v`).
                    val st = AssignS(MemberE(NameE("this"), n, false, line = c.line), "=", NameE("v", line = c.line), line = c.line)
                    add.add(FunD(m.name, listOf(Param("v", m.params[0].type)), m.ret, Block(listOf(st)), null, c.line))
                } else add.add(FunD(m.name, emptyList(), m.ret, null, NameE(n, line = c.line), c.line))
            }
            // `abstract val x: T` of a superclass overridden by a stored property: the getter returns the field.
            var env = emptyMap<String, TypeRef>()  // the type parameters of the superclass at hand, as this class sees them
            for ((x, a) in ch.zipWithNext()) {
                val within = Subst(env); env = a.typeParams.zip(x.superTypeArgs[a.name].orEmpty().map { within.ty(it) }).toMap()
                val sub = Subst(env)
                for (m in a.methods) {
                    if (!m.name.startsWith("\$prop\$") || m.params.isNotEmpty() || m.body != null || m.exprBody != null) continue
                    val n = m.name.removePrefix("\$prop\$")
                    if (ch.any { x -> x.methods.any { it.name == m.name && (it.body != null || it.exprBody != null) } } || add.any { it.name == m.name }) continue
                    val fd = ch.firstNotNullOfOrNull { x -> x.fields.firstOrNull { it.name == n } } ?: continue
                    add.add(FunD(m.name, emptyList(), fd.type ?: m.ret?.let { sub.ty(it) }, null, NameE(n, line = c.line), c.line))
                }
            }
            // Found by the hidden fields: local classes may have been renamed since parsing.
            val ownAdded = add.filter { f -> c.fields.any { it.name == f.name.removePrefix("\$prop\$").removePrefix("\$set\$") } }.map { it.name }.toSet()
            val delegated = HashSet<String>()
            val delegs = c.fields.filter { it.name.startsWith("\$by\$") }.map { it.name.removePrefix("\$by\$").let { s -> s to it.name } } + byOwnProp[c.name].orEmpty().toList()
            for ((s, recvName) in delegs) {
                val iface = ifaces.firstOrNull { it.name == s } ?: fail("only interfaces can be delegated with 'by'")
                val targs = c.superTypeArgs[s].orEmpty()
                val tmap = HashMap(iface.typeParams.zip(targs).toMap())
                fun st(t: TypeRef): TypeRef = tmap[t.name]?.let { r -> if (t.nullable && !r.nullable) TypeRef(r.name, r.args, true) else r }
                    ?: TypeRef(t.name, t.args.map { st(it) }, t.nullable)
                if (iface.typeParams.isNotEmpty() && targs.size != iface.typeParams.size) fail("delegated generic interface needs type arguments")
                val recv = NameE(recvName)
                for (m in iface.methods) {
                    // Only the class's own members win over the delegate; a superclass implementation is hidden by it
                    // (Kotlin's DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE), including a getter added above for an
                    // inherited field.
                    if (c.methods.any { it.name == m.name && (it.body != null || it.exprBody != null) } || m.name in ownAdded || m.name in delegated) continue
                    add.removeAll { it.name == m.name }; delegated.add(m.name)
                    // The method's type parameters get names that are not the class's own.
                    val tps = m.typeParams.map { "$it\$by" }
                    m.typeParams.zip(tps).forEach { (o, n) -> tmap[o] = TypeRef(n, emptyList(), false) }
                    val ps = m.params.map { Param(it.name, st(it.type), it.default, it.vararg, it.ctx) }
                    if (m.params.any { it.vararg }) fail("delegating vararg methods is not supported")
                    val body: E = if (m.name.startsWith("\$prop\$") && m.params.isEmpty()) MemberE(recv, m.name.removePrefix("\$prop\$"), false)
                        else CallE(MemberE(recv, m.name, false), tps.map { TypeRef(it, emptyList(), false) }, ps.map { NameE(it.name) }, null)
                    body.line = c.line
                    add.add(FunD(m.name, ps, st(m.ret ?: TypeRef("Unit", emptyList(), false)), null, body, c.line, tps, isSuspend = m.isSuspend))
                    m.typeParams.forEach { o -> val i = iface.typeParams.indexOf(o); if (i >= 0) tmap[o] = targs[i] else tmap.remove(o) }
                }
            }
            val chainSupers = ch.flatMap { it.supers }.distinct()
            val chosen = mostSpecificDefaults(chainSupers.filter { it in ifaceDefaults || it in ifaceAnc }).toSet()
            for (s in chainSupers) for (d in ifaceDefaults[s].orEmpty()) {
                if (d !in chosen) continue
                if (ch.any { x -> x.methods.any { it.name == d.name && (it.body != null || it.exprBody != null) } } || add.any { it.name == d.name }) continue
                // Only the topmost class in the chain needs the copy; subclasses inherit it.
                val top = ch.last { x -> s in x.supers }
                if (top !== c) continue
                val copy = FunD(d.name, d.params, d.ret ?: TypeRef("Unit", emptyList(), false), d.body, d.exprBody, d.line, d.typeParams, isSuspend = d.isSuspend)
                val gtps = genericIfaceTps[s]
                if (gtps == null) { add.add(copy); continue }
                val targs = top.superTypeArgs[s] ?: fail("generic interface $s needs type arguments in ${top.name}")
                if (targs.size != gtps.size) fail("wrong number of type arguments for $s")
                add.add(Subst(gtps.zip(targs).toMap()).fn(copy))
            }
            if (add.isNotEmpty()) classes[i] = ClassD(c.name, c.fields, c.supers, c.methods + add, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
        }
    }

    private fun zeroOf(t: TypeRef): E = if (t.nullable) NullL() else when (t.name) {
        "Int", "Short", "Byte" -> IntL(0, false); "Long" -> IntL(0, true); "UInt" -> IntL(0, false, true); "ULong" -> IntL(0, true, true)
        "Double" -> DblL(0.0); "Float" -> DblL(0.0, true); "Boolean" -> BoolL(false); "Char" -> CharL(0); else -> NullL()
    }

    /** `const val`s of objects and companions with literal values ("Obj.name" -> literal); uses do not initialize the object. */
    private val constVals = HashMap<String, E>()

    private fun inlineConsts(funs: MutableList<FunD>, classes: MutableList<ClassD>, globals: MutableList<VarS>) {
        if (constVals.isEmpty()) return
        val sub = Subst(emptyMap(), rw = { x -> if (x is MemberE && x.recv is NameE) constVals["${x.recv.n}.${x.n}"] else null })
        for (i in funs.indices) funs[i] = keepRecv(sub.fn(funs[i]), funs[i])
        for (i in globals.indices) globals[i] = sub.s(globals[i]) as VarS
        for (i in classes.indices) {
            val c = classes[i]
            val fields = c.fields.map { FieldD(it.name, it.type, it.isVar, it.init?.let { e -> sub.e(e) }, it.lateinit, it.modifier) }
            val inits = c.inits.map { if (it is FieldD) fields.first { f -> f.name == it.name } else sub.block(it as Block) }
            // A companion may invoke its own superclass constructor before its fields have been initialized.
            val params = c.ctorParams.map { p ->
                val value = p.default?.let { d ->
                    if (d is NameE && c.ctorParams.none { it.name == d.n })
                        constVals["${c.name}.${d.n}"] ?: d
                    else sub.e(d)
                }
                Param(p.name, p.type, value, p.vararg, p.ctx)
            }
            classes[i] = ClassD(c.name, fields, c.supers, c.methods.map { keepRecv(sub.fn(it), it) }, c.line, params, inits, c.superArgs?.map { sub.e(it) }, c.typeParams,
                c.enumEntries?.map { (n, a) -> n to a.map { sub.e(it) } }, c.isValue, c.superTypeArgs)
        }
    }

    /** Classes whose primary constructor is private. */
    private val privateConstructors = HashSet<String>()

    /**
     * `C(x)` as `C.invoke(x)` of the companion object where `C` has no constructor that could be meant: `C` is an
     * interface, or its constructor is private and the call is outside of `C`.
     */
    private fun callCompanions(funs: MutableList<FunD>, classes: MutableList<ClassD>, globals: MutableList<VarS>) {
        val called = companionOf.filter { (c, comp) -> (c in privateConstructors || classes.none { it.name == c }) && classes.any { o -> o.name == comp.first && o.methods.any { it.name == "invoke" } } }
        if (called.isEmpty()) return
        fun calls(names: Map<String, String>): Subst {
            lateinit var sub: Subst
            sub = Subst(emptyMap(), rw = { x ->
                val comp = ((x as? CallE)?.callee as? NameE)?.let { names[it.n] }
                // `F { }` of a functional interface makes an `F` of the lambda.
                if (comp == null || x.args.isEmpty() && x.lambda != null) null
                else CallE(MemberE(CallE(NameE("\$get\$$comp", line = x.line), emptyList(), emptyList(), null, line = x.line), "invoke", false, line = x.line),
                    x.typeArgs.map { sub.ty(it) }, x.args.map { sub.e(it) }, sub.blockN(x.lambda), line = x.line)
            })
            return sub
        }
        val all = called.mapValues { it.value.first }
        val outside = calls(all)
        for (i in funs.indices) funs[i] = keepRecv(outside.fn(funs[i]), funs[i])
        for (i in globals.indices) globals[i] = outside.s(globals[i]) as VarS
        for (i in classes.indices) {
            val c = classes[i]
            fun within(n: String) = c.name == all[n] || generateSequence(c.name) { nestedIn[it] }.any { it == n }
            classes[i] = copyClass(calls(all.filterKeys { !within(it) }), c, c.name)
        }
    }

    /** Classes, objects and interfaces declared inside class bodies, hoisted to the top level under their simple names. */
    private val hoisted = ArrayList<ClassD>()
    private val hoistedIfaces = ArrayList<InterfaceD>()
    /** Nested type name -> enclosing class. */
    private val nestedIn = HashMap<String, String>()
    /** Inner class name -> enclosing class (instances hold the outer instance in `outer$`). */
    private val innerOf = HashMap<String, String>()

    /** A nested or inner declaration in a class body; false if the next member is not one. */
    private fun nestedDecl(): Boolean {
        val outer = curClass ?: nestOwner?.takeIf { !(isId("inner")) }
        val save = p
        val inner = isId("inner") && t[p + 1].k == K.ID
        if (inner) next()
        val d: Any = when {
            isId("class") -> classDecl()
            isId("data") && t[p + 1].k == K.ID && t[p + 1].s == "class" -> { next(); dataClass(classDecl()) }
            isId("enum") && t[p + 1].k == K.ID && t[p + 1].s == "class" -> { next(); classDecl(true) }
            !inner && isId("object") && t[p + 1].k == K.ID -> { next(); objectDecl(ident()) }
            !inner && isId("data") && t[p + 1].k == K.ID && t[p + 1].s == "object" -> { p += 2; objectDecl(ident()) }
            !inner && isId("interface") -> interfaceDecl()
            else -> { p = save; return false }
        }
        if (outer == null) fail("nested declarations are only supported in classes, objects and interfaces", t[save])
        val name = if (d is ClassD) d.name else (d as InterfaceD).name
        if (name in nestedIn) fail("two nested classes named $name are not supported", t[save])
        nestedIn[name] = outer; NestedClasses.outer[name] = outer
        if (inner) innerOf[name] = outer
        if (d is ClassD) hoisted.add(d) else hoistedIfaces.add(d as InterfaceD)
        return true
    }

    /**
     * Resolves nested and inner classes after parsing: `Outer.Nested` becomes `Nested`; inner classes get an `outer$`
     * first property, their uses of the outer class's members go through it, and their constructor calls pass it.
     */
    private fun resolveNested(funs: MutableList<FunD>, classes: MutableList<ClassD>, ifaces: MutableList<InterfaceD>, globals: MutableList<VarS>) {
        if (nestedIn.isEmpty() && innerOf.isEmpty()) return
        val generic = InnerClasses(classes, innerOf)
        generic.run()
        val byName = classes.associateBy { it.name }
        val qualified = nestedIn.entries.associate { (n, o) -> "$o.$n" to TypeRef(n, emptyList(), false) }
        // An inner class extending its outer class (or one of its ancestors): an unqualified member name could mean the
        // inherited member or the outer instance's one; that is not told apart (qualified `this.x` / `this@Outer.x` is fine).
        for ((ic, o) in innerOf) {
            val outerChain = generateSequence(byName[o]) { c -> c.superClass?.let { byName[it] } }.toList()
            val chainNames = outerChain.map { it.name }.toSet()
            val icd = byName[ic] ?: continue
            if (generateSequence(icd.superClass) { s -> byName[s]?.superClass }.none { it in chainNames }) continue
            val members = outerChain.flatMap { c -> c.fields.map { it.name } + c.methods.map { it.name.removePrefix("\$prop\$") } + c.ctorParams.map { it.name } }.toSet() + innerOf.filterValues { it in chainNames }.keys
            val used = HashSet<String>(); localDeclNames(icd, used)
            if ((used - ownNames(icd)).any { it in members }) fail("inner class $ic extending its outer class is not supported")
        }
        fun names(c: ClassD) = c.fields.map { it.name }.toSet() + c.methods.map { it.name.removePrefix("\$prop\$") }
        // Inherited members count too, those of interfaces included.
        fun allNames(n: String, seen: HashSet<String> = HashSet()): Set<String> = if (!seen.add(n)) emptySet() else byName[n]?.let { c -> names(c) + c.supers.flatMap { allNames(it, seen) } }
            ?: ifaces.firstOrNull { it.name == n }?.let { i -> i.methods.map { it.name.removePrefix("\$prop\$") } + ifaceSupers[n].orEmpty().flatMap { allNames(it, seen) } }?.toSet() ?: emptySet()
        fun locals(f: FunD): Set<String> {
            val out = HashSet<String>(f.params.map { it.name })
            Subst(emptyMap(), srw = { x -> if (x is VarS) out.add(x.name); if (x is ForS) out.add(x.name); null }, rw = { x -> if (x is LambdaE) out.addAll(x.body.params); null }).fn(f)
            return out
        }
        /** The class or interface that [e] names, also through its owners (`A.B.C`). */
        fun typePath(e: E): String? = if (e is NameE) e.n.takeIf { n -> n in byName || n in nestedIn || ifaces.any { it.name == n } }
            else if (e is MemberE) e.n.takeIf { n -> nestedIn[n]?.let { it == typePath(e.recv) } == true } else null
        // ctx: class whose members are being rewritten (null for top-level functions).
        fun rewriter(ctx: String?, f: FunD?): Subst {
            val own = ctx?.let { allNames(it) } ?: emptySet()
            val outerName = ctx?.let { innerOf[it] }
            // The classes around this one, the innermost first, and in which of them (from 1) an unqualified name is a member.
            val outers = generateSequence(outerName) { innerOf[it] }.toList()
            val outerNames = HashMap<String, Int>()
            outers.forEachIndexed { i, o -> for (n in allNames(o)) if (n !in outerNames) outerNames[n] = i + 1 }
            outerNames.keys.removeAll(own + (f?.let { locals(it) } ?: emptySet()))
            fun outerRef(line: Int, level: Int = 1): E = NameE("outer\$", line = line).let { o -> (1 until level).fold(o as E) { r, _ -> MemberE(r, "outer\$", false, line = line) } }
            lateinit var sub: Subst
            sub = Subst(qualified, rw = { x ->
                when {
                    x is MemberE && typePath(x) != null -> NameE(x.n, line = x.line)
                    // `A::Inner` / `a::Inner`: constructor reference of an inner class, as a lambda (the outer instance first when unbound).
                    x is UnE && x.op == UnOp.REF && x.e is NameE && x.ref!! in innerOf && byName[x.ref] != null -> {
                        val n = x.ref
                        val ps = byName.getValue(n).ctorParams.filter { it.name != "outer\$" }
                        val unbound = innerOf[n] == x.e.n
                        val names = (if (unbound) listOf("rp\$o") else emptyList()) + ps.indices.map { "rp\$$it" }
                        val types = (if (unbound) listOf(TypeRef(x.e.n, emptyList(), false)) else emptyList()) + ps.map { it.type }
                        val recv: E = if (unbound) NameE("rp\$o") else x.e
                        val call = CallE(MemberE(recv.also { it.line = x.line }, n, false, line = x.line), emptyList(), ps.indices.map { NameE("rp\$$it", line = x.line) }, null, line = x.line)
                        sub.e(LambdaE(Block(listOf(ExprS(call, line = x.line)), names, types), line = x.line))
                    }
                    // `A::Nested`: constructor reference of a nested (not inner) class.
                    x is UnE && x.op == UnOp.REF && x.e is NameE && x.ref!!.let { n -> nestedIn[n] == x.e.n && n !in innerOf } -> UnE(UnOp.REF, NullL(), x.ref, line = x.line)
                    x is NameE && x.n.startsWith("this@") -> {
                        val l = x.n.removePrefix("this@")
                        if (l == ctx) NameE("\$self", line = x.line) else if (l in outers) outerRef(x.line, outers.indexOf(l) + 1) else fail("unknown label this@$l")
                    }
                    x is NameE && x.n in outerNames -> MemberE(outerRef(x.line, outerNames.getValue(x.n)), x.n, false, line = x.line)
                    x is CallE && x.callee is NameE && x.callee.n in innerOf -> {
                        val o = innerOf.getValue(x.callee.n)
                        val ref: E = if (o == ctx) NameE("this", line = x.line) else if (o in outers) outerRef(x.line, outers.indexOf(o) + 1) else fail("inner class ${x.callee.n} needs an outer instance")
                        CallE(x.callee, x.typeArgs, listOf(ref) + x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line)
                    }
                    x is CallE && x.callee is MemberE && x.callee.n in innerOf && x.callee.safe -> fail("safe call of an inner class constructor is not supported")
                    x is CallE && x.callee is MemberE && x.callee.n in innerOf && !(x.callee.recv is NameE && x.callee.recv.n in byName) ->
                        CallE(NameE(x.callee.n, line = x.line), x.typeArgs, listOf(sub.e(x.callee.recv)) + x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line)
                    x is CallE && x.callee is NameE && x.callee.n in outerNames ->
                        CallE(MemberE(outerRef(x.line, outerNames.getValue(x.callee.n)), x.callee.n, false, line = x.line), x.typeArgs, x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line)
                    else -> null
                }
            })
            return sub
        }
        for (i in ifaces.indices) ifaces[i] = ifaces[i].let { d -> InterfaceD(d.name, d.methods.map { keepRecv(rewriter(null, it).fn(it), it) }, d.line, d.typeParams, d.supers) }
        for (i in globals.indices) globals[i] = rewriter(null, null).s(globals[i]) as VarS
        for (i in funs.indices) funs[i] = keepRecv(rewriter(null, funs[i]).fn(funs[i]), funs[i])
        for (i in classes.indices) {
            val c = classes[i]
            val ms = c.methods.map { keepRecv(rewriter(c.name, it).fn(it), it) }
            val sub = rewriter(c.name, null)
            val fields = c.fields.map { FieldD(it.name, it.type?.let { t -> sub.ty(t) }, it.isVar, it.init?.let { e -> sub.e(e) }, it.lateinit, it.modifier) }
            val inits = c.inits.map { if (it is FieldD) fields.first { f -> f.name == it.name } else sub.block(it as Block) }
            val o = innerOf[c.name]
            val of = if (o != null) listOf(FieldD("outer\$", TypeRef(o, generic.args(o), false), false)) else emptyList()
            val op = if (o != null) listOf(Param("outer\$", TypeRef(o, generic.args(o), false))) else emptyList()
            classes[i] = ClassD(c.name, of + fields, c.supers.map { qualified[it]?.name ?: it }, ms, c.line, op + c.ctorParams.map { Param(it.name, sub.ty(it.type), it.default?.let { d -> sub.e(d) }, it.vararg, it.ctx) }, inits, c.superArgs?.map { sub.e(it) }, c.typeParams,
                c.enumEntries?.map { (n, a) -> n to a.map { sub.e(it) } }, c.isValue, c.superTypeArgs)
        }
    }
    /** Receivers with operator extensions in the Kotlin library (`String?.plus`, `Collection.plus`, ...). */
    private val LIB_OP_RECEIVERS = setOf("Any", "String", "CharSequence", "Iterable", "Collection", "List", "MutableList", "Set", "MutableSet",
        "Map", "MutableMap", "Array", "Sequence", "MutableCollection", "Comparable")
    private val PRIMITIVE_NAMES = setOf("Int", "Long", "Short", "Byte", "Char", "Boolean", "Double", "Float", "UInt", "ULong", "UShort", "UByte")
    private val OPERATOR_NAMES = setOf("plus", "minus", "times", "div", "rem", "mod", "rangeTo", "rangeUntil", "compareTo", "equals",
        "contains", "get", "set", "invoke", "inc", "dec", "not", "unaryMinus", "unaryPlus", "plusAssign", "minusAssign",
        "timesAssign", "divAssign", "remAssign", "iterator", "hasNext", "next", "getValue", "setValue", "provideDelegate")

    /** Set when the parser saw a local declaration; [liftLocals] does nothing otherwise. */
    private var sawLocal = false
    /** Counter for fresh names of lifted local declarations. */
    private var localN = 0

    /** Names a function declares: parameters, local `val`/`var`s, `for` variables and lambda parameters. */
    private fun localsOf(f: FunD): Set<String> {
        val out = HashSet<String>(f.params.map { it.name })
        Subst(emptyMap(), srw = { x -> if (x is VarS) out.add(x.name); if (x is ForS) out.add(x.name); null },
            rw = { x -> ((x as? LambdaE)?.body ?: (x as? CallE)?.lambda)?.let { if (it.params.isEmpty()) out.add("it") else out.addAll(it.params) }; null }).fn(f)
        return out
    }

    /** Whether the code of [f], its local declarations included, names the type [n]. */
    private fun namesType(f: FunD, n: String): Boolean {
        var hit = false
        val seen = object : AbstractMap<String, TypeRef>() {
            override val entries: Set<Map.Entry<String, TypeRef>> get() = emptySet()
            override fun get(key: String): TypeRef? { if (key == n) hit = true; return null }
        }
        lateinit var s: Subst
        s = Subst(seen, srw = { x -> when (val d = (x as? LocalDeclS)?.d) { is ClassD -> { eachBody(d) { s.fn(it) }; d.fields.forEach { it.type?.let { t -> s.ty(t) } } }; is FunD -> s.fn(d) }; null })
        s.fn(f)
        return hit
    }

    /** Declared or literal-evident type of the parameter or local `val` [n] of [f]; null if unknown. */
    private fun localType(f: FunD, n: String): TypeRef? {
        f.params.firstOrNull { it.name == n }?.let { return it.type }
        var t: TypeRef? = null; var seen = 0
        fun r(x: String) = TypeRef(x, emptyList(), false)
        Subst(emptyMap(), srw = { x ->
            if (x is VarS && x.name == n) {
                seen++
                t = x.type ?: when (val i = x.init) {
                    is StrL -> r("String"); is BoolL -> r("Boolean"); is CharL -> r("Char"); is DblL -> r(if (i.f32) "Float" else "Double")
                    is IntL -> if (i.unsigned) null else r(if (i.long) "Long" else "Int")
                    else -> null
                }
            }
            null
        }).fn(f)
        return if (seen == 1) t else null
    }

    /** Names used in [f] (also as callees and `::name` references), including inside its local declarations. */
    private fun usedNames(f: FunD, out: MutableSet<String> = HashSet()): MutableSet<String> {
        lateinit var sub: Subst
        sub = Subst(emptyMap(), rw = { x ->
            if (x is NameE) out.add(x.n)
            // `s.f(1)` with a local `val f: String.(Int) -> T`.
            if (x is CallE && x.callee is MemberE && x.callee.n in receiverFunLocals) out.add(x.callee.n)
            if (x is UnE && x.op == UnOp.REF) out.add(x.ref!!)
            null
        }, srw = { x -> if (x is LocalDeclS) localDeclNames(x.d, out); null })
        sub.fn(f)
        return out
    }

    private fun localDeclNames(d: Any, out: MutableSet<String>) {
        when (d) {
            is FunD -> usedNames(d, out)
            is InterfaceD -> d.methods.forEach { usedNames(it, out) }
            is ClassD -> {
                d.methods.forEach { usedNames(it, out) }
                val sub = Subst(emptyMap(), rw = { x -> if (x is NameE) out.add(x.n); if (x is UnE && x.op == UnOp.REF) out.add(x.ref!!); null },
                    srw = { x -> if (x is LocalDeclS) localDeclNames(x.d, out); null })
                d.fields.forEach { it.init?.let { e -> sub.e(e) } }
                d.inits.forEach { if (it is Block) sub.block(it) }
                d.superArgs?.forEach { sub.e(it) }
                d.ctorParams.forEach { it.default?.let { e -> sub.e(e) } }
            }
        }
    }

    /** Names assigned anywhere in [f] (`x = ...`, `x += ...`, `x++`), including in its local declarations. */
    private fun assignedNames(f: FunD, out: MutableSet<String> = HashSet()): MutableSet<String> {
        Subst(emptyMap(), rw = { x -> if (x is PostIncE && x.target is NameE) out.add(x.target.n); null }, srw = { x ->
            when {
                x is AssignS && x.target is NameE -> out.add(x.target.n)
                x is IncS && x.target is NameE -> out.add(x.target.n)
                x is LocalDeclS && x.d is FunD -> assignedNames(x.d, out)
                x is LocalDeclS && x.d is ClassD -> out.addAll(x.d.methods.flatMap { assignedNames(it) } - ownNames(x.d))
            }
            null
        }).fn(f)
        return out
    }

    /** Local names of [f] that are only declared with `val`: `xs += 1` on one of them changes the list, not the variable. */
    private fun valNames(f: FunD): Set<String> {
        val vals = HashSet<String>(); val vars = HashSet<String>()
        Subst(emptyMap(), srw = { x -> if (x is VarS) (if (x.isVar) vars else vals).add(x.name); null }).fn(f)
        return vals - vars
    }

    /** Names a class declares itself (properties, constructor parameters, methods and their locals). */
    private fun ownNames(c: ClassD): Set<String> =
        c.fields.map { it.name }.toSet() + c.ctorParams.map { it.name } + c.methods.flatMap { listOf(it.name.removePrefix("\$prop\$")) + localsOf(it) } + c.name

    /**
     * Lifts local declarations ([LocalDeclS]) out of function and method bodies:
     * - a local function that captures no local variable becomes a top-level function (inside a method: a method of
     *   the same class), renamed when its name is taken; calls and `::f` references in the enclosing body follow;
     * - a local function that captures local variables becomes a local `val` holding a lambda (closures capture values
     *   and box captured `var`s, see `boxCapturedVars`); such a function cannot be recursive, generic, an extension,
     *   or have default or vararg parameters;
     * - local classes, objects and interfaces become top-level declarations (renamed when the name is taken); they must
     *   not capture local variables.
     */
    private fun liftLocals(funs: MutableList<FunD>, classes: MutableList<ClassD>, ifaces: MutableList<InterfaceD>, globals: MutableList<VarS>) {
        if (!sawLocal) return
        val globalNames = globals.map { it.name }
        // A lifted function keeping a top-level property's name would shadow that property everywhere else.
        val taken = HashSet(globalNames)
        funs.forEach { taken.add(it.name) }; classes.forEach { taken.add(it.name) }; ifaces.forEach { taken.add(it.name) }
        // Extension operators by `name|receiver`: a lifted local operator extension must not clash with one of them.
        val extOps = funs.mapNotNullTo(HashSet()) { g -> g.recv?.let { "${g.name}|${it.name}" } }
        fun fresh(n: String, extra: Set<String> = emptySet()): String {
            if (n !in taken && n !in extra) { taken.add(n); LiftedLocals.names.add(n); return n }
            while (true) { val m = "$n\$l${localN++}"; if (m !in taken && m !in extra) { taken.add(m); LiftedLocals.names.add(m); return m } }
        }
        // Lifts the local declarations directly inside [f0]; returns the rewritten function. [owner]: class of a method.
        val methodNames: Set<String> by lazy { classes.flatMap { c -> c.methods.map { it.name.removePrefix("\$prop\$") } + c.fields.map { it.name } }.toSet() + ifaces.flatMap { i -> i.methods.map { it.name.removePrefix("\$prop\$") } } }
        /**
         * A local class in a lambda calling methods it does not declare and no function or local provides
         * (`yield(x)`): calls on the lambda's receiver, kept as `$othisN` (the class captures it as a property of
         * the class's extra type parameter `R$$othisN`, so its type comes from the construction).
         */
        fun recvClasses(f: FunD): FunD {
            if (RecvLocalClasses.map.isEmpty()) return f
            val known = HashSet<String>(); funs.forEach { known.add(it.name) }; classes.forEach { known.add(it.name) }; known.addAll(localsOf(f))
            Subst(emptyMap(), srw = { x -> if (x is LocalDeclS) when (val d = x.d) { is FunD -> known.add(d.name); is ClassD -> known.add(d.name); is InterfaceD -> known.add(d.name) }; null }).fn(f)
            val used = HashSet<String>()
            // The call each local class's lambda is passed to (`build { class L ... }` -> "build").
            val lambdaOf = HashMap<String, String>()
            Subst(emptyMap(), rw = { y ->
                if (y is CallE && y.callee is NameE) (listOfNotNull(y.lambda) + y.args.mapNotNull { (it as? LambdaE)?.body }).forEach { lb ->
                    lb.stmts.forEach { st -> ((st as? LocalDeclS)?.d as? ClassD)?.let { lambdaOf["${it.name}@${it.line}"] = y.callee.n } } }
                null
            }).fn(f)
            /**
             * A class naming itself (`yield(Local())`, `yield(this)`, `val a: Local`) is the builder's type argument:
             * a generic capture would be the infinite `Local<Buildee<Local<...>>>`, so the receiver is captured with
             * the callee's receiver type over the class (`fun <FT> build(i: Buildee<FT>.() -> Unit)` -> `Buildee<L>`).
             */
            fun selfCapType(d: ClassD): TypeRef? {
                var self = false
                val seen = object : AbstractMap<String, TypeRef>() {
                    override val entries: Set<Map.Entry<String, TypeRef>> get() = emptySet()
                    override fun get(key: String): TypeRef? { if (key == d.name) self = true; return null }
                }
                val probe = Subst(seen, rw = { y ->
                    if ((y is NameE && y.n == d.name) || (y is CallE && y.callee is NameE && y.callee.n == d.name) || (y is CallE && y.args.any { (it as? NameE)?.n == "this" })) self = true
                    null })
                d.methods.forEach { probe.fn(it) }; d.inits.forEach { if (it is Block) probe.block(it) }; d.fields.forEach { fd -> fd.init?.let { probe.e(it) }; fd.type?.let { probe.ty(it) } }
                if (!self) return null
                val callee = funs.firstOrNull { it.name == lambdaOf["${d.name}@${d.line}"] } ?: return null
                if (callee.typeParams.size != 1) return null
                val rt = callee.params.lastOrNull()?.type?.takeIf { it.name == "\$FnR" }?.args?.firstOrNull() ?: return null
                if (rt.args.none { it.name == callee.typeParams[0] }) return null
                return Subst(mapOf(callee.typeParams[0] to TypeRef(d.name, emptyList(), false))).ty(rt)
            }
            val g0 = Subst(emptyMap(), srw = { x ->
                val d = (x as? LocalDeclS)?.d as? ClassD
                val n = d?.let { RecvLocalClasses.map["${it.name}@${it.line}"] }
                if (d == null || n == null || d.typeParams.any { it.startsWith("R\$") }) null else {
                    val called = HashSet<String>()
                    val probe = Subst(emptyMap(), rw = { y -> if (y is CallE && y.callee is NameE) called.add(y.callee.n); null })
                    d.methods.forEach { probe.fn(it) }; d.inits.forEach { if (it is Block) probe.block(it) }; d.fields.forEach { fd -> fd.init?.let { probe.e(it) } }
                    val rc = (called - ownNames(d) - known).filter { it in methodNames }.toSet()
                    if (rc.isEmpty()) null else { used.add(n)
                        val sub = Subst(emptyMap(), rw = { y -> if (y is CallE && y.callee is NameE && y.callee.n in rc)
                            CallE(MemberE(NameE(n, line = y.line), y.callee.n, false, line = y.line), y.typeArgs, y.args, y.lambda, line = y.line) else null })
                        val c = copyClass(sub, d, d.name)
                        val st = selfCapType(d)
                        if (st != null) RecvLocalClasses.capType[n] = st
                        LocalDeclS(ClassD(c.name, c.fields, c.supers, c.methods, d.line, c.ctorParams, c.inits, c.superArgs, if (st != null) c.typeParams else c.typeParams + "R\$$n", c.enumEntries, c.isValue, c.superTypeArgs), line = x.line)
                    }
                }
            }).fn(f)
            // `val $othisN = this` added for a class that turned out not to use the receiver: dropped (the lambda may
            // have no `this`).
            val g = Subst(emptyMap(), srw = { x -> if (x is VarS && x.name in RecvLocalClasses.implicitOnly && x.name !in used) ExprS(BoolL(true), line = x.line) else null }).fn(g0)
            return FunD(g.name, g.params, g.ret, g.body, g.exprBody, g.line, f.typeParams, f.recv, isSuspend = g.isSuspend)
        }
        fun selfType(c: ClassD) = TypeRef(c.name, c.typeParams.map { TypeRef(it, emptyList(), false) }, false)
        // Lifting uses a single map per function. Give shadowed declarations distinct keys
        // while their lexical blocks and the order in which they become visible still exist.
        fun scopeLocals(f: FunD, repeated: Set<String>): FunD {
            var visible = emptyMap<String, String>()
            val scoped = object : Subst(emptyMap()) {
                override val rw: (E) -> E? = { x ->
                    when {
                        x is NameE -> visible[x.n]?.let { NameE(it, line = x.line) }
                        x is UnE && x.op == UnOp.REF && x.e is NullL ->
                            visible[x.ref]?.let { UnE(UnOp.REF, x.e, it, line = x.line) }
                        else -> null
                    }
                }
                override fun fn(f: FunD): FunD {
                    val outer = visible
                    visible = visible - f.params.map { it.name }.toSet()
                    return super.fn(f).also { visible = outer }
                }
                override fun block(b: Block, declared: String?): Block {
                    val outer = visible
                    visible = visible - b.params.toSet() - listOfNotNull(declared).toSet()
                    val here = HashSet<String>()
                    val stmts = b.stmts.map { st ->
                        val d = (st as? LocalDeclS)?.d
                        when {
                            d is FunD -> {
                                if (d.name in repeated && here.add(d.name)) {
                                    if (d.recv != null)
                                        throw CompileError("line ${d.line}: shadowed local extension '${d.name}' is not supported")
                                    visible = visible + (d.name to "${d.name}\$scope${localN++}")
                                }
                                LocalDeclS(copyFun(fn(d), d, visible[d.name] ?: d.name), line = st.line)
                            }
                            d is ClassD -> {
                                val around = visible
                                visible = visible - ownNames(d)
                                LocalDeclS(copyClass(this, d, d.name), line = st.line).also { visible = around }
                            }
                            else -> s(st).also { if (st is VarS) visible = visible - st.name }
                        }
                    }
                    visible = outer
                    return Block(stmts, b.params, b.paramTypes)
                }
            }
            return copyFun(scoped.fn(f), f)
        }
        fun lift(f0: FunD, owner: ClassD?, newMethods: MutableList<FunD>): FunD {
            var f = recvClasses(OuterMembers(classes, ifaces, { ifaceSupers[it].orEmpty() }, innerOf, { companionOf[it]?.first }, funs).rewrite(f0, owner))
            val tps = owner?.typeParams.orEmpty() + f0.typeParams
            var anonymousIndex = 0
            while (true) {
                val decls = ArrayList<Any>()
                Subst(emptyMap(), srw = { x -> if (x is LocalDeclS) decls.add(x.d); null }).fn(f)
                if (decls.isEmpty()) return f
                val seen = HashSet<String>()
                if (decls.any { it is FunD && !seen.add(it.name) }) {
                    // Overloads in one block share a binding. Only separate blocks need distinct names.
                    seen.clear()
                    val shadowed = HashSet<String>()
                    object : Subst(emptyMap()) {
                        override fun block(b: Block, declared: String?): Block {
                            val names = b.stmts.mapNotNull { ((it as? LocalDeclS)?.d as? FunD)?.name }.toSet()
                            for (name in names) if (!seen.add(name)) shadowed.add(name)
                            return super.block(b, declared)
                        }
                    }.fn(f)
                    if (shadowed.isNotEmpty()) {
                        f = scopeLocals(f, shadowed)
                        continue
                    }
                }
                val outer = if (owner != null) localsOf(f) + OUTER_SELF else localsOf(f)
                val vals = valNames(f)
                val assigned = assignedNames(f) - vals
                // A local `var` captured by a local class and assigned anywhere is shared through a `$Ref` cell:
                // `var x = e` -> `val x = $Ref(e)`, uses `x` -> `x.v`; the class then captures the cell by value.
                val refVars = HashMap<String, TypeRef>()
                for (d in decls) if (d is ClassD && d.enumEntries == null && d.superClass == null && d.methods.none { it.name == "\$equals" }) {
                    // (With a superclass, its constructor may call an override before the captured cell is stored.)
                    val used = HashSet<String>(); localDeclNames(d, used)
                    val assignedIn = HashSet<String>(); d.methods.forEach { assignedNames(it, assignedIn) }; assignedIn -= vals
                    for (c in used - ownNames(d)) if (c in outer && c !in f.params.map { it.name } && (c in assigned || c in assignedIn)) {
                        val t = localType(f, c) ?: continue
                        refVars[c] = t
                    }
                }
                for (d in decls) if (d is FunD && needsCapLift(d, outer)) {
                    for (c in usedNames(d) - localsOf(d) - d.name) if (c in outer && c !in f.params.map { it.name } && c in assigned) {
                        val t = localType(f, c) ?: continue
                        refVars[c] = t
                    }
                }
                if (refVars.isNotEmpty()) {
                    // Shadowing (lambda parameters, a local declaration's own names) would be rewritten too: not supported.
                    val lamParams = HashSet<String>()
                    Subst(emptyMap(), rw = { x -> when (x) { is LambdaE -> lamParams.addAll(x.body.params.ifEmpty { listOf("it") }); is CallE -> x.lambda?.let { lamParams.addAll(it.params.ifEmpty { listOf("it") }) }; else -> {} }; null }).fn(f)
                    refVars.keys.removeAll { it in lamParams || decls.any { d -> (d is ClassD && it in ownNames(d)) || (d is FunD && (it in localsOf(d) || d.params.any { p -> p.name == it })) || d is InterfaceD } }
                }
                if (refVars.isNotEmpty()) {
                    LiftedLocals.usesRef = true
                    lateinit var bx: Subst
                    bx = Subst(emptyMap(), rw = { x -> if (x is NameE && x.n in refVars) MemberE(NameE(x.n, line = x.line), "v", false, line = x.line) else null }, srw = { x ->
                        when {
                            x is VarS && x.isVar && x.name in refVars -> {
                                val t = refVars.getValue(x.name)
                                VarS(x.name, false, TypeRef("\$Ref", listOf(t), false), CallE(NameE("\$Ref", line = x.line), listOf(t), listOf(bx.e(x.init)), null, line = x.line), line = x.line)
                            }
                            x is LocalDeclS && x.d is ClassD -> LocalDeclS(copyClass(bx, x.d, x.d.name), line = x.line)
                            x is LocalDeclS && x.d is FunD -> LocalDeclS(copyFun(bx.fn(x.d), x.d), line = x.line)
                            else -> null
                        }
                    })
                    f = copyFun(bx.fn(f), f)
                    continue
                }
                val rename = HashMap<String, String>()
                // Lifted local functions renamed away from a top-level property of the same name.
                val propClash = HashMap<String, FunD>()
                val types = HashMap<String, TypeRef>()
                val asLambda = HashSet<FunD>()
                val capCls = HashMap<String, List<Pair<String, TypeRef>>>()
                val genTps = HashMap<String, List<String>>()
                // Type parameters of the lifted classes whose captured values have no declared type; constructions infer them.
                val capTps = HashMap<String, MutableList<String>>()
                val genFunTps = HashMap<String, List<String>>()
                val capFun = HashMap<String, List<Pair<String, TypeRef>>>()
                val ownerNames = owner?.let { o -> o.methods.map { it.name } + newMethods.map { it.name } }?.toSet() ?: emptySet()
                for (d in decls) when (d) {
                    is FunD -> {
                        val caps = usedNames(d) - localsOf(d) - d.name
                        // An anonymous function stays a closure when lifting would break its `::$afN` reference: as a
                        // method a `fun R.()` becomes an extension member of the class, which `R::$afN` cannot name, and
                        // over the enclosing type parameters it becomes generic, which references cannot instantiate.
                        val anonClosure = d.name.startsWith("\$af") &&
                            ((owner != null && d.recv != null) || (f.typeParams.isNotEmpty() && mentionsTypeParams(d, f.typeParams)))
                        // A non-capturing local operator extension is lifted under its own name (operator syntax finds it
                        // by name) and so is visible program-wide. That only changes code outside its scope where Kotlin
                        // would pick another extension (members always win), so receivers with library operator
                        // extensions, type parameters and clashes with other extension operators are refused.
                        if (d.recv != null && d.name in OPERATOR_NAMES) {
                            val r = d.recv
                            // Function types erase nullable primitives (`(Int?) -> Int` takes an Int), so an `Int?` operator
                            // next to lambdas could miss its operands and fall back to the built-in operator: refused.
                            var lambdas = false
                            if (r.nullable && r.name in PRIMITIVE_NAMES) Subst(emptyMap(), rw = { x -> if (x is LambdaE || (x is CallE && x.lambda != null)) lambdas = true; null }).fn(f)
                            val why = when {
                                caps.any { it in outer } -> "capturing local variables"
                                r.name in d.typeParams || r.name in f.typeParams -> "on a type parameter"
                                r.name in LIB_OP_RECEIVERS -> "on a receiver with library operator extensions"
                                lambdas -> "on a nullable primitive next to lambdas"
                                !extOps.add("${d.name}|${r.name}") || d.name in ownerNames || "mext\$${d.name}" in ownerNames -> "clashing with another declaration"
                                else -> null
                            }
                            if (why != null) throw CompileError("line ${d.line}: local operator extension functions $why are not supported")
                            taken.add(d.name); LiftedLocals.names.add(d.name)
                            rename[d.name] = d.name
                        } else if (caps.none { it in outer } && !anonClosure) {
                            rename[d.name] = fresh(d.name, ownerNames)
                            if (d.name in globalNames) propClash[d.name] = d
                            // A non-generic local function of a generic function that mentions its type parameters
                            // is lifted generic over them; calls pass them as type arguments.
                            if (f.typeParams.isNotEmpty() && d.typeParams.isEmpty() && mentionsTypeParams(d, f.typeParams)) genFunTps[d.name] = f.typeParams
                        } else if (needsCapLift(d, outer)) {
                            // Recursive, generic or vararg capturing local function: lifted with the captured values as
                            // leading parameters (captured `var`s were boxed into `$Ref` cells above); calls pass them.
                            val capd = caps.filter { it in outer }.sorted()
                            if (capd.any { it in assigned }) throw CompileError("line ${d.line}: local functions that capture local variables cannot be generic, recursive or have vararg parameters here (captured var '${capd.first { it in assigned }}')")
                            if (f.typeParams.isNotEmpty() && mentionsTypeParams(d, f.typeParams)) throw CompileError("line ${d.line}: capturing local functions using the enclosing function's type parameters are not supported")
                            // Only the backend knows the type of `val c = compute()`: a type parameter that every call infers from the value.
                            capFun[d.name] = capd.map { c -> c to (localType(f, c) ?: TypeRef("$CAPTURED$c", emptyList(), false)) }
                            rename[d.name] = fresh(d.name, ownerNames)
                        } else {
                            if (d.name in usedNames(d)) throw CompileError("line ${d.line}: recursive local functions that capture local variables are not supported")
                            if (d.typeParams.isNotEmpty() || d.params.any { it.vararg } || (d.recv != null && d.name in OPERATOR_NAMES))
                                throw CompileError("line ${d.line}: local functions that capture local variables cannot be generic, operator extensions or have vararg parameters")
                            asLambda.add(d)
                        }
                    }
                    is ClassD, is InterfaceD -> {
                        val used = HashSet<String>(); localDeclNames(d, used)
                        val own = if (d is ClassD) ownNames(d) else (d as InterfaceD).methods.flatMap { localsOf(it) + it.name }.toSet()
                        val caps = used - own
                        val capd = caps.filter { it in outer }.sorted()
                        if (capd.isNotEmpty()) {
                            fun no(): Nothing = throw CompileError("line ${if (d is ClassD) d.line else (d as InterfaceD).line}: local classes that capture local variables are not supported ('${capd.first()}')")
                            // Captured `val`s become leading constructor properties of the lifted class; every
                            // construction passes the current values. Captured `var`s, data classes, objects,
                            // interfaces and superclasses of other local classes are not supported.
                            // Assignments inside the class's own methods count too (a captured `var` must be shared, not copied).
                            val assignedIn = HashSet<String>(); if (d is ClassD) d.methods.forEach { assignedNames(it, assignedIn) }; assignedIn -= vals
                            if (d !is ClassD || capd.any { it in assigned || it in assignedIn } || d.methods.any { it.name == "\$equals" } || d.enumEntries != null) no()
                            if (decls.any { o -> o is ClassD && o !== d && d.name in o.supers }) no()
                            // A member inherited from a superclass would shadow the captured value: not supported.
                            fun inherited(c: ClassD, seen: Int = 0): Set<String> = if (seen > 20) emptySet() else
                                c.supers.flatMap { sn -> (classes + decls.filterIsInstance<ClassD>()).filter { it.name == sn }.flatMap { sc -> sc.fields.map { it.name } + sc.ctorParams.map { it.name } + sc.methods.map { it.name.removePrefix("\$prop\$") } + inherited(sc, seen + 1) } }.toSet()
                            val body = HashSet<String>(); localDeclNames(ClassD(d.name, d.fields, d.supers, d.methods, d.line, d.ctorParams, d.inits, null, d.typeParams), body)
                            if (capd.any { it in body && it in inherited(d) }) no()
                            // An untyped capture (e.g. the lambda receiver `$othisN`) takes the declared type of a property or
                            // getter that is just that name (`val p: T = this@build`, `val p: T get() = this@build`).
                            fun usageType(c: String): TypeRef? =
                                d.fields.firstOrNull { it.type != null && (it.init as? NameE)?.n == c }?.type
                                    ?: d.methods.firstOrNull { it.ret != null && it.params.isEmpty() && ((it.exprBody as? NameE)?.n == c || ((it.body?.stmts?.singleOrNull() as? RetS)?.e as? NameE)?.n == c) }?.ret
                            // A value whose type is not written down (a lambda parameter, `val x = f()`): the class is generic over
                            // it, so constructing it with the value tells the type.
                            fun inferred(c: String): TypeRef {
                                if (d.typeParams.any { !it.startsWith("R\$") } || namesType(f, d.name)) no()
                                val tp = "U\$$c"
                                capTps.getOrPut(d.name) { ArrayList() }.add(tp)
                                return TypeRef(tp, emptyList(), false)
                            }
                            capCls[d.name] = capd.map { c -> c to ((if (c == OUTER_SELF) selfType(owner!!) else localType(f, c)) ?: usageType(c) ?: d.typeParams.firstOrNull { it == "R\$$c" }?.let { TypeRef(it, emptyList(), false) } ?: RecvLocalClasses.capType[c] ?: inferred(c)) }
                        }
                        val n = if (d is ClassD) d.name else (d as InterfaceD).name
                        val nn = fresh(n)
                        val suffix = if (n.startsWith("\$anon")) (++anonymousIndex).toString() else n
                        compilationContext.localClassNames[nn] = "${f0.name}\$$suffix"
                        // A local class of a generic function that mentions its type parameters becomes generic over
                        // them; constructions pass them as type arguments (substituted when the function is monomorphized).
                        if (d is ClassD && tps.isNotEmpty() && d.typeParams.isEmpty() && d.enumEntries == null) {
                            var hit = false
                            val probe = object : AbstractMap<String, TypeRef>() {
                                override val entries: Set<Map.Entry<String, TypeRef>> get() = emptySet()
                                override fun get(key: String): TypeRef? { if (key in tps) hit = true; return null }
                            }
                            copyClass(Subst(probe), d, d.name)
                            capCls[d.name]?.forEach { (_, t) -> Subst(probe).ty(t) }
                            d.superTypeArgs.values.flatten().forEach { Subst(probe).ty(it) }
                            if (hit && n in capTps) capTps.getValue(n).addAll(0, tps) else if (hit) genTps[n] = tps
                        }
                        val gargs = genTps[n]?.map { TypeRef(it, emptyList(), false) } ?: emptyList()
                        if (nn != n || gargs.isNotEmpty()) { rename[n] = nn; types[n] = TypeRef(nn, gargs, false) }
                    }
                }
                val inLambdaFns = ArrayList<Any>()
                for (d in asLambda) Subst(emptyMap(), srw = { x -> if (x is LocalDeclS) inLambdaFns.add(x.d); null }).fn(d)
                // Closures of capturing local functions: extension receivers become the first parameter (`r.f(a)` ->
                // `f(r, a)`), omitted trailing default arguments are filled in at each positional call.
                val lamFns = asLambda.associateBy { it.name }
                fun lamArgs(g: FunD, args: List<E>, line: Int): List<E>? {
                    if (args.any { it is NamedE } || args.size > g.params.size) return null
                    val miss = g.params.drop(args.size)
                    if (miss.any { it.default == null }) return null
                    return args + miss.map { it.default!! }
                }
                lateinit var sub: Subst
                sub = Subst(types, rw = { x ->
                    when {
                        x is CallE && x.callee is NameE && x.callee.n in capFun ->
                            CallE(NameE(rename.getValue(x.callee.n), line = x.callee.line), x.typeArgs.also { ts ->
                                if (ts.isNotEmpty()) capFun.getValue(x.callee.n).firstOrNull { it.second.name.startsWith(CAPTURED) }?.let { (c, _) -> throw CompileError("line ${x.line}: cannot infer the type of captured '$c'") }
                            }.map { sub.ty(it) },
                                capFun.getValue(x.callee.n).map { (c, _) -> NameE(c, line = x.line) } + x.args.map { sub.e(it) },
                                x.lambda?.let { sub.block(it) }, line = x.line)
                        x is UnE && x.op == UnOp.REF && x.e is NullL && x.ref!! in capFun -> {
                            // The reference of a lifted function carries the captured values: a lambda that passes them.
                            val d = decls.first { it is FunD && it.name == x.ref } as FunD
                            if (d.typeParams.isNotEmpty() || d.recv != null || d.params.any { it.vararg }) throw CompileError("line ${x.line}: references to generic or vararg capturing local functions are not supported")
                            val ps = d.params.map { "\$ref\$${it.name}" }
                            val call = CallE(NameE(rename.getValue(d.name), line = x.line), emptyList(), (capFun.getValue(d.name).map { it.first } + ps).map { NameE(it, line = x.line) }, null, line = x.line)
                            LambdaE(Block(listOf(ExprS(call, line = x.line)), ps, d.params.map { sub.ty(it.type) }), line = x.line)
                        }
                        x is CallE && x.lambda == null && x.callee is MemberE && !x.callee.safe && lamFns[x.callee.n]?.recv != null && x.callee.n !in ownerNames ->
                            lamArgs(lamFns.getValue(x.callee.n), x.args, x.line)?.let { a ->
                                CallE(NameE(x.callee.n, line = x.line), emptyList(), (listOf(x.callee.recv) + a).map { sub.e(it) }, null, line = x.line) }
                        x is CallE && x.lambda == null && x.callee is NameE && lamFns[x.callee.n]?.let { it.recv == null && x.args.size < it.params.size } == true ->
                            lamArgs(lamFns.getValue(x.callee.n), x.args, x.line)?.let { a ->
                                CallE(x.callee, emptyList(), a.map { sub.e(it) }, null, line = x.line) }
                        x is CallE && x.callee is NameE && x.callee.n in genFunTps && x.typeArgs.isEmpty() ->
                            CallE(NameE(rename[x.callee.n] ?: x.callee.n, line = x.callee.line), genFunTps.getValue(x.callee.n).map { TypeRef(it, emptyList(), false) },
                                x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line)
                        x is UnE && x.op == UnOp.REF && x.e is NullL && x.ref!! in genFunTps ->
                            throw CompileError("line ${x.line}: references to local functions using the enclosing function's type parameters are not supported")
                        x is CallE && x.callee is NameE && x.callee.n in genTps && x.typeArgs.isEmpty() ->
                            sub.e(CallE(x.callee, genTps.getValue(x.callee.n).map { TypeRef(it, emptyList(), false) }, x.args, x.lambda, line = x.line))
                        x is CallE && x.callee is NameE && x.callee.n in genTps && x.callee.n !in capCls ->
                            CallE(NameE(rename[x.callee.n] ?: x.callee.n, line = x.callee.line), x.typeArgs.map { sub.ty(it) }, x.args.map { sub.e(it) },
                                x.lambda?.let { sub.block(it) }, line = x.line)
                        x is CallE && x.callee is NameE && x.callee.n in capCls ->
                            CallE(NameE(rename[x.callee.n] ?: x.callee.n, line = x.callee.line), x.typeArgs.map { sub.ty(it) },
                                capCls.getValue(x.callee.n).map { (c, _) -> NameE(if (c == OUTER_SELF) "\$self" else c, line = x.line) } + x.args.map { sub.e(it) },
                                x.lambda?.let { sub.block(it) }, line = x.line)
                        // A call the local function cannot take goes to the top-level property's `invoke`.
                        x is CallE && x.callee is NameE && propClash[x.callee.n]?.takesArgs(x.args.size + (if (x.lambda != null) 1 else 0)) == false ->
                            CallE(x.callee, x.typeArgs.map { sub.ty(it) }, x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line)
                        x is NameE && x.n in rename -> NameE(rename.getValue(x.n), line = x.line)
                        x is UnE && x.op == UnOp.REF && x.e is NullL && x.ref in rename -> UnE(UnOp.REF, x.e, rename.getValue(x.ref!!), line = x.line)
                        else -> null
                    }
                }, srw = { x ->
                    if (x !is LocalDeclS) null
                    // Declarations nested deeper (inside a lifted local function) are lifted with that function.
                    // (Inside a local function turned into a lambda they are still dropped, as before.)
                    else if (decls.none { it === x.d } && inLambdaFns.none { it === x.d }) {
                        // A local function nested in a lifted class's method (`class L { fun m() { fun f(a: L) } }`):
                        // lifted later with the method, so the renamed classes it names are renamed here (unless it
                        // declares classes of those names itself).
                        val g = x.d as? FunD
                        val own = HashSet<String>()
                        g?.let { Subst(emptyMap(), srw = { y -> ((y as? LocalDeclS)?.d as? ClassD)?.let { own.add(it.name) }; null }).fn(it) }
                        if (g == null || types.isEmpty() || own.any { it in types }) null else LocalDeclS(copyFun(sub.fn(g), g), line = x.line)
                    }
                    else if (x.d is FunD && x.d in asLambda) {
                        val g = x.d
                        val ret = g.ret ?: if (g.body != null) TypeRef("Unit", emptyList(), false) else null
                        val gps = listOfNotNull(g.recv?.let { Param("this", it) }) + g.params
                        val ty = ret?.let { TypeRef("\$Fn", gps.map { it.type } + it, false) }
                        val body = g.body ?: Block(listOf(ExprS(g.exprBody!!, line = g.line)))
                        // `while (true)` at the end is left through `return` only, but the value of a lambda is its last statement.
                        val end = body.stmts.lastOrNull()?.takeIf { it is WhileS && ret != null && ret.name != "Unit" }
                        val stmts = if (end == null) body.stmts else body.stmts + ExprS(throwNew("IllegalStateException", "unreachable", end.line), line = end.line)
                        VarS(g.name, false, ty, LambdaE(sub.block(Block(stmts, gps.map { it.name }, gps.map { it.type })), line = g.line), line = g.line)
                    } else if ((x.d as? ClassD)?.typeParams?.any { it.startsWith("R\$") } == true)
                        // Builder inference reads the class's receiver calls (NativeBackend.builderInfer).
                        ExprS(CallE(NameE("\$classHint", line = x.line), emptyList(), listOf(NameE(rename[x.d.name] ?: x.d.name, line = x.line)), null, line = x.line), line = x.line)
                    else if (x.d is ClassD && capCls[x.d.name]?.any { it.first in RecvLocalClasses.capType } == true)
                        // The class is the builder's type argument (recvClasses): a hint binding the receiver's type.
                        ExprS(CallE(NameE("\$typeHint", line = x.line), capCls.getValue(x.d.name).mapNotNull { RecvLocalClasses.capType[it.first] }.map { sub.ty(it) }, emptyList(), null, line = x.line), line = x.line)
                    else ExprS(BoolL(true), line = x.line)
                })
                f = copyFun(sub.fn(f), f)
                for (d in decls) when (d) {
                    is FunD -> if (d !in asLambda) {
                        val g = copyFun(sub.fn(d), d, rename.getValue(d.name)).let { g0 ->
                            genFunTps[d.name]?.let { tps -> FunD(g0.name, g0.params, g0.ret, g0.body, g0.exprBody, g0.line, tps, g0.recv, isSuspend = g0.isSuspend) } ?: g0 }.let { g1 ->
                            capFun[d.name]?.let { cs -> FunD(g1.name, cs.map { (c, t) -> Param(c, t) } + g1.params, g1.ret, g1.body, g1.exprBody, g1.line, g1.typeParams + cs.map { it.second.name }.filter { it.startsWith(CAPTURED) }, g1.recv, isSuspend = g1.isSuspend) } ?: g1 }
                        // In a method, a local extension is a member extension of the class (its body may use `this@C`).
                        if (owner != null) newMethods.add(lift(if (g.recv != null) asMemberExt(g) else g, owner, newMethods)) else funs.add(lift(g, null, newMethods))
                    }
                    is ClassD -> classes.add(copyClass(sub, d, rename[d.name] ?: d.name).let { c0 ->
                        // The companion objects of the enclosing classes stay in scope.
                        if (owner != null) NestedClasses.outer[c0.name] = owner.name
                        val c = (genTps[d.name] ?: capTps[d.name]?.let { c0.typeParams + it })?.let { tps -> ClassD(c0.name, c0.fields, c0.supers, c0.methods, c0.line, c0.ctorParams, c0.inits, c0.superArgs, tps, c0.enumEntries, c0.isValue, c0.superTypeArgs) } ?: c0
                        val cs = capCls[d.name] ?: return@let c
                        // Inside the class the captured values are its hidden `$cap$x` properties.
                        val names = cs.map { it.first }.toSet()
                        val r = copyClass(CapturedNames(::localsOf, ::ownNames).sub(names), c, c.name)
                        ClassD(r.name, cs.map { (n, t) -> FieldD("\$cap\$" + n, sub.ty(t), false) } + r.fields, r.supers, r.methods, r.line,
                            cs.map { (n, t) -> Param("\$cap\$" + n, sub.ty(t)) } + r.ctorParams, r.inits, r.superArgs, r.typeParams, r.enumEntries, r.isValue, r.superTypeArgs)
                    })
                    is InterfaceD -> ifaces.add(InterfaceD(rename[d.name] ?: d.name, d.methods.map { copyFun(sub.fn(it), it) }, d.line, d.typeParams, d.supers))
                }
            }
        }
        val top = ArrayList<FunD>()
        for (i in funs.indices) funs[i] = lift(funs[i], null, top)
        var i = 0
        while (i < classes.size) {
            val c = classes[i]
            val added = ArrayList<FunD>()
            val ms = c.methods.map { lift(it, c, added) }
            // Initializers run in the constructor: its plain parameters are locals there, properties are read from the object.
            val plain = c.ctorParams.filter { p -> c.fields.none { it.name == p.name } }
            fun init(x: E, ps: List<Param>, owner: ClassD?): E {
                if (!declares(x)) return x
                val r = lift(FunD("", ps, null, null, x, c.line), owner, added).exprBody!!
                // The block [embedAnonymous] made for the declarations is empty now.
                val b = ((r as? WhenE)?.takeIf { it.subj == null }?.branches?.singleOrNull()?.takeIf { it.conds == null })?.body
                return if (b != null && b.stmts.dropLast(1).all { it is ExprS && it.e is BoolL }) (b.stmts.last() as? ExprS)?.e ?: r else r
            }
            val fields = c.fields.associateWith { f -> val x = f.init?.let { init(it, plain, c) }; if (x === f.init) f else FieldD(f.name, f.type, f.isVar, x, f.lateinit, f.modifier) }
            val inits = c.inits.map { if (it is FieldD) fields[it] ?: it else if (it is Block && declares(it)) lift(FunD("", plain, null, it, null, c.line), c, added).body!! else it }
            val superArgs = c.superArgs?.map { init(it, c.ctorParams, null) }
            if (added.isNotEmpty() || ms.zip(c.methods).any { (a, b) -> a !== b } || inits.zip(c.inits).any { (a, b) -> a !== b } || superArgs.orEmpty().zip(c.superArgs.orEmpty()).any { (a, b) -> a !== b })
                classes[i] = ClassD(c.name, c.fields.map { fields.getValue(it) }, c.supers, ms + added, c.line, c.ctorParams, inits, superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
            i++
        }
        for (g in globals.indices) globals[g].let { v ->
            if (declares(v.init)) globals[g] = VarS(v.name, v.isVar, v.type, lift(FunD("", emptyList(), null, null, v.init, v.line), null, top).exprBody!!, line = v.line) }
        // Default methods are copied into the implementing classes later: `this` is typed as the interface here.
        for ((name, defs) in ifaceDefaults.entries.toList()) {
            val d = ifaces.firstOrNull { it.name == name } ?: continue
            val added = ArrayList<FunD>()
            val self = ClassD(name, emptyList(), ifaceSupers[name].orEmpty(), d.methods, d.line, typeParams = d.typeParams)
            val ms = defs.map { m -> lift(m, self, added).also { if (it !== m) defaultOwner[it] = name } }
            added.forEach { defaultOwner[it] = name }
            if (added.isNotEmpty() || ms.zip(defs).any { (a, b) -> a !== b }) ifaceDefaults[name] = ms + added
        }
        // Classes lifted out of the initializers above may declare locals themselves.
        while (i < classes.size) {
            val c = classes[i]; val added = ArrayList<FunD>()
            val ms = c.methods.map { lift(it, c, added) }
            classes[i++] = ClassD(c.name, c.fields, c.supers, ms + added, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
        }
    }

    private fun declares(b: Block): Boolean { var hit = false; Subst(emptyMap(), srw = { x -> if (x is LocalDeclS) hit = true; null }).block(b); return hit }
    private fun declares(e: E) = declares(Block(listOf(ExprS(e))))

    /**
     * Anonymous objects in property initializers and superclass arguments of a class were parsed as top-level classes:
     * they move back in front of the expression creating them, so that [liftLocals] can capture what they use.
     */
    private fun embedAnonymous(funs: MutableList<FunD>, classes: MutableList<ClassD>) {
        if (topAnonNames.isEmpty()) return
        lateinit var inClass: (ClassD) -> ClassD
        fun inFn(f: FunD): FunD = if (!declares(Block(listOfNotNull(f.exprBody?.let { ExprS(it) }) + f.body?.stmts.orEmpty()))) f else
            copyFun(Subst(emptyMap(), srw = { x ->
                when (val d = (x as? LocalDeclS)?.d) { is ClassD -> LocalDeclS(inClass(d), line = x.line); is FunD -> LocalDeclS(inFn(d), line = x.line); else -> null }
            }).fn(f), f)
        fun embed(x: E, line: Int): E {
            val used = LinkedHashSet<String>()
            Subst(emptyMap(), rw = { y -> if (y is CallE && y.callee is NameE && y.callee.n in topAnonNames) used.add(y.callee.n); null }).e(x)
            val ds = used.mapNotNull { u -> classes.firstOrNull { it.name == u } }
            if (ds.isEmpty()) return x
            classes.removeAll(ds); sawLocal = true
            return WhenE(null, listOf(WhenBranch(null, Block(ds.map { LocalDeclS(inClass(it), line = it.line) } + ExprS(x, line = line)))), line = line)
        }
        inClass = { c ->
            val fields = c.fields.associateWith { f -> val x = f.init?.let { embed(it, c.line) }; if (x === f.init) f else FieldD(f.name, f.type, f.isVar, x, f.lateinit, f.modifier) }
            ClassD(c.name, c.fields.map { fields.getValue(it) }, c.supers, c.methods.map { inFn(it) }, c.line, c.ctorParams, c.inits.map { if (it is FieldD) fields[it] ?: it else it },
                c.superArgs?.map { embed(it, c.line) }, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
        }
        for (n in classes.map { it.name }) {
            val c = classes.firstOrNull { it.name == n } ?: continue // moved into another class already
            val r = inClass(c)
            classes[classes.indexOf(c)] = r
        }
        for (i in funs.indices) funs[i] = inFn(funs[i])
    }

    /**
     * A closure in a property initializer sees a `var` declared in the constructor as the property, not as the parameter's
     * value at that time: `class S(var n: Int) { val f = { n } }`.
     */
    private fun readProperties(c: ClassD): ClassD {
        val vars = c.fields.filter { f -> f.isVar && f.init == null && c.ctorParams.any { it.name == f.name } }.map { it.name }.toSet()
        if (vars.isEmpty()) return c
        fun closures(b: Block): Block {
            val names = vars - localsOf(FunD("", emptyList(), null, b, null, c.line))
            val read = Subst(emptyMap(), rw = { x -> if (x is NameE && x.n in names) MemberE(NameE("\$self", line = x.line), x.n, false, line = x.line) else null })
            lateinit var s: Subst
            s = Subst(emptyMap(), rw = { x ->
                when {
                    x is LambdaE -> LambdaE(read.block(x.body), line = x.line)
                    x is CallE && x.lambda != null -> CallE(s.e(x.callee), x.typeArgs, x.args.map { s.e(it) }, read.block(x.lambda), line = x.line)
                    else -> null
                }
            })
            return s.block(b)
        }
        val fields = c.fields.associateWith { f -> f.init?.let { x -> FieldD(f.name, f.type, f.isVar, (closures(Block(listOf(ExprS(x)))).stmts.single() as ExprS).e, f.lateinit, f.modifier) } ?: f }
        return ClassD(c.name, c.fields.map { fields.getValue(it) }, c.supers, c.methods, c.line, c.ctorParams,
            c.inits.map { if (it is FieldD) fields[it] ?: it else if (it is Block) closures(it) else it }, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }

    /** Prefix of the type parameter that stands for the type of a captured variable in a lifted function. */
    private val CAPTURED = "\$cap\$"

    /** A capturing local function the closure lowering cannot express: recursive, generic or with a vararg parameter. */
    private fun needsCapLift(d: FunD, outer: Set<String>): Boolean {
        if (d.recv != null) return false
        val caps = usedNames(d) - localsOf(d) - d.name
        if (caps.none { it in outer }) return false
        return d.name in usedNames(d) || d.typeParams.isNotEmpty() || d.params.any { it.vararg }
    }

    /** Whether [d] (signature or body) mentions any of [tps] as a type. */
    private fun mentionsTypeParams(d: FunD, tps: List<String>): Boolean {
        var hit = false
        val probe = object : AbstractMap<String, TypeRef>() {
            override val entries: Set<Map.Entry<String, TypeRef>> get() = emptySet()
            override fun get(key: String): TypeRef? { if (key in tps) hit = true; return null }
        }
        Subst(probe).fn(d)
        d.recv?.let { Subst(probe).ty(it) }
        return hit
    }

    private fun keepRecv(n: FunD, o: FunD) = FunD(n.name, n.params, n.ret, n.body, n.exprBody, n.line, n.typeParams, o.recv, isSuspend = n.isSuspend)

    /** Pending `<...>` type arguments of the supertypes of the class being parsed. */
    private val superTA = HashMap<String, List<TypeRef>>()
    private fun superTypeArgs(sn: String) {
        if (!isOp("<")) return
        next()
        val xs = ArrayList<TypeRef>()
        while (!isOp(">")) { xs.add(type()); if (isOp(",")) next() }
        next()
        superTA[sn] = xs
    }
    private fun takeSuperArgs(): Map<String, List<TypeRef>> = HashMap(superTA).also { superTA.clear() }

    /** Index just after the bracket group opening at token [i0] (`(`...`)`, `<`...`>`). */
    private fun afterGroup(i0: Int, open: String, close: String): Int {
        var i = i0; var d = 0
        do { if (t[i].k == K.OP && t[i].s == open) d++; if (t[i].k == K.OP && t[i].s == close) d--; i++ } while (d > 0 && t[i].k != K.EOF)
        return i
    }

    /** Does a function type start here (`(A) -> R`, `R.(A) -> X`, `context(C) ...`), rather than a class or interface name? */
    private fun fnTypeAhead(): Boolean {
        if (isOp("(") || isId("suspend") || isId("context") && t[p + 1].k == K.OP && t[p + 1].s == "(") return true
        var i = p
        if (t[i].k != K.ID) return false
        i++
        while (t[i].k == K.OP && t[i].s == "." && t[i + 1].k == K.ID) i += 2
        if (t[i].k == K.OP && t[i].s == "<") i = afterGroup(i, "<", ">")
        if (t[i].k == K.OP && t[i].s == "?") i++
        return t[i].k == K.OP && t[i].s == "." && t[i + 1].k == K.OP && t[i + 1].s == "("
    }

    /**
     * A function type as a supertype (`class A : Int.() -> String`): kept as the supertype `$Fn` / `$FnR` with the
     * type's arguments, which the backend resolves to the function interface (NativeBackend.classSupers).
     */
    private fun fnSuper(supers: MutableList<String>): Boolean {
        if (!fnTypeAhead()) return false
        val ft = type()
        if (!isFnSuper(ft.name) || ft.nullable) fail("only function types are supported as function supertypes")
        if (ft.name in supers) fail("a class cannot implement two function types of the same kind")
        supers.add(ft.name); superTA[ft.name] = ft.args
        return true
    }

    /** Private methods declared in each interface (by name). */
    private val privateIfaceFuns = HashMap<String, MutableSet<String>>()

    /**
     * Private interface methods are copied into implementing classes with the defaults that call them; they get a
     * unique name (`$p$I$f`) so a class member with the same name neither clashes with nor captures them.
     */
    private fun renamePrivate(name: String, ms: List<FunD>): List<FunD> {
        val privs = privateIfaceFuns[name]?.filter { n -> ms.any { it.name == n && (it.body != null || it.exprBody != null) } }?.toSet() ?: return ms
        if (privs.isEmpty()) return ms
        fun nn(n: String) = "\$p\$$name\$$n"
        lateinit var sub: Subst
        sub = Subst(emptyMap(), rw = { x ->
            if (x !is CallE) null else {
                val c = x.callee
                val r = when {
                    c is NameE && c.n in privs -> NameE(nn(c.n))
                    c is MemberE && c.n in privs && c.recv is NameE && (c.recv).n == "this" -> MemberE(c.recv, nn(c.n), false)
                    else -> null
                }
                r?.let { CallE(it.also { e -> e.line = c.line }, x.typeArgs, x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line) }
            }
        })
        return ms.map { m -> val f = sub.fn(m); FunD(if (m.name in privs) nn(m.name) else m.name, f.params, f.ret, f.body, f.exprBody, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend) }
    }

    /** Declared or inferred return types of the methods of each interface parsed so far. */
    private val ifaceRets = HashMap<String, Map<String, TypeRef>>()

    /**
     * Interface default methods must have a signature before code generation, so the return type of an
     * expression-bodied default without one is inferred syntactically: literals, string templates and `+` with a
     * string, `toString()`, `if`/`when` branches, calls of methods of this interface (or its super-interfaces) with
     * known types. The name alone tells the type of `compareTo` and the members of `Any`, and an override has at least the
     * type of the method of a super-interface that is not generic. Iterated to a fixed point; methods it cannot type keep
     * the "needs an explicit return type" error.
     */
    private fun inferIfaceRets(name: String, ms: List<FunD>): List<FunD> {
        val known = HashMap<String, TypeRef>()
        for (s in ifaceSupers[name].orEmpty()) ifaceRets[s]?.let { known.putAll(it) }
        val inherited = ifaceSupers[name].orEmpty().filter { ifaceSuperRefs[name]?.get(it) == null }.mapNotNull { ifaceRets[it] }.fold(emptyMap<String, TypeRef>()) { all, m -> all + m }
        fun simple(n: String) = TypeRef(n, emptyList(), false)
        // Abstract members without a return type return Unit.
        ms.forEach { m -> m.ret?.let { known[m.name] = it } ?: run { if (m.body == null && m.exprBody == null) known[m.name] = simple("Unit") } }
        var params: Map<String, TypeRef> = emptyMap()
        fun guess(e: E): TypeRef? = when (e) {
            // A parameter, or an interface property read through its getter `$prop$x`.
            is NameE -> params[e.n] ?: known["\$prop\$${e.n}"]
            is StrL -> simple("String")
            is IntL -> simple(if (e.unsigned) (if (e.long) "ULong" else "UInt") else if (e.long) "Long" else "Int")
            is BoolL -> simple("Boolean")
            is DblL -> simple(if (e.f32) "Float" else "Double")
            is CharL -> simple("Char")
            is IsE -> simple("Boolean")
            is BinE -> when (e.op) {
                BinOp.EQ, BinOp.NE, BinOp.IDENT, BinOp.NOT_IDENT, BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE, BinOp.AND, BinOp.OR -> simple("Boolean")
                BinOp.PLUS -> guess(e.l)?.takeIf { it.name == "String" } ?: guess(e.l)?.let { l -> guess(e.r)?.takeIf { it.name == l.name && l.name in setOf("Int", "Long", "Double", "Float") } }
                BinOp.MINUS, BinOp.TIMES, BinOp.DIV, BinOp.REM -> guess(e.l)?.let { l -> guess(e.r)?.takeIf { it.name == l.name && l.name in setOf("Int", "Long", "Double", "Float") } }
                else -> null
            }
            is IfE -> {
                fun last(b: Block?) = (b?.stmts?.singleOrNull() as? ExprS)?.e
                val a = last(e.th)?.let { guess(it) }; val b = last(e.el)?.let { guess(it) }
                if (a != null && b != null && a.name == b.name && !a.nullable && !b.nullable && a.args.isEmpty()) a else null
            }
            is CallE -> {
                val c = e.callee
                when {
                    c is MemberE && c.n == "toString" && e.args.isEmpty() -> simple("String")
                    c is NameE -> known[c.n] ?: companionRet(name, c.n)
                    c is MemberE && c.recv is NameE && (c.recv).n == "this" -> known[c.n]
                    else -> null
                }
            }
            else -> null
        }
        var out = ms
        while (true) {
            var changed = false
            out = out.map { m ->
                if (m.ret != null || m.exprBody == null || m.typeParams.isNotEmpty()) m
                else {
                    params = m.params.associate { it.name to it.type }
                    val t = when (m.name) { "compareTo", "hashCode" -> simple("Int"); "equals" -> simple("Boolean"); "toString" -> simple("String"); else -> guess(m.exprBody) ?: inherited[m.name] }
                    if (t == null) m else { changed = true; known[m.name] = t; FunD(m.name, m.params, t, m.body, m.exprBody, m.line, m.typeParams, m.recv, isSuspend = m.isSuspend) }
                }
            }
            if (!changed) return out
        }
    }

    /** Declared (or literal) return type of method [n] of the companion object of [owner], already parsed. */
    private fun companionRet(owner: String, n: String): TypeRef? {
        val co = companionOf[owner]?.first ?: return null
        val m = companions.firstOrNull { it.name == co }?.methods?.singleOrNull { it.name == n } ?: return null
        m.ret?.let { return it }
        return when (val e = m.exprBody) {
            is StrL -> TypeRef("String", emptyList(), false)
            is BoolL -> TypeRef("Boolean", emptyList(), false)
            is IntL -> if (e.unsigned) null else TypeRef(if (e.long) "Long" else "Int", emptyList(), false)
            else -> null
        }
    }

    private fun interfaceDecl(): InterfaceD {
        val line = next().line
        val name = ident()
        val tps = typeParams()
        var fnInvoke: FunD? = null
        if (isOp(":")) {
            next()
            val ss = ArrayList<String>()
            while (true) {
                val st = type()
                // A function supertype (`interface I : (String) -> String`) contributes its abstract `invoke`,
                // and is still recorded as a super so an implementing class is a function value (`invokeIt(c)`).
                if (isFnSuper(st.name)) {
                    fnInvoke = FunD("invoke", st.args.dropLast(1).mapIndexed { i, a -> Param("p$i", a) }, st.args.last(), null, null, line)
                }
                if (st.args.isNotEmpty()) ifaceSuperRefs.getOrPut(name) { HashMap() }[st.name] = st.args
                ss.add(st.name)
                if (isOp(",")) next() else break
            }
            ifaceSupers[name] = ss
        }
        whereClause(tps)
        val savedIface = curIface; curIface = name
        val savedClass = curClass; curClass = null
        val savedOwner = nestOwner; nestOwner = name
        val ms0 = try { if (isOp("{")) enclosed(name) { members() } else emptyList() } finally { curIface = savedIface; curClass = savedClass; nestOwner = savedOwner }
        val ms = inferIfaceRets(name, renamePrivate(name, ms0)).let { m -> if (fnInvoke == null || m.any { it.name == "invoke" }) m else m + fnInvoke }
        val defs = ms.filter { it.body != null || it.exprBody != null }
        if (defs.isNotEmpty() && tps.isNotEmpty()) genericIfaceTps[name] = tps
        if (defs.any { it.ret == null && it.body == null }) fail("default interface methods need an explicit return type")
        ifaceRets[name] = ms.filter { it.ret != null }.groupBy { it.name }.filterValues { fs -> fs.map { it.ret.toString() }.distinct().size == 1 }.mapValues { it.value[0].ret!! }
        if (defs.isNotEmpty()) ifaceDefaults[name] = defs
        defs.forEach { defaultOwner[it] = name }
        // The interface keeps abstract signatures; implementing classes get copies of the default bodies.
        return InterfaceD(name, ms.map { if (it in defs) FunD(it.name, it.params, it.ret ?: TypeRef("Unit", emptyList(), false), null, null, it.line, it.typeParams, isSuspend = it.isSuspend) else it }, line, tps)
    }

    /** `<T, reified U : Bound>`: type parameter names; upper bounds are parsed but not checked (monomorphization). */
    /** Declaration line of each type parameter of the last parsed `<...>` list (for bounds given in a `where` clause). */
    private val tpLines = HashMap<String, Int>()

    /**
     * `where T : A, T : B, U : C` after a declaration header: the first bound of each type parameter is recorded like an
     * inline bound (generic code is monomorphized, so further bounds of an intersection only constrain callers).
     */
    private fun whereClause(tps: List<String>) {
        val save = p
        while (t[p].k == K.NL) p++
        if (!isId("where")) { p = save; return }
        next()
        nested(1) {
            while (true) {
                val tp = ident(); expectOp(":"); val b = type()
                if (tp !in tps) fail("unknown type parameter in where clause")
                val key = "${tpLines[tp]}:$tp"
                if (key in TypeParamBounds.unbounded) { TypeParamBounds.unbounded.remove(key); TypeParamBounds.bounds[key] = b
                    if (b.name == "Any" && b.nullable) TypeParamBounds.unbounded.add(key) }
                if (!isOp(",")) break
                next()
            }
        }
    }

    private fun typeParams(): List<String> {
        val tps = ArrayList<String>()
        if (!isOp("<")) return tps
        next()
        while (!isOp(">")) {
            val reified = isId("reified")
            while (isId("reified") || isId("out") || isId("in")) next()
            val tl = t[p].line; val tp = ident()
            if (reified) compilationContext.reifiedTypeParams.add("$tl:$tp")
            tps.add(tp); tpLines[tp] = tl
            if (isOp(":")) { next(); val b = type(); TypeParamBounds.bounds["$tl:$tp"] = b; if (b.name == "Any" && b.nullable) TypeParamBounds.unbounded.add("$tl:$tp") } else TypeParamBounds.unbounded.add("$tl:$tp")
            if (isOp(",")) next()
        }
        next()
        return tps
    }

    /** `context(a: A, _: B)` before the next declaration (a function). */
    private var pendingCtx: List<Param>? = null
    private var ctxN = 0
    private fun isContextDecl() = isId("context") && t[p + 1].k == K.OP && t[p + 1].s == "(" &&
        // `context(a: A)` (a declaration), not a call `context(value) { ... }`
        t[p + 2].k == K.ID && t[p + 3].k == K.OP && t[p + 3].s == ":"
    private fun contextDecl() {
        next(); expectOp("(")
        val ps = ArrayList<Param>()
        while (!isOp(")")) {
            skipNL()
            val n = ident(); expectOp(":"); val ty = type()
            ps.add(Param(if (n == "_") "\$cp\$${ctxN++}" else n, ty, null, false, true))
            skipNL(); commaOr(")"); skipNL()
        }
        expectOp(")")
        if (pendingCtx != null) fail("several context(...) lists are not supported")
        pendingCtx = ps
        skipNL()
    }
    private fun takeCtx(): List<Param> { val c = pendingCtx ?: emptyList(); pendingCtx = null; return c }
    private fun noCtx() { if (pendingCtx != null) { pendingCtx = null; fail("context parameters are only supported on functions") } }

    /** The lambdas around the current token inside the function being parsed, and that function's name. */
    private var lambdas = ArrayList<LabeledReturns>()
    private var curFun: String? = null

    /** The label of the lambda starting at the current `{`: `l@ {`, else the name of the function it is passed to. */
    private fun lambdaLabel(): String? {
        var i = p - 1
        fun op(s: String) = i >= 0 && t[i].k == K.OP && t[i].s == s
        /** Moves before the bracket [open] matching the [close] at `i`. */
        fun skip(open: String, close: String) { var d = 0; while (i >= 0) { if (op(close)) d++ else if (op(open) && --d == 0) { i--; return }; i-- } }
        if (op("@") && i > 0 && t[i - 1].k == K.ID) return t[i - 1].s
        if (op("(") || op(",") || op("=")) {
            // An argument in parentheses: back to the `(` of the call.
            while (i >= 0 && !op("(")) { if (op(")")) skip("(", ")") else if (op("}")) skip("{", "}") else if (op("{")) return null else i-- }
            i--
        } else if (op(")")) skip("(", ")")
        if (op(">")) skip("<", ">")
        return if (i >= 0 && t[i].k == K.ID) t[i].s else null
    }

    /** `this@l` where [l] labels a lambda around the current token: its `this`, for a lambda inside it a local that holds it. */
    private fun lambdaThis(l: String): String? {
        if (l in enclosing) return null
        val lambda = lambdas.lastOrNull { it.label == l } ?: return null
        if (lambda === lambdas.last()) return "this"
        return lambda.receiver ?: "\$this\$$l${lambdas.indexOf(lambda)}".also { lambda.receiver = it }
    }

    /** `l@ {` at the current token. */
    private fun labeledLambda(): Boolean = t[p].k == K.ID && t[p + 1].k == K.OP && t[p + 1].s == "@" && t[p + 2].k == K.OP && t[p + 2].s == "{"

    /** The lambda after a call's arguments, if any, with its optional label (read by [lambdaLabel]). */
    private fun trailingLambda(): Block? {
        if (noBraceCall) return null
        if (labeledLambda()) p += 2
        return if (t[p].k == K.OP && t[p].s == "{") block(lambda = true) else null
    }

    private fun returnStmt(): RetS {
        val at = next()
        var target: LabeledReturns? = null
        if (isOp("@") && t[p + 1].k == K.ID) {
            next(); val l = ident()
            target = lambdas.lastOrNull { it.label == l }
            if (target == null && l != anonLabel && l != curFun) fail("unknown label '$l'", at)
        }
        val tk = t[p]
        val r = if (tk.k == K.NL || tk.k == K.EOF || (tk.k == K.OP && (tk.s == "}" || tk.s == ";" || tk.s == ")")) || (tk.k == K.ID && tk.s == "else")) RetS(null) else RetS(expr())
        r.target = target; target?.used = true
        if (target == null) r.depth = lambdas.size
        if (r.depth > 0) r.id = ++compilationContext.nextReturn
        return r
    }

    private fun function(): FunD {
        val outer = lambdas; val outerFun = curFun
        lambdas = ArrayList()
        return try { functionDecl() } finally { lambdas = outer; curFun = outerFun }
    }

    private fun functionDecl(): FunD {
        val ctxPs = takeCtx()
        // `suspend` is one of the modifiers right before `fun` (the callers skip modifiers).
        var mp = p - 1; var isSusp = false
        while (mp >= 0 && (t[mp].k == K.ID || t[mp].k == K.NL) && !(t[mp].k == K.ID && t[mp].s in setOf("fun", "val", "var", "class", "object", "interface"))) {
            if (t[mp].k == K.ID && t[mp].s == "suspend") isSusp = true
            if (t[mp].k == K.ID && t[mp].s !in MEMBER_MODS && t[mp].s !in LOCAL_MODIFIERS && t[mp].s != "inline") break
            mp--
        }
        val line = next().line
        val typeParams = typeParams()
        // Extension receiver: `fun Recv.name`, `fun Box<T>.name`, `fun String?.name`.
        val save = p
        var recv: TypeRef? = null
        // Receiver in parentheses: `fun (suspend () -> T).startCoroutine(...)`.
        val parenRecv = if (anonFun != null && isOp("(")) anonFun
            // `fun String.(y: String)`: a simple receiver (type() would read `String.(...)` as a function type).
            else if (anonFun != null && peek().k == K.ID && t[p + 1].k == K.OP && t[p + 1].s == "." && t[p + 2].k == K.OP && t[p + 2].s == "(") { recv = TypeRef(ident(), emptyList(), false); next(); anonFun }
            else if (isOp("(")) { val rt = type(); expectOp("."); recv = rt; ident() } else null
        if (parenRecv == null) ident()
        val name = if (parenRecv != null) parenRecv else if (isOp(".") || isOp("<") || isOp("?") || isOp("?.")) {
            p = save
            val rt = type()
            if (isOp("?.")) { next(); recv = TypeRef(rt.name, rt.args, true); fname() }
            else if (isOp(".")) { next(); recv = rt; fname() }
            else if (rt.args.isEmpty() && rt.name.contains('.')) { recv = receiverNamed(rt.name.substringBeforeLast('.')); rt.name.substringAfterLast('.') }
            else fail("expected '('")
        } else { p = save; ident() }
        curFun = name
        expectOp("(")
        val params = nested(1) {
            val ps = ArrayList<Param>(ctxPs)
            while (!isOp(")")) {
                var va = false
                while (peek().k == K.ID && (peek().s == "vararg" || peek().s == "noinline" || peek().s == "crossinline") && t[p + 1].k == K.ID) { if (peek().s == "vararg") va = true; p++ }
                val n = ident(); expectOp(":"); val ty0 = type()
                // `vararg xs: T` is a list parameter; calls pack their arguments (see the backend's normalize).
                val ty = if (va) TypeRef("List", listOf(ty0), false) else ty0
                ps.add(Param(n, ty, if (isOp("=")) { next(); skipNLOnly(); defaultArg() } else null, va))
                commaOr(")")
            }
            ps
        }
        expectOp(")")
        val ret = if (isOp(":")) { next(); type() } else null
        whereClause(typeParams)
        // A block body may start on the next line (`fun f(): String\n{ ... }`).
        if (peek().k == K.NL) { val save2 = p; skipNLOnly(); if (!isOp("{")) p = save2 }
        return labelThis(enclosed(name.takeIf { recv != null }) { if (isOp("=")) { next(); skipNLOnly(); exprBodyFun(name, params, ret, line, typeParams, recv, isSusp) }
        else if (isOp("{")) {
            FunD(name, params, ret, block(), null, line, typeParams, recv, isSuspend = isSusp)
        }
        else FunD(name, params, ret, null, null, line, typeParams, recv, isSuspend = isSusp) }, name) // abstract (interface) member
    }

    /**
     * `this@label` in extension function or property [label]: its receiver, read through a `val $this$label = this`
     * declared first, so receiver lambdas and anonymous functions inside capture it like any local.
     */
    private fun labelThis(f: FunD, label: String): FunD {
        if (f.recv == null) return f
        val n = "\$this\$$label"; var hit = false
        var sub: Subst? = null
        fun inner(g: FunD) = FunD(g.name, g.params, g.ret, g.body?.let { sub!!.block(it) }, g.exprBody?.let { sub!!.e(it) }, g.line, g.typeParams, g.recv, isSuspend = g.isSuspend)
        // Local functions and classes (anonymous functions and objects in the body) see the label too.
        sub = Subst(emptyMap(), rw = { x -> if (x is NameE && x.n == "this@$label") { hit = true; NameE(n, line = x.line) } else null },
            srw = { st -> when (val d = (st as? LocalDeclS)?.d) { is FunD -> LocalDeclS(inner(d), line = st.line); is ClassD -> LocalDeclS(copyClass(sub!!, d, d.name), line = st.line); else -> null } })
        val b = f.body?.let { sub.block(it) }; val eb = f.exprBody?.let { sub.e(it) }
        if (!hit) return f
        return withFirst(FunD(f.name, f.params, f.ret, b, eb, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend), VarS(n, false, f.recv, NameE("this", line = f.line), line = f.line))
    }

    /** Delegated (`val x by d`) and `lateinit` local variables of the block being parsed. */
    private var localDelegs = HashSet<String>()
    /** Declared types of delegated locals. */
    private val localDelegTypes = HashMap<String, TypeRef?>()
    /** `lateinit` locals among [localDelegs]: `x` is the variable `$late$x: T?`, null until it is assigned. */
    private val lateLocals = HashSet<String>()
    /** Local variables of a function type with a receiver, which are called like methods: `s.f(1)`. */
    private val receiverFunLocals = HashSet<String>()
    private fun noteReceiverFun(name: String, type: TypeRef?) { if (type?.name == "\$FnR" || type?.name == "\$FnRS") receiverFunLocals.add(name) }

    /** The value of the `lateinit` variable [x]; [v] is the nullable variable that holds it. */
    private fun lateValue(x: String, v: E): E =
        BinE(BinOp.ELVIS, v, throwNew("UninitializedPropertyAccessException", "lateinit property $x has not been initialized", v.line)).also { it.line = v.line }

    private fun throwNew(exception: String, message: String, line: Int): E {
        fun call(f: String, a: E) = CallE(NameE(f, line = line), emptyList(), listOf(a), null, line = line)
        return call("\$throw", call(exception, strL(message).also { it.line = line }))
    }
    /** `x::p.isInitialized` / `::p.isInitialized` as `$isInit(x.p)`, see NativeBackend.isInitialized. */
    private fun initializedCheck(e: E): E? {
        if (e !is UnE || e.op != UnOp.REF || !isId("isInitialized")) return null
        next()
        val v = if (e.e is NullL) NameE(e.ref!!, line = e.line) else MemberE(e.e, e.ref!!, false, line = e.line)
        return CallE(NameE(IS_INIT, line = e.line), emptyList(), listOf(v), null, line = e.line)
    }
    /** Reads of a delegated local `x` become `$dg$x.getValue(null, property)`, assignments `$dg$x.setValue(null, property, v)`. */
    private fun delegLocals(b: Block, names: Set<String>): Block = delegSubst(names).block(b)
    private fun delegSubst(names: Set<String>): Subst {
        fun call(n: String, m: String, line: Int, extra: List<E>) = CallE(MemberE(NameE("\$dg\$$n", line = line), m, false, line = line), listOfNotNull(localDelegTypes[n]), listOf<E>(NullL(), propertyRef(n, line)) + extra, null, line = line)
        var sb: Subst? = null
        fun late(n: String, line: Int) = NameE("\$late\$$n", line = line)
        /** Names that mean something nearer here: parameters, loop variables and locals of the blocks around. */
        var hidden = emptySet<String>()
        fun seen(n: String?) = n in names && n !in hidden
        sb = object : Subst(emptyMap(), rw = { x -> if (x is CallE && (x.callee as? NameE)?.n == IS_INIT && (x.args[0] as? NameE)?.n.let { seen(it) && it in lateLocals })
                BinE(BinOp.NE, late((x.args[0] as NameE).n, x.line), NullL()).also { it.line = x.line }
            else if (x is CallE && x.callee is MemberE && !x.callee.safe && x.callee.n in lateLocals && x.callee.n in receiverFunLocals && seen(x.callee.n))
                CallE(lateValue(x.callee.n, late(x.callee.n, x.line)), x.typeArgs, (listOf(x.callee.recv) + x.args).map { sb!!.e(it) }, x.lambda?.let { sb!!.block(it) }, line = x.line)
            else if (x is NameE && seen(x.n)) (if (x.n in lateLocals) lateValue(x.n, late(x.n, x.line)) else if (x.n in lazyLocals) MemberE(NameE("\$dg\$${x.n}", line = x.line), "value", false, line = x.line)
            else call(x.n, "getValue", x.line, emptyList())) else null },
            srw = { s -> if (s is AssignS && s.target is NameE && seen(s.target.n)) {
                val n = s.target.n
                if (n in lateLocals) AssignS(late(n, s.line), "=", sb!!.e(if (s.op == "=") s.value else BinE(BinOp.of(s.op.dropLast(1)), s.target, s.value).also { it.line = s.line }), line = s.line)
                else if (s.op != "=") fail("compound assignment to a delegated local is not supported")
                else ExprS(call(n, "setValue", s.line, listOf(sb!!.e(s.value))), line = s.line) }
            // Local functions and classes see the variable too, except where a name of their own hides it.
            else when (val d = (s as? LocalDeclS)?.d) {
                is FunD -> (names - hidden - d.params.map { it.name }.toSet() - localsOf(d)).let { ns -> if (ns.isEmpty()) null else LocalDeclS(copyFun(delegSubst(ns).fn(d), d), line = s.line) }
                is ClassD -> (names - hidden - ownNames(d)).let { ns -> if (ns.isEmpty()) null else LocalDeclS(copyClass(delegSubst(ns), d, d.name), line = s.line) }
                else -> null
            } }) {
            override fun block(b: Block, declared: String?): Block {
                val around = hidden
                hidden = around + b.params + listOfNotNull(declared)
                val stmts = b.stmts.map { st -> s(st).also { if (st is VarS) hidden = hidden + st.name } }
                hidden = around
                return Block(stmts, b.params, b.paramTypes)
            }
        }
        return sb
    }

    /** A secondary constructor: parameters, delegation (`this`/`super`/none) with its arguments, optional body. */
    private class SecCtor(val params: List<Param>, val kind: String?, val args: List<E>, val body: Block?, val line: Int)
    private val secCtors = HashMap<String, ArrayList<SecCtor>>()
    /** Factory functions `C$sec$k` for secondary constructors (call sites pick them by argument count and types). */
    private val ctorFactories = ArrayList<FunD>()

    private fun secondaryCtor() {
        val line = next().line
        expectOp("(")
        val ps = nested(1) {
            val xs = ArrayList<Param>()
            while (!isOp(")")) {
                if (isId("vararg")) fail("vararg constructor parameters are not supported")
                val n = ident(); expectOp(":"); val ty = type()
                xs.add(Param(n, ty, if (isOp("=")) { next(); skipNLOnly(); defaultArg() } else null))
                commaOr(")")
            }
            xs
        }
        expectOp(")")
        var kind: String? = null; var args: List<E> = emptyList()
        if (isOp(":")) {
            next()
            kind = ident()
            if (kind != "this" && kind != "super") fail("expected this(...) or super(...)")
            args = args()
        }
        skipNLOnly()
        val body = if (isOp("{")) block() else null
        secCtors.getOrPut(curClass!!) { ArrayList() }.add(SecCtor(ps, kind, args, body, line))
    }

    /** Turns secondary constructors into a primary (if there is none) plus factory functions. */
    private fun lowerSecondaries(name: String, hasPrimary: Boolean, fields: List<FieldD>, ctorParams: MutableList<Param>, inits: MutableList<Any>,
                                 supers: MutableList<String>, superArgs0: List<E>?, typeParams: List<String>, ms: List<FunD>): List<E>? {
        val secs = secCtors.remove(name) ?: return superArgs0
        if (typeParams.isNotEmpty()) fail("secondary constructors of generic classes are not supported")
        var superArgs = superArgs0
        val rest = ArrayList(secs)
        // Several constructors without delegation and without a primary: an implicit empty primary runs the
        // initializers, the others delegate to it like `this()` and then run their bodies.
        val plain = secs.filter { it.kind == null }
        if (!hasPrimary && plain.size > 1 && secs.none { it.kind == "super" }) {
            // Next to a parameterless constructor the implicit primary takes a parameter that no call written in Kotlin can name.
            val marked = plain.any { it.params.isEmpty() }
            if (marked) ctorParams.add(Param(IMPLICIT_PRIMARY, TypeRef("Int", emptyList(), false)))
            for ((i, sc) in rest.withIndex()) if (sc.kind == null)
                rest[i] = SecCtor(sc.params, "this", if (marked) listOf(NamedE(IMPLICIT_PRIMARY, IntL(0, false, line = sc.line), line = sc.line)) else emptyList(), sc.body, sc.line)
        } else if (!hasPrimary) {
            val prim = secs.firstOrNull { it.kind != "this" } ?: fail("a class without a primary constructor needs a non-delegating constructor")
            rest.remove(prim)
            ctorParams.addAll(prim.params)
            prim.body?.let { inits.add(it) }
            if (prim.kind == "super") {
                if (supers.isEmpty()) fail("super(...) without a superclass")
                superArgs = prim.args
            }
        }
        for ((k, sc) in rest.withIndex()) {
            if (sc.kind != "this") fail("secondary constructors must delegate to this(...)")
            val self = NameE("\$self")
            val members = (fields.map { it.name } + ms.map { it.name }).toSet() - sc.params.map { it.name }.toSet()
            val sub = Subst(emptyMap(), rw = { x ->
                when {
                    x is NameE && x.n == "this" -> NameE("\$self", line = x.line)
                    x is NameE && x.n in members -> MemberE(NameE("\$self", line = x.line), x.n, false, line = x.line)
                    else -> null
                }
            }, srw = { x -> if (x is RetS && x.e == null) RetS(NameE("\$self", line = x.line), line = x.line).like(x) else null })
            val stmts = ArrayList<S>()
            stmts.add(VarS("\$self", false, null, CallE(NameE(name, line = sc.line), emptyList(), sc.args, null, line = sc.line), line = sc.line))
            sc.body?.let { stmts.addAll(sub.block(it).stmts) }
            stmts.add(RetS(self.also { it.line = sc.line }, line = sc.line))
            ctorFactories.add(FunD("$name\$sec\$$k", sc.params, TypeRef(name, emptyList(), false), Block(stmts), null, sc.line))
        }
        return superArgs
    }

    /** A declaration body `{` on the line after the header: skips the newlines. Always true. */
    private fun braceOnNextLine(): Boolean {
        var i = p
        while (t[i].k == K.NL) i++
        if (i > p && t[i].k == K.OP && t[i].s == "{") p = i
        return true
    }

    private fun classDecl(isEnum: Boolean = false): ClassD {
        val line = next().line
        val name = ident()
        val typeParams = typeParams()
        // `class C private constructor(...)`: calls from outside of `C` mean its companion's `invoke` ([callCompanions]).
        if (isId("private") && t[p + 1].k == K.ID && t[p + 1].s == "constructor") privateConstructors.add(name)
        if (peek().k == K.ID && peek().s in setOf("private", "public", "internal", "protected") && t[p + 1].k == K.ID && t[p + 1].s == "constructor") p++
        if (isId("constructor") && t[p + 1].k == K.OP && t[p + 1].s == "(") p++
        val fields = ArrayList<FieldD>(); val ctorParams = ArrayList<Param>(); val inits = ArrayList<Any>()
        if (isEnum) enumClasses.add(name)
        if (isEnum) for ((n, ty) in listOf("name" to "String", "ordinal" to "Int")) {
            // Hidden constructor parameters `$name` / `$ordinal` (user parameters may be called `name`).
            val tr = TypeRef(ty, emptyList(), false); ctorParams.add(Param("$$n", tr))
            val f = FieldD(n, tr, false, NameE("$$n")); fields.add(f); inits.add(f)
        }
        val hasPrimary = isOp("(")
        if (isOp("(")) {
            next()
            nested(1) {
                while (!isOp(")")) {
                    var va = false; var modifier: String? = null
                    while (peek().k == K.ID && (peek().s in MEMBER_MODS || peek().s == "vararg") && t[p + 1].k == K.ID) { when (val m = next().s) { "vararg" -> va = true; "private", "override" -> modifier = m } }
                    val kw = if (isId("val") || isId("var")) next().s else null
                    // `vararg val xs: T` is a list property, packed at call sites as for functions.
                    val n = ident(); expectOp(":"); val ty0 = type(); val ty = if (va) TypeRef("List", listOf(ty0), false) else ty0
                    ctorParams.add(Param(n, ty, if (isOp("=")) { next(); skipNLOnly(); defaultArg() } else null, va))
                    if (kw != null) fields.add(FieldD(n, ty, kw == "var", modifier = modifier))
                    commaOr(")")
                }
            }
            expectOp(")")
        }
        val supers = ArrayList<String>()
        val superArgs = superList(supers, fields, inits)
        if (isEnum && superArgs != null) fail("enum classes cannot have a superclass")
        headerSupers[name] = supers.toList()
        val savedCls = curClass; curClass = name
        val savedIface = curIface; curIface = null
        try {
            val c = enclosed(name) { classBody(name, isEnum, fields, ctorParams, inits, supers, superArgs, typeParams, line) }
            if (!secCtors.containsKey(name)) return c
            val cps = ArrayList(c.ctorParams); val ins = ArrayList(c.inits); val sups = ArrayList(c.supers)
            val sa = lowerSecondaries(name, hasPrimary, c.fields, cps, ins, sups, c.superArgs, c.typeParams, c.methods)
            return ClassD(c.name, c.fields, sups, c.methods, c.line, cps, ins, sa, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
        } finally { curClass = savedCls; curIface = savedIface }
    }

    private fun classBody(name: String, isEnum: Boolean, fields: ArrayList<FieldD>, ctorParams: List<Param>, inits: ArrayList<Any>,
                          supers: List<String>, superArgs: List<E>?, typeParams: List<String>, line: Int): ClassD {
        val sta = takeSuperArgs()
        whereClause(typeParams)
        var entries: List<Pair<String, List<E>>>? = null
        val ms = if (isEnum) {
            val es = ArrayList<Pair<String, List<E>>>()
            expectOp("{")
            skipNL0()
            while (peek().k == K.ID) {
                val en = ident()
                val args = if (isOp("(")) args() else emptyList()
                if (isOp("{")) {
                    // Entry with a body: a hidden subclass `E__A` of the enum class that forwards the constructor arguments.
                    val sub = "${name}__$en"
                    val saved = curClass; curClass = sub
                    // The entry body is a class body: it may declare properties and init blocks.
                    val efs = ArrayList<FieldD>(); val eins = ArrayList<Any>()
                    val body = try { members(efs, eins) } finally { curClass = saved }
                    // Entries are created eagerly before top-level properties; Kotlin initializes them lazily.
                    if (eins.any { it is Block }) fail("init blocks in enum entry bodies are not supported")
                    hoisted.add(ClassD(sub, efs, listOf(name), body, line, ctorParams.toList(), eins, ctorParams.map { NameE(it.name).let { x -> if (it.vararg) UnE(UnOp.SPREAD, x) else x } }))
                    enumBodies["$name$$en"] = sub
                }
                es.add(en to args)
                skipNL0()
                if (isOp(",")) { next(); skipNL0() } else break
            }
            entries = es
            if (isOp(";")) { next(); members(fields, inits, open = false) } else { skipNL0(); expectOp("}"); emptyList() }
        } else if (braceOnNextLine() && isOp("{")) members(fields, inits) else emptyList()
        // An entry body overriding toString needs a virtual base `toString(): String = name`.
        val subs = entries.orEmpty().mapNotNull { enumBodies["$name$${it.first}"] }.toSet()
        val ms2 = if (ms.none { it.name == "toString" } && hoisted.any { it.name in subs && it.methods.any { m -> m.name == "toString" && m.params.isEmpty() } })
            ms + FunD("toString", emptyList(), TypeRef("String", emptyList(), false), null, NameE("name", line = line), line) else ms
        return ClassD(name, fields, supers, ms2, line, ctorParams, inits, superArgs, typeParams, entries, superTypeArgs = sta)
    }

    private fun type(): TypeRef {
        // `context(A, B) (P) -> R`: a function type whose context arguments come first (`(A, B, P) -> R`); a lambda of
        // this type gets its implicit parameters as context values (NativeBackend.genLambda).
        if (isId("context") && t[p + 1].k == K.OP && t[p + 1].s == "(") {
            next(); next()
            val cs = ArrayList<TypeRef>()
            while (!isOp(")")) { skipNL(); cs.add(type()); skipNL(); if (isOp(",")) next(); skipNL() }
            expectOp(")")
            val f = type()
            return when (f.name) {
                "\$Fn", "\$FnS" -> TypeRef(f.name, cs + f.args, f.nullable)
                "\$FnR" -> TypeRef("\$Fn", cs + f.args, f.nullable).also { CtxRecvFnTypes.add(it, cs.size) }
                "\$FnRS" -> TypeRef("\$FnS", cs + f.args, f.nullable).also { CtxRecvFnTypes.add(it, cs.size) }
                else -> fail("expected a function type after 'context(...)'")
            }
        }
        // `suspend` function types are plain function types: coroutines run on a single-threaded scheduler (Coroutines.kt).
        // `suspend` function types are `$FnS` / `$FnRS` (their invoke is a coroutine, see NativeBackend.genCoroutine).
        if (peek().k == K.ID && peek().s == "suspend" && (t[p + 1].k == K.ID || t[p + 1].k == K.OP && t[p + 1].s == "(")) {
            next()
            val f = type()
            return when (f.name) {
                "\$Fn" -> TypeRef("\$FnS", f.args, f.nullable)
                "\$FnR" -> TypeRef("\$FnRS", f.args, f.nullable)
                else -> fail("expected a function type after 'suspend'")
            }
        }
        if (isOp("(")) {
            // Function type `(A, B) -> R` (TypeRef "$Fn" with args = params + return), or a parenthesized type.
            next()
            val ps = fnTypeParams()
            expectOp(")")
            val fn = if (isOp("->")) { next(); TypeRef("\$Fn", ps + type(), false) } else ps.singleOrNull() ?: fail("expected '->'")
            val t0 = if (isOp("?")) { next(); TypeRef(fn.name, fn.args, true) } else fn
            // A parenthesized receiver: `(String).() -> R`.
            return if (fn !== ps.singleOrNull()) t0 else recvFnType(t0)
        }
        var name = ident()
        while (isOp(".") && t[p + 1].k == K.ID) { next(); name += "." + ident() }
        val args = ArrayList<TypeRef>()
        if (isOp("<")) {
            args.addAll(typeArgs())
            // `Box<Int>.View`: an inner class of a generic one has the type parameters of both (InnerClasses).
            while (isOp(".") && t[p + 1].k == K.ID && t[p + 1].s in innerNames && !(t[p + 2].k == K.OP && t[p + 2].s == "(")) { next(); name = ident(); args.addAll(typeArgs()) }
        }
        val nullable = if (isOp("?")) { next(); true } else false
        val base = aliases[name]?.takeIf { args.isEmpty() }?.let { a -> TypeRef(a.name, a.args, a.nullable || nullable) }
            ?: genericAliases[name]?.takeIf { it.first.size == args.size }?.let { (tps, rhs) ->
                val a = Subst(tps.zip(args).toMap()).ty(rhs); TypeRef(a.name, a.args, a.nullable || nullable) }
            ?: TypeRef(name, args, nullable)
        return recvFnType(base)
    }

    /** `<A, B>`, or nothing. */
    private fun typeArgs(): List<TypeRef> {
        val args = ArrayList<TypeRef>()
        if (!isOp("<")) return args
        next()
        while (!isOp(">")) {
            // Variance (`in T`, `out T`) is ignored; a star projection is `*`.
            if ((isId("in") || isId("out")) && t[p + 1].k == K.ID) next()
            if (isOp("*")) { next(); args.add(TypeRef("*", emptyList(), false)) } else args.add(type())
            if (isOp(",")) next()
        }
        next()
        return args
    }

    /** The names declared with `inner class`. */
    private val innerNames by lazy { t.indices.filter { i -> i >= 2 && t[i].k == K.ID && t[i - 1].s == "class" && t[i - 2].s == "inner" }.map { t[it].s }.toSet() }

    /** Parameter types of a function type up to its `)`; parameter names (`(x: Int) -> R`) are dropped. */
    private fun fnTypeParams(): List<TypeRef> = nested(1) { val xs = ArrayList<TypeRef>(); while (!isOp(")")) { if (peek().k == K.ID && t[p + 1].k == K.OP && t[p + 1].s == ":") { p += 2 }; xs.add(type()); if (isOp(",")) next() }; xs }

    /** Function type with receiver `R.(A) -> X` after its receiver [base]: TypeRef "$FnR" with args = receiver + params + return. */
    private fun recvFnType(base: TypeRef): TypeRef {
        if (!(isOp(".") && t[p + 1].k == K.OP && t[p + 1].s == "(")) return base
        // Without `->` after the parentheses it is the receiver of an anonymous function (`fun Any?.() = this`).
        val i = afterGroup(p + 1, "(", ")")
        if (!(t[i].k == K.OP && t[i].s == "->")) return base
        next(); next()
        val ps = fnTypeParams()
        expectOp(")"); expectOp("->")
        return TypeRef("\$FnR", listOf(base) + ps + type(), false)
    }

    /** Non-generic `typealias N = T`, collected before parsing so aliases may be used before their declaration. */
    private val aliases = HashMap<String, TypeRef>()
    /** Generic `typealias N<A, B> = T`: type parameters and right-hand side (substituted at each use with arguments). */
    private val genericAliases = HashMap<String, Pair<List<String>, TypeRef>>()

    private fun collectAliases() {
        // CharSequence: only String implements it here (StringBuilder is not a CharSequence value), so it is String.
        aliases["CharSequence"] = TypeRef("String", emptyList(), false)
        // The entry of a map used as a value (see mapLoop).
        for (n in listOf("Map.Entry", "MutableMap.MutableEntry"))
            genericAliases[n] = listOf("K", "V") to TypeRef("MapEntry__", listOf("K", "V").map { TypeRef(it, emptyList(), false) }, false)
        for ((alias, type) in listOf("MutableIterator" to "Iterator", "ClosedFloatingPointRange" to "ClosedRange"))
            genericAliases[alias] = listOf("T") to TypeRef(type, listOf(TypeRef("T", emptyList(), false)), false)
        val save = p
        var depth = 0
        while (peek().k != K.EOF) {
            val tk = peek()
            if (tk.k == K.OP && (tk.s == "{" || tk.s == "(")) depth++
            if (tk.k == K.OP && (tk.s == "}" || tk.s == ")")) depth--
            if (depth == 0 && tk.k == K.ID && tk.s == "typealias" && t[p + 1].k == K.ID && t[p + 2].k == K.OP && t[p + 2].s == "=") {
                p += 3
                val name = t[p - 2].s
                aliases[name] = type()
                continue
            }
            if (depth == 0 && tk.k == K.ID && tk.s == "typealias" && t[p + 1].k == K.ID && t[p + 2].k == K.OP && t[p + 2].s == "<") {
                val save2 = p
                try {
                    p += 2
                    val name = t[p - 1].s
                    val tps = typeParams()
                    if (isOp("=")) { next(); genericAliases[name] = tps to type(); continue }
                } catch (_: CompileError) {}
                p = save2 + 1
                continue
            }
            p++
        }
        p = save
    }

    private fun block(lambda: Boolean = false): Block {
        val returns = if (lambda) LabeledReturns(lambdaLabel()) else null
        expectOp("{")
        val params = ArrayList<String>(); val ptypes = ArrayList<TypeRef?>()
        val outerDecls = pendingDecls; pendingDecls = ArrayList(); bodyLevel++
        val outerDelegs = localDelegs; val delegs = HashSet<String>(); localDelegs = delegs
        val pre = ArrayList<S>()
        if (lambda) lambdaDepth++
        returns?.let { lambdas.add(it) }
        val stmts = try { nested(0) {
            if (lambda) {
                // `x, y: T ->` parameter list (backtracks if it is not one).
                val save = p
                val ps = ArrayList<String>(); val ts = ArrayList<TypeRef?>()
                // Destructured parameters `(a, b) ->` / `[a, b] ->`: a fresh parameter plus componentN locals.
                val destr = ArrayList<Pair<String, List<Pair<String, Boolean>>>>()
                try {
                    skipNL0()
                    while (peek().k == K.ID || isOp("(") || isOp("[")) {
                        if (isOp("(") || isOp("[")) {
                            val close = if (isOp("(")) ")" else "]"
                            next()
                            val names = ArrayList<Pair<String, Boolean>>()
                            while (!isOp(close)) {
                                var isVar = false
                                if ((isId("val") || isId("var")) && t[p + 1].k == K.ID) isVar = next().s == "var"
                                names.add(ident() to isVar)
                                if (isOp(":")) { next(); type() }
                                if (isOp(",")) next() else if (!isOp(close)) fail("expected ','")
                            }
                            next()
                            val d = "\$d${destructN++}"
                            ps.add(d); destr.add(d to names)
                        } else ps.add(ident())
                        ts.add(if (isOp(":")) { next(); type() } else null)
                        if (isOp(",")) next() else break
                    }
                    if (ps.isNotEmpty() && isOp("->")) { next(); params.addAll(ps); ptypes.addAll(ts) } else { p = save; destr.clear() }
                } catch (_: CompileError) { p = save; destr.clear() }
                for ((d, names) in destr) names.forEachIndexed { i, (n, isVar) -> if (n != "_") pre.add(destructVar(d, n, i, isVar, t[p].line)) }
            }
            val ss = ArrayList<S>(pre)
            while (true) {
                skipNL()
                if (isOp("}")) break
                val st = stmt(); ss.addAll(pendingDecls); pendingDecls.clear()
                ss.add(st); ss.addAll(pendingStmts); pendingStmts.clear()
                val tk = t[p]
                if (!(tk.k == K.NL || (tk.k == K.OP && (tk.s == ";" || tk.s == "}")))) fail("expected end of statement")
            }
            ss
        } } finally { pendingDecls = outerDecls; localDelegs = outerDelegs; bodyLevel--; if (lambda) lambdaDepth--; if (returns != null) lambdas.removeAt(lambdas.size - 1) }
        expectOp("}")
        val receiver = returns?.receiver?.let { VarS(it, false, null, NameE("this", line = t[p - 1].line), line = t[p - 1].line) }
        val b = Block(listOfNotNull(receiver) + if (returns?.used == true) returns.lower(stmts) else stmts, params, ptypes)
        return if (delegs.isEmpty()) b else delegLocals(b, delegs)
    }

    private fun controlBody(): Block {
        skipNLOnly()
        if (isOp("{")) return block()
        // What the statement declares first belongs into the body: `for (i in a) m[i, 0] += 1` declares the index.
        val outerDecls = pendingDecls; pendingDecls = ArrayList()
        return try { val st = stmt(); Block(pendingDecls + st) } finally { pendingDecls = outerDecls }
    }

    private fun destructVar(d: String, n: String, i: Int, isVar: Boolean, line: Int): S =
        VarS(n, isVar, null, CallE(MemberE(NameE(d, line = line), "component${i + 1}", false, line = line), emptyList(), emptyList(), null, line = line), line = line)

    /** Modifiers that may precede a local declaration; they have no effect here. */
    private val LOCAL_MODIFIERS = setOf("inline", "tailrec", "operator", "infix", "private", "data", "open", "abstract", "sealed", "enum", "value", "suspend")

    /** A local `fun` / `class` / `object` / `interface` starts at the current token (after optional modifiers). */
    private fun localDeclAhead(): Boolean {
        var i = p
        while (t[i].k == K.ID && t[i].s in LOCAL_MODIFIERS && t[i + 1].k == K.ID) i++
        val k = t[i]; val n = t[i + 1]
        if (k.k != K.ID) return false
        return when (k.s) {
            "fun" -> n.k == K.ID || (n.k == K.OP && n.s == "<")
            "class", "interface" -> n.k == K.ID
            "object" -> n.k == K.ID
            else -> false
        }
    }

    /** Parses a local declaration into a [LocalDeclS]; [liftLocals] hoists it after parsing. */
    private var lambdaDepth = 0
    /** Generic types named by a local declaration that uses `this` inside a lambda: a `$typeHint` for builder inference. */
    private fun typeHint(d: Any, from: Int, line: Int) {
        if (lambdaDepth == 0 || (from until p).none { t[it].k == K.ID && t[it].s == "this" }) return
        val refs = ArrayList<TypeRef>()
        fun fn(f: FunD) { f.ret?.let { refs.add(it) }; f.params.forEach { refs.add(it.type) } }
        when (d) {
            is FunD -> fn(d)
            is ClassD -> { d.fields.forEach { f -> f.type?.let { refs.add(it) } }; d.methods.forEach { fn(it) }; d.superTypeArgs.forEach { (n, a) -> refs.add(TypeRef(n, a, false)) } }
        }
        val gen = refs.filter { it.args.isNotEmpty() }
        if (gen.isNotEmpty()) pendingDecls.add(ExprS(CallE(NameE("\$typeHint", line = line), gen, emptyList(), null, line = line), line = line))
    }

    private fun localDecl(): S {
        val from = p
        var isData = false; var isEnum = false; var isValue = false
        while (peek().s in LOCAL_MODIFIERS && t[p + 1].k == K.ID) {
            when (next().s) { "data" -> isData = true; "enum" -> isEnum = true; "value" -> isValue = true }
        }
        val saved = curClass; val savedLevel = classLevel
        val d: Any = try {
            when {
                isId("fun") -> function()
                isId("interface") -> interfaceDecl()
                isId("object") -> { next(); objectDecl(ident()) }
                else -> {
                    classLevel = bodyLevel
                    val c = classDecl(isEnum)
                    if (isValue) fail("local value classes are not supported")
                    if (isData) dataClass(c) else c
                }
            }
        } finally { curClass = saved; classLevel = savedLevel }
        sawLocal = true
        typeHint(d, from, t[from].line)
        return LocalDeclS(outerThis(d, t[from].line))
    }

    private var outerThisN = 0
    /** Labels of the classes and extension functions being parsed: `this@label` of one of these is not a lambda's receiver. */
    private val enclosing = ArrayList<String>()
    private fun <T> enclosed(label: String?, f: () -> T): T {
        if (label == null) return f()
        enclosing.add(label)
        return try { f() } finally { enclosing.removeAt(enclosing.size - 1) }
    }
    /** A local function (plain `this`) or class (`this@label`) inside a lambda using the enclosing receiver: it reads a
     *  `val $othisN = this` declared before it, so lifting captures it like any local. */
    private fun outerThis(d: Any, line: Int): Any {
        if (lambdaDepth == 0) return d
        val n = "\$othis${outerThisN}"
        var hit = false
        val plain = d is FunD && d.recv == null
        val sub = Subst(emptyMap(), rw = { x -> if (x is NameE && ((plain && x.n == "this") || x.n.startsWith("this@") && x.n.removePrefix("this@") !in enclosing)) { hit = true; NameE(n, line = x.line) } else null })
        val r: Any = when (d) {
            is FunD -> FunD(d.name, d.params, d.ret, d.body?.let { sub.block(it) }, d.exprBody?.let { sub.e(it) }, d.line, d.typeParams, d.recv, isSuspend = d.isSuspend)
            is ClassD -> { val nf = HashMap<FieldD, FieldD>(); fun fd(f: FieldD) = nf.getOrPut(f) { FieldD(f.name, f.type, f.isVar, f.init?.let { sub.e(it) }, f.lateinit, f.modifier) }
                ClassD(d.name, d.fields.map { fd(it) }, d.supers, d.methods.map { m ->
                FunD(m.name, m.params, m.ret, m.body?.let { sub.block(it) }, m.exprBody?.let { sub.e(it) }, m.line, m.typeParams, m.recv, isSuspend = m.isSuspend) }, d.line,
                d.ctorParams, d.inits.map { if (it is Block) sub.block(it) else if (it is FieldD) fd(it) else it }, d.superArgs?.map { sub.e(it) }, d.typeParams, d.enumEntries, d.isValue, d.superTypeArgs) }
            else -> d
        }
        // A local class whose body calls names it does not declare may use the lambda's implicit receiver
        // (`build { class L { init { yield(x) } } }`); the lifting pass decides (RecvLocalClasses).
        var implicit = false
        if (d is ClassD && d.enumEntries == null) {
            val called = HashSet<String>()
            val probe = Subst(emptyMap(), rw = { x -> if (x is CallE && x.callee is NameE) called.add(x.callee.n); null })
            d.methods.forEach { probe.fn(it) }
            d.inits.forEach { if (it is Block) probe.block(it) }
            d.fields.forEach { f -> f.init?.let { probe.e(it) } }
            implicit = (called - ownNames(d)).isNotEmpty()
        }
        if (!hit && !implicit) return d
        if (d is ClassD) RecvLocalClasses.map["${d.name}@${d.line}"] = n
        if (!hit) RecvLocalClasses.implicitOnly.add(n)
        outerThisN++
        pendingDecls.add(VarS(n, false, null, NameE("this", line = line), line = line))
        return r
    }

    private fun stmt(): S {
        val line = peek().line
        if (isContextDecl()) { contextDecl(); if (!localDeclAhead()) noCtx() }
        val s: S = when {
            localDeclAhead() -> localDecl()
            // Loop label `name@ for/while/do`.
            peek().k == K.ID && t[p + 1].k == K.OP && t[p + 1].s == "@" && t[p + 2].k == K.ID && t[p + 2].s in setOf("for", "while", "do") -> {
                val l = next().s; next()
                val x = stmt()
                when (x) { is WhileS -> x.label = l; is ForS -> x.label = l; else -> fail("label on a non-loop") }
                return x
            }
            isId("lateinit") && t[p + 1].k == K.ID && t[p + 1].s == "var" -> {
                next(); next(); val name = ident(); expectOp(":")
                val ty = type(); localDelegs.add(name); lateLocals.add(name); noteReceiverFun(name, ty)
                VarS("\$late\$$name", true, TypeRef(ty.name, ty.args, true), NullL())
            }
            isId("val") || isId("var") || (isOp("[") && t[p + 1].k == K.ID && (t[p + 1].s == "val" || t[p + 1].s == "var")) -> {
                // Full-form positional destructuring `[val a, var b] = x` has no leading keyword.
                val isVar = if (isOp("[")) false else next().s == "var"
                if (isOp("(") || isOp("[")) {
                    // `val (a, b) = x` and position-based `val [a, b] = x` (also `[val a, var b]`): componentN calls.
                    val close = if (isOp("(")) ")" else "]"
                    next()
                    val names = ArrayList<String>(); val vars = HashSet<String>()
                    while (!isOp(close)) { if ((isId("val") || isId("var")) && t[p + 1].k == K.ID) { if (next().s == "var") vars.add(t[p].s) }; names.add(ident()); if (isOp(":")) { next(); type() }; if (isOp(",")) next() }
                    next()
                    expectOp("="); skipNLOnly()
                    val d = "\$d${destructN++}"
                    // The value first: a lambda in it would take the pending statements into its own body.
                    val value = expr()
                    names.forEachIndexed { i, n -> if (n != "_") pendingStmts.add(destructVar(d, n, i, isVar || n in vars, line)) }
                    VarS(d, false, null, value)
                } else {
                val name = ident()
                val ty = if (isOp(":")) { next(); type() } else null
                noteReceiverFun(name, ty)
                if (isId("by")) {
                    next(); skipNLOnly()
                    localDelegs.add(name); localDelegTypes[name] = ty; lateLocals.remove(name)
                    val d = provided(typedLazy(dropLazyMode(expr()), ty), NullL(), name); if (isLazyCall(d)) lazyLocals.add(name) else lazyLocals.remove(name)
                    return VarS("\$dg\$$name", false, null, d, line = line)
                }
                // `val x: T` without an initializer (assigned later, definite assignment is not checked): a variable
                // starting at the type's zero value (null for references).
                if (ty != null && !isOp("=")) return VarS(name, true, ty, zeroOf(ty), line = line)
                expectOp("="); skipNLOnly()
                VarS(name, isVar, ty, expr())
                }
            }
            isId("while") -> {
                next(); expectOp("(")
                val c = nested(1) { expr() }
                expectOp(")")
                WhileS(c, controlBody())
            }
            isId("do") -> {
                next()
                val body = controlBody()
                while (t[p].k == K.NL || (t[p].k == K.OP && t[p].s == ";")) p++
                if (!isId("while")) fail("expected 'while'")
                next(); expectOp("(")
                val c = nested(1) { expr() }
                expectOp(")")
                WhileS(c, body, isDo = true)
            }
            isId("for") -> {
                next(); expectOp("(")
                val names = ArrayList<String>()
                val vars = HashSet<String>()
                val (n, it) = nested(1) {
                    val n = if (isOp("(") || isOp("[")) {
                        val close = if (isOp("(")) ")" else "]"
                        next()
                        while (!isOp(close)) {
                            // `[var a]` in a for header used to drop the `var` and bind a val.
                            if ((isId("val") || isId("var")) && t[p + 1].k == K.ID) { if (next().s == "var") vars.add(t[p].s) }
                            names.add(ident())
                            if (isOp(":")) { next(); type() }
                            if (isOp(",")) next()
                        }
                        next()
                        "\$d${destructN++}"
                    } else ident()
                    if (ident() != "in") fail("expected 'in'"); n to expr()
                }
                expectOp(")")
                val body = controlBody()
                val pre = names.mapIndexedNotNull { i, x -> if (x == "_") null else destructVar(n, x, i, x in vars, line) }
                ForS(n, it, if (pre.isEmpty()) body else Block(pre + body.stmts, body.params, body.paramTypes))
            }
            isId("break") || isId("continue") -> JumpS(next().s == "break").also { j ->
                if (t[p].k == K.OP && t[p].s == "@" && t[p + 1].k == K.ID) { next(); j.label = next().s }
            }
            isId("return") -> {
                returnStmt()
            }
            else -> {
                val e = expr()
                val tk = t[p]
                when {
                    tk.k == K.OP && tk.s in ASSIGN_OPS -> { p++; skipNLOnly(); val v = expr(); if (e is CallE && e in multiIdx) multiIndexAssign(e, tk.s, v) else AssignS(e, tk.s, v) }
                    tk.k == K.OP && (tk.s == "++" || tk.s == "--") -> { p++; IncS(e, tk.s) }
                    else -> ExprS(e)
                }
            }
        }
        s.line = line
        return s
    }

    fun expr(): E = binary(0)

    // Precedence levels, lowest first.
    private val levels: List<Set<String>> = listOf(
        setOf("||"), setOf("&&"), setOf("==", "!=", "===", "!=="), setOf("<", ">", "<=", ">="), IN_OPS,
        setOf("?:"), INFIX_FUNS, setOf(".."), setOf("+", "-"), setOf("*", "/", "%"),
    )

    private fun binary(level: Int): E {
        if (level == levels.size) {
            var e = prefix()
            while (isId("as")) {
                val ln = next().line
                val safe = if (isOp("?")) { next(); true } else false
                e = AsE(e, type(), safe, line = ln)
            }
            return e
        }
        var l = binary(level + 1)
        while (true) {
            val tk = peek()
            if (levels[level] === IN_OPS) {
                // `x in r` / `x !in r` (the lexer splits `!in` into `!` and `in`).
                val negIs = tk.k == K.OP && tk.s == "!" && t[p + 1].k == K.ID && t[p + 1].s == "is"
                if (negIs || (tk.k == K.ID && tk.s == "is")) {
                    p += if (negIs) 2 else 1
                    l = IsE(l, type(), negIs, line = tk.line)
                    continue
                }
                val neg = tk.k == K.OP && tk.s == "!" && t[p + 1].k == K.ID && t[p + 1].s == "in"
                if (!neg && !(tk.k == K.ID && tk.s == "in")) return l
                p += if (neg) 2 else 1; skipNLOnly()
                l = BinE(if (neg) BinOp.NOT_IN else BinOp.IN, l, binary(level + 1), line = tk.line)
                continue
            }
            if (levels[level] === INFIX_FUNS && tk.k == K.ID && tk.s in userInfix) {
                p++; skipNLOnly()
                l = CallE(MemberE(l, tk.s, false, line = tk.line), emptyList(), listOf(binary(level + 1)), null).also { it.line = tk.line; it.infix = true }
                continue
            }
            val ok = if (levels[level] === INFIX_FUNS) tk.k == K.ID && tk.s in INFIX_FUNS else tk.k == K.OP && tk.s in levels[level]
            if (!ok) return l
            p++; skipNLOnly()
            l = BinE(BinOp.of(tk.s), l, binary(level + 1), line = tk.line)
        }
    }

    private fun prefix(): E {
        // Prefix `++x` / `--x`: a PostIncE whose op is "pre++"/"pre--" (yields the new value).
        if (t[p].k == K.OP && (t[p].s == "++" || t[p].s == "--")) {
            val tk = next()
            val e = prefix()
            if (e !is NameE && e !is MemberE && e !is IndexE && e !in multiIdx) fail("${tk.s} needs an assignable operand", tk)
            return PostIncE(e, "pre" + tk.s, line = tk.line)
        }
        val tk = peek()
        if (tk.k == K.OP && (tk.s == "-" || tk.s == "!" || tk.s == "+")) {
            p++
            if (tk.s == "-" && peek().k == K.INT && peek().minLongOnly && !(t[p + 1].k == K.OP && (t[p + 1].s == "." || t[p + 1].s == "?."))) {
                next()
                return IntL(Long.MIN_VALUE, long = true, unsigned = false)
            }
            val e = prefix()
            return if (tk.s == "+" && (e is IntL || e is DblL)) e else UnE(when (tk.s) { "-" -> UnOp.NEG; "!" -> UnOp.NOT; else -> UnOp.PLUS }, e, line = tk.line)
        }
        return postfix()
    }

    private fun args(): List<E> {
        expectOp("(")
        val a = nested(1) {
            val xs = ArrayList<E>()
            while (!isOp(")")) {
                if (peek().k == K.ID && t[p + 1].k == K.OP && t[p + 1].s == "=") { val n = ident(); next(); xs.add(NamedE(n, if (isOp("*")) { val l = next().line; UnE(UnOp.SPREAD, expr(), line = l) } else expr())) }
                else if (isOp("*")) { val l = next().line; xs.add(UnE(UnOp.SPREAD, expr(), line = l)) } else xs.add(expr())
                commaOr(")")
            }
            xs
        }
        expectOp(")")
        return a
    }

    /** `null.also { log() }`, a null result with a side effect: the statements of the block, then the literal null. */
    private fun nullAlso(b: Block, line: Int): E {
        val name = b.params.firstOrNull() ?: "it"
        val stmts = Subst(emptyMap(), rw = { x -> if (x is NameE && x.n == name) NullL() else null }).block(b).stmts
        return WhenE(null, listOf(WhenBranch(null, Block(stmts + ExprS(NullL().also { it.line = line }, line = line)))), line = line)
    }

    /** `"literal".trimIndent()` / `.trimMargin()` on a constant string: folded at compile time. */
    private fun foldStr(e: E, a: List<E>, lam: Block?): E? {
        if (e !is MemberE || e.recv !is StrL || lam != null || !e.recv.isConstant) return null
        val text = e.recv.text
        val r = when {
            e.n == "trimIndent" && a.isEmpty() -> text.trimIndent()
            e.n == "trimMargin" && a.isEmpty() -> text.trimMargin()
            e.n == "trimMargin" && a.size == 1 && a[0] is StrL && (a[0] as StrL).isConstant -> {
                val prefix = (a[0] as StrL).text
                // Kotlin throws at run time for a blank prefix; keep that behaviour instead of crashing the compiler.
                if (prefix.isBlank()) return CallE(NameE("\$throw", line = e.line), emptyList(),
                    listOf(CallE(NameE("IllegalArgumentException", line = e.line), emptyList(),
                        listOf(strL("marginPrefix must be non-blank string.")), null)), null)
                text.trimMargin(prefix)
            }
            else -> return null
        }
        return strL(r)
    }

    /** Arguments kept in place: literals, lambdas and spreads `*xs` (a spread is not a value of its own). */
    private fun constArg(a: E) = a is LambdaE || (a is UnE && a.op == UnOp.SPREAD) || a is IntL || a is BoolL || a is CharL || a is DblL || a is NullL ||
        (a is StrL && a.isConstant)

    /**
     * Kotlin evaluates call arguments in source order, but the backend places named arguments in parameter order.
     * A call with named arguments and side-effecting arguments is rewritten to
     * `when { else -> { val $a0 = x; val $a1 = y; f(b = $a0, a = $a1) } }` so evaluation order is preserved.
     */
    private fun inSourceOrder(callee: E, a: List<E>, lam: Block?): E {
        val plain = CallE(callee, emptyList(), a, lam)
        if (a.none { it is NamedE }) return plain
        if (!(callee is NameE || callee is MemberE)) return plain
        val inner = a.map { if (it is NamedE) it.e else it }
        val complex = { x: E -> !constArg(x) && x !is NameE }
        if (inner.none(complex)) return plain
        val line = t[p - 1].line
        val pre = ArrayList<S>()
        fun hoist(v: E): E {
            val tmp = "\$a${argTmp++}"
            pre.add(VarS(tmp, false, null, v, line = line))
            return NameE(tmp, line = line)
        }
        // The receiver is evaluated before the arguments (a plain name cannot have side effects).
        var callee2 = callee
        if (callee is MemberE && complex(callee.recv) && !callee.safe) callee2 = MemberE(hoist(callee.recv), callee.n, false, line = callee.line)
        val args = a.mapIndexed { i, x ->
            val v = inner[i]
            // A name only needs a temporary when a later argument may change it; keeping it keeps smart casts.
            if (constArg(v) || (v is NameE && inner.drop(i + 1).none(complex))) x else {
                val n = hoist(v)
                if (x is NamedE) NamedE(x.name, n, line = x.line) else n
            }
        }
        val call = CallE(callee2, emptyList(), args, lam, line = line)
        return WhenE(null, listOf(WhenBranch(null, Block(pre + ExprS(call, line = line)))), line = line)
    }

    private fun postfix(): E {
        var e = primary()
        while (true) {
            // A line starting with `.` / `?.` continues the expression (no statement can start with them).
            if (t[p].k == K.NL) {
                var j = p; while (t[j].k == K.NL) j++
                if (t[j].k == K.OP && (t[j].s == "." || t[j].s == "?.")) p = j
            }
            val tk = peek()
            // `f l@ { ... }`
            if (labeledLambda() && !noBraceCall && (e is MemberE || (e is NameE && e.n !in NO_TRAILING))) { p += 2; e = CallE(e, emptyList(), emptyList(), block(lambda = true), line = tk.line); continue }
            if (tk.k != K.OP) break
            val line = tk.line
            e = when (tk.s) {
                ".", "?." -> {
                    p++; skipNLOnly()
                    val init = initializedCheck(e)
                    // `recv.(fnExpr)(args)`: a function-with-receiver value called on recv, i.e. `fnExpr(recv, args)`.
                    if (init != null) { e = init; continue }
                    if (tk.s == "." && isOp("(")) {
                        val f = primary()
                        if (!isOp("(")) fail("expected '(' after 'recv.(function)'", peek())
                        val a = args()
                        e = CallE(f, emptyList(), listOf(e) + a, null, line = line)
                        continue
                    }
                    val m = MemberE(e, ident(), tk.s == "?.", line = line)
                    // `recv.f<Int>(args)`: explicit type arguments of a member call.
                    explicitTypeArgs()?.let { ta ->
                        val a = if (isOp("(")) args() else emptyList()
                        val lam = trailingLambda()
                        CallE(m, ta, a, lam)
                    } ?: m
                }
                "(" -> {
                    val a = args()
                    val lam = trailingLambda()
                    // `xs.forEach({ ... })` and `xs.forEach(::println)` are `xs.forEach { ... }`.
                    val only = if (lam == null && e is MemberE && e.n in LAMBDA_METHODS) a.singleOrNull() as? LambdaE else null
                    if (only != null) CallE(e, emptyList(), emptyList(), only.body)
                    else if (e is StrL) CallE(MemberE(e, "invoke", false, line = line), emptyList(), a, lam)
                    else foldStr(e, a, lam) ?: inSourceOrder(e, a, lam)
                }
                "[" -> { p++
                    val ix = nested(1) { val l = arrayListOf(expr()); while (isOp(",")) { next(); skipNL0(); l.add(expr()) }; l }
                    expectOp("]")
                    // `a[i, j]`: multi-argument indexing is a direct `get(i, j)` call (assignments: see [multiIndexAssign]).
                    if (ix.size == 1) IndexE(e, ix[0]) else CallE(MemberE(e, "get", false, line = tk.line), emptyList(), ix, null).also { it.line = tk.line; multiIdx.add(it) } }
                "!!" -> { p++; UnE(UnOp.NOT_NULL, e, line = tk.line) }
                // Callable reference `recv::name`: UnE(REF, recv, "name").
                // Class literal `T::class` / `e::class`: UnE(UnOp.CLASS_LIT, e) (resolved by the backend to a KClass).
                "::" -> { p++; if (isId("class")) { next(); UnE(UnOp.CLASS_LIT, e) } else UnE(UnOp.REF, e, ident()) }
                "++", "--" -> if (e is NameE || e is MemberE || e is IndexE || e in multiIdx) { p++; PostIncE(e, tk.s) } else break
                "{" -> if (e is MemberE && e.recv is NullL && e.n == "also") nullAlso(block(lambda = true), line)
                    else if (!noBraceCall && (e is MemberE || e is StrL || (e is NameE && e.n !in NO_TRAILING)))
                        CallE(if (e is StrL) MemberE(e, "invoke", false, line = line) else e, emptyList(), emptyList(), block(lambda = true)) else break
                else -> break
            }
            e.line = line
        }
        return e
    }

    private fun templateExpression(part: TemplateCode): E {
        val parser = Parser(Lexer(part.code, part.line).lex())
        parser.userInfix.addAll(userInfix)
        parser.depth[0] = 1
        // What `this@C` and `return@f` mean there.
        parser.curClass = curClass; parser.curFun = curFun; parser.lambdas = lambdas; parser.enclosing.addAll(enclosing)
        val expression = parser.expr()
        if (parser.peek().k != K.EOF) parser.fail("unexpected token in string template")
        return expression
    }

    private fun primary(): E {
        // `context(c: C) fun R.() = ...`: an anonymous function with context parameters (function() takes them).
        if (isContextDecl()) { contextDecl(); if (!isId("fun")) fail("expected an anonymous function after 'context(...)'") }
        val label = if (peek().k == K.ID && t[p + 1].k == K.OP && t[p + 1].s == "@" && t[p + 2].k == K.ID && t[p + 2].s == "fun" || labeledLambda()) ident().also { next() } else null
        if (isOp("::")) {
            // `::name`: a reference without receiver (NullL stands for "none").
            val l = next().line
            if (isId("class")) fail("class literals are not supported")
            val n = ident()
            // `println` and `print` are built in and take any value: the lambda `{ println(it) }`, typed by its use.
            if (n == "println" || n == "print") return LambdaE(Block(listOf(ExprS(CallE(NameE(n, line = l), emptyList(), listOf(NameE("it", line = l)), null, line = l), line = l))), line = l)
            return UnE(UnOp.REF, NullL(), n, line = l)
        }
        val tk = next()
        val e: E = when (tk.k) {
            K.INT -> if (tk.minLongOnly) fail("integer literal out of range: ${tk.s}", tk) else IntL(tk.num, tk.isLong, tk.unsigned)
            K.CHAR -> CharL(tk.num)
            K.DBL -> DblL(tk.dbl, tk.flt)
            K.STR -> StrL(tk.parts.map {
                if (it is TemplateCode) templateExpression(it) else StrText(it as String)
            })
            K.ID -> when (tk.s) {
                "object" -> if (isOp(":") || isOp("{")) anonObject(tk.line) else fail("unexpected 'object'", tk)
                // Anonymous function: declared as a local function before the statement, used as `::name`.
                // Outside bodies (top-level property initializers) nothing can be captured, so it is a top-level function.
                "fun" -> if (isOp("(") || peek().k == K.ID) {
                    p--
                    val n = "\$af${anonN++}"
                    val sv = anonFun; val svl = anonLabel; anonFun = n; anonLabel = label
                    val fd = try { function() } finally { anonFun = sv; anonLabel = svl }
                    if (bodyLevel > 0) { pendingDecls.add(LocalDeclS(fd, line = tk.line)); sawLocal = true } else topAnonFuns.add(fd)
                    UnE(UnOp.REF, if (fd.recv != null) NameE(fd.recv.name, line = tk.line) else NullL(), n, line = tk.line)
                } else fail("unexpected 'fun'", tk)
                "true", "false" -> if (tk.quoted) NameE(tk.s) else BoolL(tk.s == "true")
                "null" -> if (tk.quoted) NameE(tk.s) else NullL()
                "if" -> ifExpr()
                "when" -> whenExpr()
                "try" -> tryExpr()
                "throw" -> CallE(NameE("\$throw", line = tk.line), emptyList(), listOf(expr()), null)
                // `return` / `break` / `continue` used as an expression (`x ?: return 0`, `a + continue`): a block
                // expression whose only statement jumps (type Nothing).
                "return", "break", "continue" -> {
                    p--
                    val j = stmt()
                    WhenE(null, listOf(WhenBranch(null, Block(listOf(j)))), line = tk.line)
                }
                // `this@C` in class C: the class instance even inside receiver lambdas (NativeBackend's `$self`).
                "this" -> if (t[p].k == K.OP && t[p].s == "@" && t[p + 1].k == K.ID) { p++; val l = ident(); NameE(if (l == curClass) "\$self" else lambdaThis(l) ?: "this@$l") } else NameE("this")
                // `super<I>.f()`: the supertype is part of the name (InterfaceSupers).
                "super" -> if (isOp("<")) { next(); val s = type().name; expectOp(">"); NameE("super<$s") } else NameE("super")
                else -> {
                    if (tk.s in GENERIC_CALLS && t[p].k == K.OP && t[p].s == "<") {
                        p++
                        val ta = ArrayList<TypeRef>()
                        while (!isOp(">")) { ta.add(type()); if (isOp(",")) next() }
                        next()
                        CallE(NameE(tk.s, line = tk.line), ta, args(), null)
                    } else explicitTypeArgs(REF_AFTER_TYPE_ARGS)?.let { ta ->
                        // `Array<String>::firstElement`: the type arguments ride along in RefTypeArgs.
                        NameE(tk.s).also { RefTypeArgs.map[it] = ta }
                    } ?: explicitTypeArgs()?.let { ta ->
                        // `f<T>(args) { lambda }` or `f<T> { lambda }`
                        val a = if (isOp("(")) args() else emptyList()
                        val lam = trailingLambda()
                        // Constructor through a generic type alias: `ST<Int>(...)` -> the aliased class with substituted arguments.
                        val al = genericAliases[tk.s]?.takeIf { it.first.size == ta.size }?.let { (tps, rhs) -> Subst(tps.zip(ta).toMap()).ty(rhs) }
                        if (al != null) CallE(NameE(al.name, line = tk.line), al.args, a, lam)
                        else CallE(NameE(tk.s, line = tk.line), ta, a, lam)
                    } ?: genericAliases[tk.s]?.takeIf { (tps, rhs) -> t[p].k == K.OP && t[p].s == "(" && rhs.args.map { it.name } == tps && rhs.args.none { it.args.isNotEmpty() || it.nullable } }
                        ?.let { NameE(it.second.name) }
                    // `typealias Row = DoubleArray`: `Row(2) { ... }` calls its constructor, `Row.x` is about its companion.
                    ?: aliases[tk.s]?.takeIf { !it.name.startsWith("\$") && t[p].k == K.OP && t[p].s in ALIAS_USE }?.let { al ->
                        if (al.args.isEmpty() || !isOp("(")) NameE(al.name) else CallE(NameE(al.name, line = tk.line), al.args, args(), trailingLambda())
                    }
                    ?: NameE(tk.s)
                }
            }
            K.OP -> if (tk.s == "{") { p--; LambdaE(block(lambda = true)) } else if (tk.s == "(") {
                val x = nested(1) { expr() }
                expectOp(")")
                if (x is MemberE && x.safe || x is IndexE && x.recv is MemberE && x.recv.safe) x.groupedSafe = true
                x
            }
                else if (tk.s == "[") {
                    // Collection literal `[a, b]`: typed from its expected type by [collLiterals].
                    val items = nested(1) { val l = ArrayList<E>(); skipNL0(); while (!isOp("]")) { l.add(expr()); if (isOp(",")) { next(); skipNL0() } else break }; l }
                    expectOp("]"); seenCollLit = true
                    CallE(NameE(COLL_LIT, line = tk.line), emptyList(), items, null)
                } else fail("unexpected operator", tk)
            else -> fail("unexpected token", tk)
        }
        if (e.line == 0) e.line = tk.line
        return e
    }

    /** What follows the name of a type alias that stands for a class in an expression. */
    private val ALIAS_USE = setOf("(", ".")

    /** `f<Int, String>(...)`: speculatively parses explicit type arguments before a call; backtracks otherwise. */
    private fun explicitTypeArgs(after: Set<String> = CALL_AFTER_TYPE_ARGS): List<TypeRef>? {
        if (!(t[p].k == K.OP && t[p].s == "<" && t[p + 1].k == K.ID)) return null
        val save = p
        try {
            p++
            val ta = ArrayList<TypeRef>()
            while (!isOp(">")) { ta.add(type()); if (isOp(",")) next() else if (!isOp(">")) { p = save; return null } }
            next()
            if (t[p].k == K.OP && t[p].s in after) return ta
        } catch (_: CompileError) {}
        p = save
        return null
    }

    private fun tryExpr(): E {
        val body = block()
        val catches = ArrayList<Catch>()
        var fin: Block? = null
        while (true) {
            val save = p
            while (t[p].k == K.NL) p++
            if (isId("catch")) {
                next(); expectOp("(")
                val n = ident(); expectOp(":"); val ty = type()
                expectOp(")")
                catches.add(Catch(n, ty, block()))
            } else if (isId("finally")) { next(); fin = block(); break }
            else { p = save; break }
        }
        if (catches.isEmpty() && fin == null) fail("try needs a catch or finally block")
        return TryE(body, catches, fin)
    }

    private fun ifExpr(): E {
        expectOp("(")
        val c = nested(1) { expr() }
        expectOp(")")
        val th = controlBody()
        val save = p
        while (t[p].k == K.NL || (t[p].k == K.OP && t[p].s == ";")) p++
        if (t[p].k == K.ID && t[p].s == "else") {
            p++
            skipNLOnly()
            val el = if (isId("if")) { val l = next().line; Block(listOf(ExprS(ifExpr().also { it.line = l }))) } else controlBody()
            return IfE(c, th, el)
        }
        p = save
        return IfE(c, th, null)
    }

    /** A `when` branch condition; with a subject, `is T`, `!is T`, `in r` and `!in r` test the subject (`$subj`). */
    private fun whenCond(hasSubj: Boolean): E {
        if (hasSubj) {
            val tk = peek()
            val neg = tk.k == K.OP && tk.s == "!" && t[p + 1].k == K.ID && (t[p + 1].s == "is" || t[p + 1].s == "in")
            val kw = if (neg) t[p + 1].s else if (tk.k == K.ID && (tk.s == "is" || tk.s == "in")) tk.s else null
            if (kw != null) {
                p += if (neg) 2 else 1
                val s = NameE("\$subj", line = tk.line)
                return (if (kw == "is") IsE(s, type(), neg) else BinE(if (neg) BinOp.NOT_IN else BinOp.IN, s, expr())).also { it.line = tk.line }
            }
        }
        return expr()
    }

    /** `is A if x > 0 ->` and `else if x > 0 ->` of a `when` with a subject: `\$guard(condition, guard)`, see [guardOf]. */
    private fun guarded(cond: E): E {
        val l = next().line
        return CallE(NameE(GUARD, line = l), emptyList(), listOf(cond, expr()), null, line = l)
    }

    private fun whenExpr(): E {
        // `when (val x = e) { ... }`: `x` is a local of the `when` and its subject.
        var local: VarS? = null
        val subj = if (isOp("(")) {
            next()
            val s = nested(1) {
                skipNL()
                if (isId("val") && t[p + 1].k == K.ID) {
                    val line = next().line; val name = ident()
                    val type = if (isOp(":")) { next(); type() } else null
                    skipNL(); expectOp("=")
                    local = VarS(name, false, type, expr(), line = line)
                    NameE(name, line = line)
                } else expr()
            }
            expectOp(")"); s
        } else null
        expectOp("{")
        val branches = nested(0) {
            val bs = ArrayList<WhenBranch>()
            while (true) {
                skipNL()
                if (isOp("}")) break
                val conds: List<E>? = if (isId("else")) { next(); if (subj != null && isId("if")) listOf(guarded(BoolL(true))) else null } else {
                    val cs = arrayListOf(whenCond(subj != null))
                    while (isOp(",")) { next(); skipNLOnly(); cs.add(whenCond(subj != null)) }
                    if (subj != null && cs.size == 1 && isId("if")) listOf(guarded(cs[0])) else cs
                }
                expectOp("->")
                bs.add(WhenBranch(conds, controlBody()))
            }
            bs
        }
        expectOp("}")
        val res = WhenE(subj, branches)
        return local?.let { WhenE(null, listOf(WhenBranch(null, Block(listOf(it, ExprS(res, line = it.line))))), line = it.line) } ?: res
    }
}
