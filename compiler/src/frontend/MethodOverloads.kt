package zkotlin

/**
 * Overloaded methods. The backend knows a method by its class and name (vtable slots, signatures, `Class.name` symbols),
 * so overloads get names of their own before classes and interfaces are flattened: one keeps the source name, the others
 * become `name$ov$1`, `name$ov$2`, ... An override must carry the name of the method it overrides, whichever class or
 * interface declares it; calls keep the source name and the backend picks the overload (NativeBackend.methodName).
 */
internal const val METHOD_OVERLOAD = "\$ov\$"

/** The name a method has in the source. */
internal val FunD.sourceName get() = name.substringBefore(METHOD_OVERLOAD)

/** A class or interface as seen by [renameMethodOverloads]. [supers]: direct supertypes with their type arguments. */
private class MethodOwner(val typeParams: List<String>, val methods: List<FunD>, val supers: List<Pair<String, List<TypeRef>>>)

/** A method seen from a class: [ps] is its parameter types in terms of that class, [id] the declaration. */
private class SeenMethod(val id: Int, val f: FunD, val ps: List<TypeRef>) {
    /** Same key = same signature. Type parameters of the method itself compare by position. */
    val key: String by lazy {
        val own = f.typeParams.withIndex().associate { (i, n) -> n to TypeRef("#$i", emptyList(), false) }
        val sub = Subst(own)
        f.sourceName + ps.indices.joinToString(",", "(", ")") { (if (f.params[it].vararg) "vararg " else "") + sub.ty(ps[it]) }
    }
    /** The signature without what the frontend may spell differently in an override: type arguments and nullability. */
    val loose: String by lazy { f.sourceName + ps.indices.joinToString(",", "(", ")") { ps[it].name.substringAfterLast('.').substringAfterLast('$') } }
}

/** The signature of [f]; two overloads with one signature differ only in the bounds of their type parameters, which are not modeled. */
internal fun signature(f: FunD): String = SeenMethod(0, f, f.params.map { it.type }).key

/** Signatures the compiler itself calls by their plain name: they never give it up to another overload. */
private fun isWellKnown(library: Boolean, m: SeenMethod, supers: List<Pair<String, List<TypeRef>>>): Boolean = when (m.f.sourceName) {
    "toString", "hashCode", "iterator", "next", "hasNext", "close" -> m.ps.isEmpty()
    "equals" -> m.ps.singleOrNull()?.name == "Any" || library
    "compareTo" -> supers.any { (n, a) -> n == "Comparable" && a.singleOrNull()?.toString() == m.ps.singleOrNull()?.toString() }
    "invoke" -> supers.any { (n, a) -> isFnSuper(n) && a.dropLast(1).map { it.toString() } == m.ps.map { it.toString() } }
    else -> false
}

/**
 * Finds the methods to rename. [owners]: every class and interface by name. The result maps a declaration (identity) to
 * its new name; it is empty for a program without method overloads.
 */
