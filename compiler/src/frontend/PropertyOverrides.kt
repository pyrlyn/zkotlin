package zkotlin

/** The setter [name]; without a declared type [ty] its parameter takes the type inferred for the [getter] (inferReturnTypes). */
internal fun setter(name: String, param: String, ty: TypeRef?, getter: String, body: Block, line: Int): FunD =
    if (ty != null) FunD(name, listOf(Param(param, ty)), TypeRef("Unit", emptyList(), false), body, null, line)
    else FunD(name, listOf(Param(param, TypeRef(GETTER_TYPE, listOf(TypeRef(getter, emptyList(), false)), false))), null, null, WhenE(null, listOf(WhenBranch(null, body)), line = line), line)

/**
 * A property with a value that is overridden, or that overrides one with a value or a getter: every class keeps its
 * own value in `$bf$C$x`, and all uses go through the accessors `$prop$x` and `$set$x`, which are virtual. A property
 * that only has the name of a private one of a superclass is stored apart in the same way; the private one is not touched.
 * [defaults]: the default methods that an interface declares.
 */
internal fun separateOverriddenProperties(classes: MutableList<ClassD>, defaults: (String) -> List<FunD>) {
    val byName = classes.associateBy { it.name }
    val split = HashMap<String, HashSet<String>>()
    fun ClassD.property(n: String) = fields.firstOrNull { it.name == n }
    fun ClassD.computes(n: String) = (methods + supers.flatMap { defaults(it) })
        .any { it.name == "\$prop\$$n" && it.params.isEmpty() && (it.body != null || it.exprBody != null) }
    for (c in classes) {
        val getters = c.methods.filter { it.name.startsWith("\$prop\$") && it.params.isEmpty() }.map { it.name.removePrefix("\$prop\$") }
        for (a in generateSequence(byName[c.superClass]) { byName[it.superClass] }) {
            for (f in c.fields) {
                val inherited = a.property(f.name)
                if (inherited != null || f.modifier == "override" && a.computes(f.name)) split.getOrPut(c.name) { HashSet() }.add(f.name)
                if (inherited != null && inherited.modifier != "private") split.getOrPut(a.name) { HashSet() }.add(f.name)
            }
            for (n in getters) if (a.property(n)?.let { it.modifier != "private" } == true) split.getOrPut(a.name) { HashSet() }.add(n)
        }
    }
    for (i in classes.indices) {
        val c = classes[i]; val names = split[c.name] ?: continue
        val stored = c.fields.filter { it.name in names }.associateWith { f ->
            // A constructor property becomes a plain parameter and a body property that takes its value.
            FieldD("\$bf\$${c.name}\$${f.name}", f.type, f.isVar, f.init ?: NameE(f.name, line = c.line), f.lateinit, f.modifier)
        }
        val accessors = stored.flatMap { (f, s) ->
            val get = FunD("\$prop\$${f.name}", emptyList(), f.type, null, NameE(s.name, line = c.line), c.line)
            val body = Block(listOf(AssignS(NameE(s.name, line = c.line), "=", NameE("v\$", line = c.line), line = c.line)))
            if (f.isVar) listOf(get, setter("\$set\$${f.name}", "v\$", f.type, get.name, body, c.line)) else listOf(get)
        }
        classes[i] = ClassD(c.name, c.fields.map { stored[it] ?: it }, c.supers, c.methods + accessors, c.line, c.ctorParams, stored.filterKeys { it.init == null }.values + c.inits.map { stored[it] ?: it },
            c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }
}
