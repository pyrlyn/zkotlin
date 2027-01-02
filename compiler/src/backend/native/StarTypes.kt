package zkotlin

// `Box<*>` as a type of its own, where the static type of the value does not say what the star is: a result, a property, a
// list of different boxes, the parameter of a function type, a value cast from `Any`. Every `Box<T>` then implements an
// interface `Star$$Box` with the members that Kotlin allows on a `Box<*>`; a result of the type T is an `Any?` there. The
// interface and the methods behind it exist only in programs that use the type.

/** The name of the type `n<*>`. */
internal fun starName(n: String) = STAR_TYPE + n

private const val STAR_TYPE = "Star\$\$"

/** The methods of the class that the interface's methods call: a name of their own, since the results may differ. */
private const val FORWARD = "\$star\$"

/** The vtable slot of the method [m] of the interface [iface]. */
internal fun slotOf(iface: String, m: String) = if (iface.startsWith(STAR_TYPE)) FORWARD + m else m

private val STAR_NAME = Regex("Star\\$\\$(\\w+)")

/** An error message with the star types as the program writes them. */
internal fun starMessage(msg: String): String {
    val m = STAR_NAME.replace(msg) { "${it.groupValues[1]}<*>" }
    return if (m == msg || !msg.startsWith("unknown ")) m else "$m; a star projection has no members that take a value of the type argument, and one whose result may be such a value needs a declared type"
}

/** `$starAny(x)`: the result [x] of a forwarding method as an `Any?`. */
internal const val AS_ANY = "\$starAny"

/** A value of a type that cannot be an `Any` (`Unit`, a C pointer) is only an error if it is used. */
internal fun NativeBackend.starAny(x: E): Val {
    val v = genExpr(x); val any = anyTy()
    if (v.t is Ty.Cls || v.t is Ty.Iface || v.t is Ty.NBox || v.t != Ty.RawPtr && anyBoxName(v.t) != null) return coerce(v, any)
    val refuse = Block(listOf(ExprS(CallE(NameE("error", line = line), emptyList(), listOf(strL("a value of the type ${v.t} cannot be used as Any")), null, line = line), line = line)))
    // `Box(null)` holds a null without a type.
    if (v.t == Ty.RawPtr) withTemps(listOf(v)) { (p) -> genStmt(ExprS(IfE(BinE(BinOp.NE, p, NullL(line), line = line), refuse, null, line = line), line = line)); Val("", Ty.Unit) }
    else { releaseIfOwned(v); genStmt(refuse.stmts[0]) }
    return Val("null", any)
}

/**
 * Asks for the member [n] of the star type [t] where the declaration has no result type: the instances of the class say
 * what it is. Results that differ depend on the type argument, so they are an `Any?`; one that all have in common may depend
 * on it too if it is the type argument of all of them, which is an error.
 */
internal fun NativeBackend.needStarMember(t: Ty, n: String) {
    val of = (t as? Ty.Iface)?.name?.takeIf { it.startsWith(STAR_TYPE) }?.removePrefix(STAR_TYPE) ?: return
    val cd = genericClasses[of] ?: return
    val prop = "\$prop\$$n"
    val m = cd.methods.firstOrNull { it.name == n || it.name == prop }
    if (m != null && (m.ret != null || m.typeParams.isNotEmpty() || m.recv != null || m.isSuspend || m.params.any { p -> cd.typeParams.any { mentions(p.type, it) } })) return
    if (m == null && cd.fields.none { it.name == n && it.type == null }) return
    val results = classes.values.mapNotNull { c ->
        val args = instOrigin[c.name]?.takeIf { it.first == of }?.second ?: return@mapNotNull null
        val r = if (m != null) methodSigs["${c.name}.${m.name}"]?.ret else c.fields.firstOrNull { it.first == n }?.second
        r?.let { it to args }
    }
    val r = results.firstOrNull()?.first ?: return
    val ret = if (results.any { it.first != r }) TypeRef("Any", emptyList(), true)
        else if (tyRef(r).let { t -> results.any { (_, args) -> args.none { mentions(t, it.name) } } }) tyRef(r) else return
    missing.getOrPut("$t.$n") { NeedStarMember(of, FunD(m?.name ?: prop, m?.params.orEmpty().map { starParam(it, it.type) }, ret, null, null, cd.line)) }
}

/** The parameter [p] on a star type: a default value that is no literal may need the object, so it has to be given. */
private fun starParam(p: Param, t: TypeRef) =
    Param(p.name, t, p.default?.takeIf { d -> d is IntL || d is BoolL || d is NullL || d is CharL || d is StrL && d.parts.none { it is E } }, p.vararg, p.ctx)

