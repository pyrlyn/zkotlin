package zkotlin

/** The enclosing object inside a local class that uses it: lifting captures it like a local value ([OuterMembers]). */
internal const val OUTER_SELF = "\$oself"
/** The receiver of the enclosing extension function, declared as a local value of that name when a local class uses it. */
internal const val OUTER_RECV = "\$orecv"

/** Members every class inherits: inside a local class they are its own. */
private val ANY_MEMBERS = setOf("toString", "hashCode", "equals")

/** Library functions whose lambda has a receiver with members of its own. */
private val RECEIVER_LAMBDAS = setOf("with", "run", "apply", "buildString", "buildList", "buildMap", "buildSet", "sequence", "iterator",
    "flow", "channelFlow", "produce", "runBlocking", "launch", "async", "coroutineScope", "supervisorScope", "withContext")
/** Members of those receivers: such a name in a local class may not be the enclosing class's. */
private val RECEIVER_MEMBERS = setOf("length", "size", "indices", "lastIndex", "keys", "values", "entries", "append", "appendLine", "insert", "add",
    "addAll", "put", "putAll", "get", "set", "remove", "removeAll", "clear", "contains", "containsKey", "containsValue", "indexOf", "isEmpty",
    "iterator", "reverse", "yield", "yieldAll", "emit", "emitAll", "send", "trySend", "close", "cancel", "launch", "async", "isActive", "coroutineContext")
/** Properties of library receivers of an extension function. */
private val LIBRARY_PROPERTIES = mapOf("String" to setOf("length"), "List" to setOf("size"), "MutableList" to setOf("size"), "Set" to setOf("size"),
    "Collection" to setOf("size"), "Map" to setOf("size", "keys", "values", "entries"), "Throwable" to setOf("message", "cause"), "Exception" to setOf("message", "cause"))

/** Copy of [n] under [name] with what a [Subst] drops: the type parameters and receiver of [o]. */
internal fun copyFun(n: FunD, o: FunD, name: String = n.name) = FunD(name, n.params, n.ret, n.body, n.exprBody, n.line, o.typeParams, o.recv, isSuspend = n.isSuspend)

/** Copy of [c] under [name], rewritten by [sub]. */
internal fun copyClass(sub: Subst, c: ClassD, name: String): ClassD {
    val fm = c.fields.associateWith { f -> FieldD(f.name, f.type?.let { sub.ty(it) }, f.isVar, f.init?.let { sub.e(it) }, f.lateinit, f.modifier) }
    return ClassD(name, c.fields.map { fm.getValue(it) }, c.supers.map { sub.ty(TypeRef(it, emptyList(), false)).name }, c.methods.map { copyFun(sub.fn(it), it) }, c.line,
        c.ctorParams.map { Param(it.name, sub.ty(it.type), it.default?.let { d -> sub.e(d) }, it.vararg) },
        c.inits.map { if (it is FieldD) fm[it] ?: it else sub.block(it as Block) }, c.superArgs?.map { sub.e(it) }, c.typeParams,
        c.enumEntries?.map { (n, a) -> n to a.map { sub.e(it) } }, c.isValue, c.superTypeArgs)
}

/**
 * Members of the enclosing class used by the local classes and anonymous objects of its methods: the bare name `n` (or
 * `this@C`) becomes `$oself.n`, so that lifting the local class captures the enclosing object like any local value.
 * Names of the local class itself, inherited ones included, and of locals around it win, as in Kotlin.
 */