private fun overloadNames(library: Boolean, owners: Map<String, MethodOwner>): Map<FunD, String> {
    // Any object has these: another signature of the name is an overload although the class declares no second one.
    val implicit = setOf("toString", "hashCode", "equals")
    val decls = ArrayList<FunD>(); val ids = HashMap<FunD, Int>()
    for (o in owners.values) for (f in o.methods) if (f !in ids) { ids[f] = decls.size; decls.add(f) }
    val names = decls.groupBy { it.sourceName }.filter { (n, fs) -> !n.startsWith("$") && (n in implicit || fs.map { signature(it) }.toSet().size > 1) }.keys
    for ((n, o) in owners) o.methods.filter { it.sourceName in names || it.typeParams.isNotEmpty() && !it.name.startsWith("$") }.groupBy { signature(it) }.values.firstOrNull { it.size > 1 }
        ?.let { throw CompileError("overloads that differ only in type parameter bounds are not supported: $n.${it[0].sourceName}") }
    if (names.isEmpty()) return emptyMap()

    val parent = IntArray(decls.size) { it }
    fun find(i: Int): Int { var r = i; while (parent[r] != r) r = parent[r]; parent[i] = r; return r }
    fun union(a: Int, b: Int) { val x = find(a); val y = find(b); if (x < y) parent[y] = x else parent[x] = y }

    val seen = HashMap<String, List<SeenMethod>>()
    /** All methods of [n], its own first; one entry per signature. */
    fun visible(n: String, path: Set<String> = emptySet()): List<SeenMethod> = seen[n] ?: run {
        val o = owners[n]
        if (o == null || n in path) return emptyList()
        val own = o.methods.filter { it.sourceName in names }.map { f -> SeenMethod(ids.getValue(f), f, f.params.map { it.type }) }
        val inherited = o.supers.flatMap { (s, args) ->
            val sub = Subst(owners[s]?.typeParams.orEmpty().zip(args).toMap())
            visible(s, path + n).map { m -> SeenMethod(m.id, m.f, m.ps.map { sub.ty(it) }) }
        }
        val out = LinkedHashMap<String, SeenMethod>()
        for (m in own + inherited) { val prev = out[m.key]; if (prev == null) out[m.key] = m else union(prev.id, m.id) }
        for (m in own) {
            if (inherited.any { it.key == m.key }) continue
            // An override spelled differently from the inherited declaration still overrides it.
            val like = inherited.filter { i -> i.loose == m.loose && own.none { it.key == i.key } }.map { it.key }.distinct()
            if (like.size == 1 && own.count { it.loose == m.loose } == 1) { union(m.id, out.getValue(like[0]).id); out.remove(like[0]) }
        }
        out.values.toList().also { seen[n] = it }
    }
    /** Groups that need different names, as some class has both. */
    val apart = HashMap<Int, HashSet<Int>>()
    val wellKnown = HashSet<Int>()
    val all = owners.keys.map { it to visible(it) }
    for ((n, ms) in all) {
        val o = owners.getValue(n)
        for (m in ms) if (isWellKnown(library, m, o.supers)) wellKnown.add(find(m.id))
        for (g in ms.groupBy { it.f.sourceName }.values) for (a in g) for (b in g) if (find(a.id) != find(b.id)) apart.getOrPut(find(a.id)) { HashSet() }.add(find(b.id))
    }
    val number = HashMap<Int, Int>()
    for (r in decls.indices.filter { find(it) == it && decls[it].sourceName in names }.sortedBy { if (it in wellKnown) 0 else 1 }) {
        val taken = apart[r].orEmpty().mapNotNull { number[it] }.toSet()
        val first = if (decls[r].sourceName in implicit && r !in wellKnown) 1 else 0
        number[r] = generateSequence(first) { it + 1 }.first { it !in taken }
    }
    val res = HashMap<FunD, String>()
    decls.forEachIndexed { i, f -> number[find(i)]?.takeIf { it > 0 }?.let { res[f] = f.name + METHOD_OVERLOAD + it } }
    return res
}

/**
 * Renames method overloads in [classes] and [ifaces]. [ifaceSupers]: the direct supertypes of an interface; [defaults]:
 * the default methods of each interface, which carry the names of its declarations; [renamed] is told about each copy.
 */
internal fun renameMethodOverloads(library: Boolean, classes: MutableList<ClassD>, ifaces: MutableList<InterfaceD>, ifaceSupers: (String) -> List<Pair<String, List<TypeRef>>>,
                                   defaults: MutableMap<String, List<FunD>>, renamed: (FunD, FunD) -> Unit) {
    val owners = LinkedHashMap<String, MethodOwner>()
    for (d in ifaces) owners[d.name] = MethodOwner(d.typeParams, d.methods, ifaceSupers(d.name))
    for (c in classes) owners[c.name] = MethodOwner(c.typeParams, c.methods, c.supers.map { it to c.superTypeArgs[it].orEmpty() })
    val names = overloadNames(library, owners)
    if (names.isEmpty()) return
    fun named(f: FunD, n: String?) = if (n == null) f else
        FunD(n, f.params, f.ret, f.body, f.exprBody, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend).also { renamed(f, it) }
    names.keys.forEach { compilationContext.methodOverloads.add(it.sourceName) }
    for (i in classes.indices) {
        val c = classes[i]
        if (c.methods.any { it in names }) classes[i] = ClassD(c.name, c.fields, c.supers, c.methods.map { named(it, names[it]) }, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams,
            c.enumEntries, c.isValue, c.superTypeArgs)
    }
    for (i in ifaces.indices) {
        val d = ifaces[i]
        if (d.methods.none { it in names }) continue
        // A default body is a separate declaration next to the abstract one of the same signature.
        val bySig = d.methods.associate { signature(it) to names[it] }
        defaults[d.name]?.let { ds -> defaults[d.name] = ds.map { named(it, bySig[signature(it)]) } }
        ifaces[i] = InterfaceD(d.name, d.methods.map { named(it, names[it]) }, d.line, d.typeParams, d.supers)
    }
}