internal fun isStar(t: TypeRef) = t.name == "*"

/** The type argument of a star parameter ([starParams]) whose value is a `Box<*>` itself. */
internal val STAR_TY = Ty.Iface("*")

/** The star types a program uses, made from its generic declarations. */
internal class StarTypes(p: Program) {
    private val classes = p.classes.associateBy { it.name }
    private val ifaces = p.ifaces.associateBy { it.name }
    private val used = LinkedHashMap<String, InterfaceD>()
    private val forwards = HashMap<String, List<FunD>>()
    val all: Collection<InterfaceD> get() = used.values.map { d -> InterfaceD(d.name, d.methods, d.line, emptyList(), supers(d.name)) }

    /** Adds the type `n<*>`; false if the program has it. */
    fun add(n: String): Boolean {
        if (starName(n) in used) return false
        val cd = classes[n]; val methods = LinkedHashMap<String, FunD>()
        if (cd != null) members(cd, cd.typeParams.associateWith { OPEN }, methods)
        else ifaces.getValue(n).let { d -> val s = Subst(d.typeParams.associateWith { OPEN }); d.methods.forEach { m -> method(m, null, s)?.let { methods[m.name] = it } } }
        used[starName(n)] = InterfaceD(starName(n), methods.values.toList(), cd?.line ?: ifaces.getValue(n).line)
        return true
    }

    /** Adds the member [m], whose result type the declaration does not tell, to the type `n<*>`. */
    fun addMember(n: String, m: FunD) {
        val d = used.getValue(starName(n))
        used[d.name] = InterfaceD(d.name, d.methods + m, d.line)
        forwards.clear()
    }

    /** The generic supertypes of `n<*>` that are used as star types too, and its plain interfaces. */
    private fun supers(star: String): List<String> {
        val out = LinkedHashSet<String>()
        fun visit(n: String) {
            for (s in classes[n]?.supers ?: ifaces[n]?.supers ?: return) {
                if (starName(s) in used) out.add(starName(s)) else if (ifaces[s]?.typeParams?.isEmpty() == true) out.add(s)
                visit(s)
            }
        }
        visit(star.removePrefix(STAR_TYPE))
        return out.toList()
    }

    /** The members of [c], also the inherited ones, with the type arguments [env]. */
    private fun members(c: ClassD, env: Map<String, TypeRef>, out: LinkedHashMap<String, FunD>) {
        val s = Subst(env)
        for (f in c.fields) {
            val get = "\$prop\$${f.name}"; val set = "\$set\$${f.name}"
            if (f.name.startsWith("\$") || get in out) continue
            val t = s.ty(f.type ?: f.init?.let { literalType(it, c) } ?: continue)
            val r = result(t) ?: continue
            out[get] = FunD(get, emptyList(), r, null, null, c.line)
            if (f.isVar && !isOpen(t)) out[set] = FunD(set, listOf(Param("v\$", r)), UNIT, null, null, c.line)
        }
        for (m in c.methods) if (m.name !in out) method(m, c, s)?.let { out[m.name] = it }
        val sup = c.superClass?.let { classes[it] } ?: return
        members(sup, sup.typeParams.zip(c.superTypeArgs[sup.name].orEmpty().map { s.ty(it) }).toMap(), out)
    }

    /** [m] as a member of the star type, or null if it takes a value of a type that is not known there. */
    private fun method(m: FunD, c: ClassD?, s: Subst): FunD? {
        if (m.typeParams.isNotEmpty() || m.isSuspend || m.recv != null || m.name in ANY_METHODS || m.name.startsWith("\$") && !m.name.startsWith("\$prop\$") && !m.name.startsWith("\$set\$")) return null
        val params = m.params.map { starParam(it, s.ty(it.type)) }
        if (params.any { isOpen(it.type) || it.ctx }) return null
        val ret = result(s.ty(m.ret ?: if (m.exprBody == null) UNIT else literalType(m.exprBody, c) ?: return null)) ?: return null
        return FunD(m.name, params, ret, null, null, m.line)
    }

    /** The type of a result: `Any?` for the star itself, null for a type with a star inside that no value has. */
    private fun result(t: TypeRef): TypeRef? = when {
        t.name == OPEN.name -> TypeRef("Any", emptyList(), true)
        t.args.isNotEmpty() && (t.name in classes || t.name in ifaces) && t.args.all { it.name == OPEN.name || isStar(it) } -> TypeRef(t.name, t.args.map { TypeRef("*", emptyList(), false) }, t.nullable)
        else -> t.takeIf { !isOpen(t) }
    }

