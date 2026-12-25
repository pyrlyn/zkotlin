package zkotlin

/**
 * Inner classes of generic classes: `Node` of `class Cache<K, V> { inner class Node }` gets the type parameters of `Cache` in
 * front of its own, and `Node` written in one of the two classes stands for `Node<K, V>`. [innerOf]: the class around each inner one.
 */
internal class InnerClasses(private val classes: MutableList<ClassD>, private val innerOf: Map<String, String>) {
    private val byName = classes.associateBy { it.name }

    /** The type parameters visible in class [name]: those of the classes around it, then its own. */
    fun params(name: String): List<String> = around(name) + byName[name]?.typeParams.orEmpty()

    private fun around(name: String): List<String> = innerOf[name]?.let { params(it) } ?: emptyList()

    fun args(name: String): List<TypeRef> = params(name).map { TypeRef(it, emptyList(), false) }

    fun run() {
        if (innerOf.keys.none { around(it).isNotEmpty() }) return
        for (i in classes.indices) {
            val c = classes[i]
            val outers = generateSequence(c.name) { innerOf[it] }.toList()
            val known = innerOf.filterValues { it in outers }.keys.filter { around(it).isNotEmpty() }.toSet()
            val outerParams = around(c.name)
            if (known.isEmpty() && outerParams.isEmpty()) continue
            if (c.typeParams.any { it in outerParams }) fail("inner class ${c.name} with a type parameter named like one of its outer class is not supported")
            classes[i] = rewrite(c, known, outerParams)
        }
    }

    private fun fail(m: String): Nothing = throw CompileError(m)

    private fun rewrite(c: ClassD, known: Set<String>, outerParams: List<String>): ClassD {
        fun full(name: String, own: List<TypeRef>): List<TypeRef> =
            if (own.size == byName.getValue(name).typeParams.size) around(name).map { TypeRef(it, emptyList(), false) } + own else own
        val sub = object : Subst(emptyMap()) {
            override val rw: (E) -> E? = { x ->
                val n = ((x as? CallE)?.callee as? NameE)?.n
                if (n == null || n !in known) null
                else CallE(x.callee, full(n, x.typeArgs.map { ty(it) }), x.args.map { e(it) }, x.lambda?.let { block(it) }, line = x.line)
            }
            override fun ty(t: TypeRef): TypeRef = super.ty(t).let { if (it.name in known) TypeRef(it.name, full(it.name, it.args), it.nullable) else it }
        }
        val d = sub.cls(c, c.name, keepTypeParams = true)
        val methods = d.methods.zip(c.methods) { f, old ->
            FunD(f.name, f.params, f.ret, f.body, f.exprBody, f.line, f.typeParams, old.recv?.let { sub.ty(it) }, isSuspend = f.isSuspend)
        }
        val superTypes = d.superTypeArgs + c.supers.filter { it in known && it !in c.superTypeArgs }.associateWith { full(it, emptyList()) }
        return ClassD(d.name, d.fields, d.supers, methods, d.line, d.ctorParams, d.inits, d.superArgs, outerParams + c.typeParams, d.enumEntries, d.isValue, superTypes)
    }
}
