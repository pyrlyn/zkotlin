package zkotlin

/**
 * Calls of interface members through `super.f()` and `super<I>.f()`. A default body exists only as a copy in the classes that
 * implement the interface, and an overriding class gets none: the type with the call gets a copy named `$super$I$f`.
 * [defaults]: the default methods that each interface declares. [interfaceSupers]: its direct super-interfaces.
 */
internal class InterfaceSupers(
    classes: List<ClassD>,
    private val ifaces: Map<String, InterfaceD>,
    private val defaults: MutableMap<String, List<FunD>>,
    private val interfaceSupers: (String) -> List<Pair<String, List<TypeRef>>>,
) {
    private val byName = classes.associateBy { it.name }

    /** The interface that provides [n] for the supertype [s]: itself, or the only one of its super-interfaces that does. */
    private fun provider(s: String, n: String): String? =
        if (defaults[s].orEmpty().any { it.name == n }) s
        else interfaceSupers(s).mapNotNull { provider(it.first, n) }.distinct().singleOrNull()

    private fun classHas(c: String?, n: String): Boolean {
        val d = byName[c] ?: return c != null
        return d.methods.any { it.name == n } || d.fields.any { "\$prop\$${it.name}" == n } || d.supers.any { provider(it, n) != null } || classHas(d.superClass, n)
    }

    /** [methods] of a type with the direct supertypes [supers] and the superclass [superClass], with the copies they need. */
    private fun resolved(methods: List<FunD>, supers: List<Pair<String, List<TypeRef>>>, superClass: String?): List<FunD> {
        val copies = LinkedHashMap<String, FunD>()
        /** The name of the copy that `super.n` written with [qualifier] stands for; null: a member of the superclass. */
        fun target(qualifier: String, n: String): String? {
            if (qualifier == "" && superClass != null && classHas(superClass, n)) return null
            val (s, args) = supers.filter { (s, _) -> (qualifier == "" || s == qualifier) && provider(s, n) != null }.singleOrNull() ?: return null
            val from = provider(s, n)!!
            val name = "\$super\$$from\$$n"
            if (name !in copies) {
                val d = defaults.getValue(from).first { it.name == n }
                val params = ifaces.getValue(from).typeParams
                if (params.isNotEmpty() && (from != s || args.size != params.size)) throw CompileError("super.$n() of the generic interface $from is not supported")
                val own = Subst(params.zip(args).toMap()).fn(d)
                copies[name] = FunD(name, own.params, own.ret ?: TypeRef("Unit", emptyList(), false), own.body, own.exprBody, own.line, own.typeParams, isSuspend = own.isSuspend)
            }
            return name
        }
        fun qualifier(e: E): String? = (e as? NameE)?.n?.let { if (it == "super") "" else if (it.startsWith("super<")) it.substring(6) else null }
        fun plain(q: String, line: Int): E =
            if (q == "" || q == superClass) NameE("super", line = line) else throw CompileError("super<$q> does not name a supertype with this member")
        lateinit var sub: Subst
        sub = Subst(emptyMap(), rw = { x ->
            val callee = (x as? CallE)?.callee as? MemberE
            val called = callee?.let { qualifier(it.recv) }
            val read = (x as? MemberE)?.let { qualifier(it.recv) }
            when {
                x is CallE && callee != null && called != null -> {
                    val name = target(called, callee.n)
                    val f = if (name == null) MemberE(plain(called, x.line), callee.n, false, line = x.line) else MemberE(NameE("this", line = x.line), name, false, line = x.line)
                    CallE(f, x.typeArgs, x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line)
                }
                x is MemberE && read != null -> {
                    val name = target(read, "\$prop\$${x.n}")
                    if (name == null) MemberE(plain(read, x.line), x.n, false, line = x.line)
                    else CallE(MemberE(NameE("this", line = x.line), name, false, line = x.line), emptyList(), emptyList(), null, line = x.line)
                }
                else -> null
            }
        })
        return methods.map { m -> FunD(m.name, m.params, m.ret, m.body?.let { sub.block(it) }, m.exprBody?.let { sub.e(it) }, m.line, m.typeParams, m.recv, isSuspend = m.isSuspend) } +
            copies.values
    }

    /** Resolves the calls in the default bodies, super-interfaces first; [copied] is told the interface of each new body. */
    fun interfaces(copied: (FunD, String) -> Unit) {
        val done = HashSet<String>()
        fun visit(n: String) {
            if (!done.add(n)) return
            interfaceSupers(n).forEach { visit(it.first) }
            val ds = defaults[n] ?: return
            val new = resolved(ds, interfaceSupers(n), null)
            new.forEach { copied(it, n) }
            defaults[n] = new
        }
        ifaces.keys.forEach { visit(it) }
    }

    fun classMethods(c: ClassD): List<FunD> = resolved(c.methods, c.supers.filter { it in ifaces }.map { it to c.superTypeArgs[it].orEmpty() }, c.superClass)
}