internal class OuterMembers(private val classes: List<ClassD>, private val ifaces: List<InterfaceD>, private val superIfaces: (String) -> List<String>,
                            private val innerOf: Map<String, String>, private val companionOf: (String) -> String?,
                            private val funs: List<FunD>) {
    /** Properties (and whether a value of theirs can be called) and functions of a type, inherited ones included. */
    private class Members { val props = HashMap<String, Boolean>(); val funs = HashSet<String>(); val types = HashSet<String>() }

    /** An object whose members are in scope, and the expression reading it inside the local class. */
    private class Outer(val type: String, val members: Members, val ref: (Int) -> E)

    private fun callable(t: TypeRef?, init: E?): Boolean = if (t != null) t.name.startsWith("\$Fn") else init is LambdaE || init is UnE && init.op == UnOp.REF

    private fun members(type: String, local: List<ClassD>, out: Members = Members()): Members {
        if (!out.types.add(type)) return out
        val c = local.firstOrNull { it.name == type } ?: classes.firstOrNull { it.name == type }
        val i = if (c == null) ifaces.firstOrNull { it.name == type } else null
        c?.fields?.forEach { f -> if (!f.name.startsWith("\$") || f.name.startsWith("\$cap\$")) out.props.getOrPut(f.name) { callable(f.type, f.init) } }
        for (m in c?.methods ?: i?.methods ?: emptyList()) {
            if (m.name.startsWith("\$prop\$")) out.props.getOrPut(m.name.removePrefix("\$prop\$")) { callable(m.ret, m.exprBody) }
            else if (!m.name.startsWith("\$") && m.recv == null) out.funs.add(m.name)
        }
        for (s in (c?.supers ?: i?.supers ?: emptyList()) + superIfaces(type)) members(s, local, out)
        for (n in LIBRARY_PROPERTIES[if (c == null && i == null && (type.endsWith("Exception") || type.endsWith("Error"))) "Throwable" else type].orEmpty()) out.props.getOrPut(n) { false }
        return out
    }

    /** The objects around the local classes of [f], the innermost first: its receiver, its class, the classes that one is an inner class of. */
    private fun outers(f: FunD, owner: ClassD?): List<Outer> {
        val out = ArrayList<Outer>()
        f.recv?.let { r -> if (!r.nullable && r.name !in f.typeParams) out.add(Outer(r.name, members(r.name, emptyList())) { line -> NameE(OUTER_RECV, line = line) }) }
        var c = owner
        var ref: (Int) -> E = { line -> NameE(OUTER_SELF, line = line) }
        while (c != null) {
            val r = ref
            out.add(Outer(c.name, members(c.name, listOf(c)), r))
            ref = { line -> MemberE(r(line), "outer\$", false, line = line) }
            c = innerOf[c.name]?.let { o -> classes.firstOrNull { it.name == o } }
        }
        var n = owner?.name
        while (n != null) {
            companionOf(n)?.let { co -> out.add(Outer(co, members(co, emptyList())) { line -> NameE(co, line = line) }) }
            n = NestedClasses.outer[n]
        }
        return out
    }

    /** Names of functions that take a lambda with a receiver. */
    private val receiverLambdas: Set<String> by lazy {
        RECEIVER_LAMBDAS + (funs + classes.flatMap { it.methods }).filter { f -> f.params.any { it.type.name == "\$FnR" } }.map { it.name.removePrefix("mext\$") }
    }

    /** [f], a method of [owner] (null: a top-level function), with the outer members its local classes use made explicit. */
    fun rewrite(f: FunD, owner: ClassD?): FunD {
        val local = ArrayList<ClassD>()
        Subst(emptyMap(), srw = { x -> ((x as? LocalDeclS)?.d as? ClassD)?.let { local.add(it) }; null }).fn(f)
        val outers = if (local.isEmpty()) return f else outers(f, owner)
        if (outers.isEmpty()) return f
        val g = copyFun(Rewriter(outers, local).body(f), f)
        if (f.recv == null || !usesReceiver(g)) return g
        // A member extension's receiver is its first parameter (Parser.asMemberExt).
        val decl = VarS(OUTER_RECV, false, f.recv, NameE(if (f.name.startsWith("mext\$")) "\$this_ext" else "this", line = f.line), line = f.line)
        return withFirst(g, decl)
    }

    private fun usesReceiver(f: FunD): Boolean {
        var hit = false
        lateinit var s: Subst
        s = Subst(emptyMap(), rw = { x -> if (x is NameE && x.n == OUTER_RECV) hit = true; null }, srw = { x ->
            when (val d = (x as? LocalDeclS)?.d) { is ClassD -> eachBody(d) { s.fn(it) }; is FunD -> s.fn(d) }
            null
        })
        s.fn(f)
        return hit
    }

    private inner class Rewriter(private val outers: List<Outer>, private val local: List<ClassD>) {
        /** Depth of lambdas whose receiver may have members named like the enclosing class's. */
        private var receivers = 0

        /** Inside a lambda with a receiver, whose type is not known yet, [n] may be that receiver's member: left alone. */
        private fun unclear(n: String, o: Outer) = receivers > 0 && (n in RECEIVER_MEMBERS || classes.any { c ->
            c.name !in o.members.types && (c.fields.any { it.name == n } || c.methods.any { it.name == n || it.name == "\$prop\$$n" }) })

        private fun property(n: String, line: Int): E? {
            val o = outers.firstOrNull { n in it.members.props } ?: return null
            return if (unclear(n, o)) null else MemberE(o.ref(line), n, false, line = line)
        }

        private fun function(n: String, line: Int): E? {
            if (n in ANY_MEMBERS) return null
            val o = outers.firstOrNull { o -> innerOf[n]?.let { it in o.members.types } == true || n in o.members.funs || o.members.props[n] == true } ?: return null
            return if (unclear(n, o)) null else MemberE(o.ref(line), n, false, line = line)
        }

        /** Copies [c] with [s], counting the lambdas it passes to functions that give them a receiver. */
        private fun call(c: CallE, callee: E, s: Subst): E {
            val receiver = (c.callee as? NameE)?.n ?: (c.callee as? MemberE)?.n
            val lambda = c.lambda != null || c.args.any { it is LambdaE }
            if (lambda && receiver in receiverLambdas) receivers++
            val r = CallE(callee, c.typeArgs, c.args.map { s.e(it) }, c.lambda?.let { s.block(it) }, line = c.line)
            if (lambda && receiver in receiverLambdas) receivers--
            return r
        }

        /**
         * Copies code where the names [hidden] mean something nearer than the outer members, adding the ones each block
         * declares while it is inside that block. [local]: the code belongs to a local class, so its own names are rewritten too.
         */
        private inner class Scoped(private var hidden: Set<String>, private val local: Boolean) {
            val sub: Subst = object : Subst(emptyMap(), rw = { x -> expr(x) }, srw = { x -> (x as? LocalDeclS)?.let { decl(it) } }) {
                override fun block(b: Block, declared: String?): Block {
                    val around = hidden
                    hidden = around + b.params + listOfNotNull(declared)
                    val stmts = b.stmts.map { st -> s(st).also { if (st is VarS) hidden = hidden + st.name } }
                    hidden = around
                    return Block(stmts, b.params, b.paramTypes)
                }
            }

            private fun expr(x: E): E? = when {
                x is CallE -> call(x, if (x.callee !is NameE) sub.e(x.callee) else (if (local && x.callee.n !in hidden) function(x.callee.n, x.line) else null) ?: x.callee, sub)
                !local -> null
                x is NameE && x.n.startsWith("this@") -> outers.firstOrNull { it.type.substringBefore("\$l") == x.n.removePrefix("this@") }?.ref?.invoke(x.line)
                x is NameE -> if (x.n in hidden) null else property(x.n, x.line)
                x is UnE && x.op == UnOp.REF && x.e is NullL && x.ref!! !in hidden -> (function(x.ref, x.line) as? MemberE)?.let { UnE(UnOp.REF, it.recv, x.ref, line = x.line) }
                else -> null
            }

            private fun decl(x: LocalDeclS): S {
                when (val d = x.d) { is ClassD -> hidden = hidden + d.name; is FunD -> hidden = hidden + d.name; is InterfaceD -> hidden = hidden + d.name }
                val d = x.d
                return when {
                    d is ClassD -> LocalDeclS(cls(d, hidden), line = x.line)
                    d is FunD && local -> LocalDeclS(method(d, hidden), line = x.line)
                    else -> x // A local function of the function itself is lifted first, then rewritten as a method.
                }
            }
        }

        private fun method(f: FunD, hidden: Set<String>) = copyFun(Scoped(hidden + f.params.map { it.name }, true).sub.fn(f), f)

        private fun cls(d: ClassD, hidden: Set<String>): ClassD {
            val own = members(d.name, local + d)
            val within = hidden + own.props.keys + own.funs + d.name
            val ctor = d.ctorParams.map { it.name }
            fun init(names: Set<String>) = Scoped(names + ctor, true).sub
            val fields = d.fields.associateWith { f -> FieldD(f.name, f.type, f.isVar, f.init?.let { init(within).e(it) }, f.lateinit, f.modifier) }
            return ClassD(d.name, d.fields.map { fields.getValue(it) }, d.supers, d.methods.map { method(it, within) }, d.line,
                d.ctorParams.map { p -> Param(p.name, p.type, p.default?.let { init(hidden).e(it) }, p.vararg) },
                d.inits.map { if (it is Block) init(within).block(it) else fields[it] ?: it }, d.superArgs?.map { init(hidden).e(it) },
                d.typeParams, d.enumEntries, d.isValue, d.superTypeArgs)
        }

        /** The function itself: only its local classes change. */
        fun body(f: FunD): FunD = Scoped(f.params.mapTo(HashSet()) { it.name }, false).sub.fn(f)
    }
}