    /** The type of the body of `fun name() = "box"` where it does not need the type arguments. */
    private fun literalType(e: E, c: ClassD?): TypeRef? = when (e) {
        is StrL -> "String"
        is BoolL -> "Boolean"
        is CharL -> "Char"
        is IntL -> if (e.unsigned) null else if (e.long || e.v !in Int.MIN_VALUE..Int.MAX_VALUE) "Long" else "Int"
        is DblL -> if (e.f32) "Float" else "Double"
        is IsE -> "Boolean"
        is BinE -> if (e.op in COMPARISONS) "Boolean" else if (e.op == BinOp.PLUS && e.l is StrL) "String" else null
        is NameE -> return c?.fields?.firstOrNull { it.name == e.n }?.type
        else -> null
    }?.let { TypeRef(it, emptyList(), false) }

    /** [cs] with the star types they have: `Box$Int` implements `Star$$Box`. [origin]: what an instance is made of. */
    fun implement(cs: List<ClassD>, instances: List<InterfaceD>, origin: Map<String, Pair<String, List<TypeRef>>>): List<ClassD> {
        if (used.isEmpty()) return cs
        val byName = cs.associateBy { it.name }
        val above = instances.associate { it.name to it.supers }
        fun stars(c: ClassD): Set<String> {
            val out = LinkedHashSet<String>(); val seen = HashSet<String>()
            fun iface(n: String) { if (!seen.add(n)) return; origin[n]?.let { out.add(starName(it.first)) }; above[n]?.forEach { iface(it) } }
            origin[c.name]?.let { out.add(starName(it.first)) }
            for (s in c.supers) if (s != c.superClass) iface(s)
            out.retainAll(used.keys)
            return out
        }
        fun inherited(c: ClassD): Set<String> = c.superClass?.let { byName[it] }?.let { stars(it) + inherited(it) }.orEmpty()
        return cs.map { c ->
            val own = stars(c) - inherited(c)
            if (own.isEmpty()) return@map c
            val added = forwards.getOrPut("${c.name} $own") {
                own.flatMap { used.getValue(it).methods }.distinctBy { it.name }.map { m -> forward(m, c.line) }
            }
            ClassD(c.name, c.fields, c.supers + own, c.methods + added, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
        }
    }

    /** The method of a class behind the interface's [m]. */
    private fun forward(m: FunD, line: Int): FunD {
        val self = NameE("this", line = m.line)
        if (m.name.startsWith("\$set\$")) {
            val set = AssignS(MemberE(self, m.name.removePrefix("\$set\$"), false, line = m.line), "=", NameE(m.params[0].name, line = m.line), line = m.line)
            return FunD(FORWARD + m.name, m.params, m.ret, Block(listOf(set)), null, line)
        }
        val prop = m.name.removePrefix("\$prop\$")
        val use = if (prop != m.name) MemberE(self, prop, false, line = m.line)
            else CallE(MemberE(self, m.name, false, line = m.line), emptyList(), m.params.map { NameE(it.name, line = m.line) }, null, line = m.line)
        val body = if (m.ret?.name == "Any") CallE(NameE(AS_ANY, line = m.line), emptyList(), listOf(use), null, line = m.line) else use
        return FunD(FORWARD + m.name, m.params, m.ret, null, body, line)
    }

    /** [ds] with the star types of the instances among them and above them: a `Src<Int>` is a `Src<*>`. */
    fun extend(ds: List<InterfaceD>, origin: Map<String, Pair<String, List<TypeRef>>>): List<InterfaceD> {
        if (used.isEmpty()) return ds
        return ds.map { d ->
            val stars = (listOf(d.name) + d.supers).mapNotNull { s -> origin[s]?.let { starName(it.first) } }.filter { it in used }.distinct() - d.supers.toSet()
            if (stars.isEmpty()) d else InterfaceD(d.name, d.methods, d.line, d.typeParams, d.supers + stars)
        }
    }

    private fun isOpen(t: TypeRef): Boolean = t.name == OPEN.name || t.args.any(::isOpen)

    private companion object {
        /** A type argument that is not known, while the members are collected. */
        val OPEN = TypeRef("\$open", emptyList(), false)
        val UNIT = TypeRef("Unit", emptyList(), false)
        val ANY_METHODS = setOf("equals", "hashCode", "toString")
        val COMPARISONS = setOf(BinOp.EQ, BinOp.NE, BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE, BinOp.AND, BinOp.OR)
    }
}