/** Runs [f] on the code of a class: its methods, and its initializers wrapped as functions. */
internal fun eachBody(d: ClassD, f: (FunD) -> Unit) {
    fun e(x: E) = f(FunD("", emptyList(), null, null, x, d.line))
    d.methods.forEach(f)
    d.fields.forEach { it.init?.let { x -> e(x) } }
    d.inits.forEach { if (it is Block) f(FunD("", emptyList(), null, it, null, d.line)) }
    d.superArgs?.forEach { e(it) }
    d.ctorParams.forEach { it.default?.let { x -> e(x) } }
}

/** [f] with the declaration [s] first in its body. */
internal fun withFirst(f: FunD, s: S): FunD =
    if (f.body != null) FunD(f.name, f.params, f.ret, Block(listOf(s) + f.body.stmts), null, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend)
    else FunD(f.name, f.params, f.ret, null, WhenE(null, listOf(WhenBranch(null, Block(listOf(s, ExprS(f.exprBody!!, line = f.line))))), line = f.line), f.line, f.typeParams, f.recv, isSuspend = f.isSuspend)

/** Renames the free names [names] of a class to its properties `$cap$x`, also in the declarations nested in its methods. */
internal class CapturedNames(private val localsOf: (FunD) -> Set<String>, private val ownNames: (ClassD) -> Set<String>) {
    fun sub(names: Set<String>): Subst = Subst(emptyMap(), rw = { x -> if (x is NameE && x.n in names) NameE("\$cap\$" + x.n, line = x.line) else null },
        srw = { x -> if (x is LocalDeclS) LocalDeclS(decl(x.d, names), line = x.line) else null })

    private fun decl(d: Any, names: Set<String>): Any = when (d) {
        is FunD -> copyFun(sub(names - localsOf(d) - d.name).fn(d), d)
        is ClassD -> copyClass(sub(names - ownNames(d)), d, d.name)
        else -> d
    }
}
