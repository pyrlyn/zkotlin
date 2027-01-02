package zkotlin

/**
 * Generic classes are monomorphized: `class Box<T>` is never compiled itself; every type-argument list used by the
 * program (`Box<Int>`, `Box<String>`) becomes a plain class `Box$Int` / `Box$String` with T substituted in its AST.
 * Instances are discovered during code generation ([NeedInstance]); missing instances and closure classes are
 * collected as a worklist per pass ([NeedBatch]), added together, and generation reruns until the set is closed. Each instance has exact field types, so primitives stay unboxed and the
 * Perceus RC / cycle analysis (cyclic classes, field release functions) is computed per instance.
 */
/** Overloaded top-level functions: source name -> renamed declarations (`f$ov0`, ...), resolved per call by the backend. */
object Overloads { val map get() = compilationContext.overloads }

/** Renames top-level overloads apart (`main` is left alone). */
fun renameOverloads(p: Program): Program {
    Overloads.map.clear()
    val groups = p.funs.groupBy { it.name }.filter { (n, fs) -> fs.size > 1 && n != "main" }
    if (groups.isEmpty()) return p
    val renamed = HashMap<FunD, FunD>()
    for ((n, fs) in groups) {
        // Not generic with one signature: local functions of different blocks.
        if (fs.filter { it.typeParams.isNotEmpty() }.let { g -> g.map { signature(it) }.toSet().size < g.size }) throw CompileError("overloads that differ only in type parameter bounds are not supported: ${n.substringAfterLast('$')}")
        // Extensions are found by receiver and source name (NativeBackend.extFuns), so they need no entry in the map.
        val ext = n.startsWith("ext$")
        val nfs = fs.mapIndexed { i, f -> FunD(if (!ext) "$n\$ov$i" else if (i == 0) n else "$n$METHOD_OVERLOAD$i", f.params, f.ret, f.body, f.exprBody, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend).also { renamed[f] = it } }
        if (!ext) Overloads.map[n] = nfs
    }
    return Program(p.funs.map { renamed[it] ?: it }, p.classes, p.ifaces, p.globals, p.companions)
}

fun compileGenerics(p00: Program): String {
    val named = renameOverloads(p00)
    val p0 = boxCapturedVars(rewriteStatics(starParams(named)))
    val generic = p0.classes.filter { it.typeParams.isNotEmpty() }.associateBy { it.name }
    val inst = LinkedHashMap<String, ClassD>()
    val extraClasses = LinkedHashMap<String, ClassD>()
    val extraIfaces = LinkedHashMap<String, InterfaceD>()
    val origin = HashMap<String, Pair<String, List<TypeRef>>>()
    val genericIfaces = p0.ifaces.filter { it.typeParams.isNotEmpty() }.associateBy { it.name }
    val ifaceInst = LinkedHashMap<String, InterfaceD>()
    val stars = StarTypes(named)
    /** `C<Nothing>`: members of type `Nothing` hold no value; typed `Nothing?` (a null pointer) in the instance. */
    fun instance(cd: ClassD, args: List<TypeRef>, name: String): ClassD =
        Subst(cd.typeParams.zip(args.map { if (it.name == "Nothing" && !it.nullable && it.args.isEmpty()) TypeRef("Nothing", emptyList(), true) else it }).toMap()).cls(cd, name)
    /** Generic supertype `I<Int>` -> its instance name, instantiating it if needed. */
    fun ensure(n: String, args0: List<TypeRef>): String {
        if (args0.all(::isStar)) return starName(n).also { stars.add(n); origin[it] = n to args0 }
        // Nested generics (`I<Box<String>>`) use their instance name, as the backend spells them (`I$Box$String`).
        fun flat(t0: TypeRef): TypeRef {
            val c = canon(t0); val t = TypeRef(c.name, c.args.map { flat(it) }, c.nullable)
            // The runtime's map has primitive and string keys only (NativeBackend.mapTy).
            val name = if (t.name == "HashMap" && OBJ_MAP in generic && t.args.size == 2 && (t.args[0].name !in RUNTIME_MAP_KEYS || t.args[0].nullable || t.args[1].nullable)) OBJ_MAP else t.name
            return if (t.args.isNotEmpty() && (name in generic || name in genericIfaces)) TypeRef(ensure(name, t.args), emptyList(), t.nullable) else t
        }
        val args = args0.map { flat(it) }
        val m = mangle(n, args)
        generic[n]?.let { cd -> if (m !in inst) { origin[m] = n to args; inst[m] = instance(cd, args, m) } }
        genericIfaces[n]?.let { d -> if (m !in ifaceInst) {
            origin[m] = n to args
            val sub = Subst(d.typeParams.zip(args).toMap())
            val i0 = sub.iface(d, m)
            ifaceInst[m] = i0
            // Super-interfaces of the instance (generic ones instantiated with the substituted arguments).
            ifaceInst[m] = InterfaceD(m, i0.methods, i0.line, emptyList(), d.supers.map { s -> IfaceSuperArgs.map[n]?.get(s)?.let { ensure(s, it.map { a -> sub.ty(a) }) } ?: s })
        } }
        // A function type as a super-interface (Parser.fnSuperDecl): the interface the backend's fnTy would create.
        if ((n == "\$Fn" || n == "\$FnS") && m !in extraIfaces && p0.ifaces.none { it.name == m })
            extraIfaces[m] = InterfaceD(m, listOf(FunD("invoke", args.dropLast(1).mapIndexed { i, a -> Param("p$i", a) }, args.last(), null, null, 0)), 0)
        return m
    }
    // Function supertypes (`$Fn` / `$FnR`) keep their type arguments: the backend resolves them (NativeBackend.classSupers).
    fun fixSupers(c: ClassD): ClassD = if (c.superTypeArgs.keys.all { isFnSuper(it) }) c else
        ClassD(c.name, c.fields, c.supers.map { s -> if (isFnSuper(s)) s else c.superTypeArgs[s]?.let { ensure(s, it) } ?: s }, c.methods, c.line, c.ctorParams,
            c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs.filterKeys { isFnSuper(it) })
    val virtual = LinkedHashMap<String, NeedVirtual>(); val virtualFuns = HashMap<String, FunD>()
    /** Adds what one generation pass found missing; the pass is then redone with it. */
    fun addNeed(x: Exception, batch: Boolean = false) {
        when (x) {
            is NeedClass -> {
                if (x.cd.name in extraClasses) throw CompileError("internal: class ${x.cd.name} requested twice")
                if (extraClasses.size >= 5000) throw CompileError("too many lambda classes")
                extraClasses[x.cd.name] = x.cd
            }
            is NeedIface -> {
                if (x.d.name in extraIfaces) throw CompileError("internal: interface ${x.d.name} requested twice")
                extraIfaces[x.d.name] = x.d
            }
            is NeedStarMember -> stars.addMember(x.name, x.m)
            is NeedInstance -> if (x.args.all(::isStar)) ensure(x.name, x.args) else {
                val m = mangle(x.name, x.args)
                if (x.name in genericIfaces) {
                    if (m in ifaceInst) { if (batch) return; throw CompileError("internal: interface instance $m requested twice") }
                    ensure(x.name, x.args); return
                }
                if (m in inst) { if (batch) return; throw CompileError("internal: instance $m requested twice") }
                if (inst.size >= 1000) throw CompileError("too many generic class instances (recursive generic type?)")
                val cd = generic.getValue(x.name)
                origin[m] = x.name to x.args
                inst[m] = instance(cd, x.args, m)
            }
            is NeedVirtual -> {
                if (virtual.size >= 1000) throw CompileError("too many instances of generic methods (recursive generic type?)")
                if (virtual.put(x.type + "." + virtualInstance(x.method, x.args), x) != null) throw CompileError("internal: instance of ${x.type}.${x.method} requested twice")
            }
            is NonLocalReturn -> {}
            is SuspendingLambda -> x.cls?.let { extraClasses.remove(it) }
            else -> throw x
        }
    }
    val settled = SettledFunctions()
    /** A pass that skips what is settled only collects: once it finds nothing missing, the whole program is generated. */
    fun generate(prog: Program): String {
        val collecting = NativeBackend(prog, generic, origin, genericIfaces, settled, skipSettled = true)
        val ir = try { collecting.generate() } catch (e: Exception) {
            if (!collecting.skippedSettled || e is NeedBatch || e is NeedClass || e is NeedIface || e is NeedInstance || e is NeedVirtual) throw e
            null
        }
        return if (ir != null && !collecting.skippedSettled) ir else NativeBackend(prog, generic, origin, genericIfaces, settled).generate()
    }
    while (true) {
        var cls = (p0.classes.filter { it.typeParams.isEmpty() } + extraClasses.values).map { fixSupers(it) }
        while (true) {
            val before = inst.size
            val fixed = inst.values.toList().map { fixSupers(it) }
            fixed.forEach { inst[it.name] = it }
            if (inst.size == before) break
        }
        cls = cls + inst.values
        val plainIfaces = p0.ifaces.filter { it.typeParams.isEmpty() }.map { d ->
            val sa = IfaceSuperArgs.map[d.name] ?: return@map d
            InterfaceD(d.name, d.methods, d.line, d.typeParams, d.supers.map { s -> sa[s]?.let { ensure(s, it) } ?: s })
        }
        val ifaces = stars.extend(plainIfaces + ifaceInst.values + extraIfaces.values, origin)
        val prog = withVirtualInstances(Program(withAnyDispatch(p0.funs, inst.values), stars.implement(cls, ifaces, origin), ifaces + stars.all, p0.globals, p0.companions), virtual.values, virtualFuns)
        try {
            return generate(prog)
        } catch (n: NeedBatch) {
            // A lambda or a call is compiled in another way from now on, wherever it is used.
            if (n.needs.any { it is SuspendingLambda || it is NonLocalReturn }) settled.clear()
            // Closure classes found while instances were missing may have been typed against placeholders: when
            // the batch has instances or interfaces, only those are added and the lambdas are rediscovered. A lambda
            // found to suspend is recorded only once, so its plain class goes now or the next pass fails on it.
            val types = n.needs.filter { it is NeedInstance || it is NeedIface || it is NeedVirtual || it is NeedStarMember }
            for (x in if (types.isEmpty()) n.needs else types + n.needs.filter { it is SuspendingLambda }) addNeed(x, batch = true)
        } catch (n: NeedClass) {
            addNeed(n)
        } catch (n: NeedIface) {
            addNeed(n)
        } catch (n: NeedInstance) {
            addNeed(n)
        } catch (n: NeedVirtual) {
            addNeed(n)
        }
    }
}

/** Name of the method that the overridable generic method [method] has for the type arguments [args]. */
fun virtualInstance(method: String, args: List<TypeRef>): String = mangle("$method\$\$v", args)

/**
 * [p] with a method for every use in [uses] of an overridable generic method (`fun <R> accept(v: Visitor<R>): R`), in all
 * classes and interfaces that declare or override it. They are called through the vtable like any other method.
 * [made] has the methods of earlier passes: a lambda in a new copy of one would be another lambda.
 */
private fun withVirtualInstances(p: Program, uses: Collection<NeedVirtual>, made: HashMap<String, FunD>): Program {
    if (uses.isEmpty()) return p
    val supers = p.classes.associate { it.name to it.supers } + p.ifaces.associate { it.name to it.supers }
    val methods = p.classes.associate { it.name to it.methods } + p.ifaces.associate { it.name to it.methods }
    fun closure(n: String, out: HashSet<String> = HashSet()): Set<String> { if (out.add(n)) supers[n]?.forEach { closure(it, out) }; return out }
    val added = HashMap<String, ArrayList<FunD>>()
    for (u in uses) {
        fun declared(n: String) = methods[n].orEmpty().firstOrNull { it.name == u.method && it.typeParams.size == u.args.size }
        val declaring = closure(u.type).filter { declared(it) != null }
        for (n in methods.keys) {
            val f = declared(n) ?: continue
            val name = virtualInstance(u.method, u.args)
            if (closure(n).none { it in declaring } || added[n].orEmpty().any { it.name == name }) continue
            added.getOrPut(n) { ArrayList() }.add(made.getOrPut("$n.$name") {
                val g = Subst(f.typeParams.zip(u.args).toMap()).fn(f)
                FunD(name, g.params, g.ret, g.body, g.exprBody, g.line, recv = g.recv, isSuspend = g.isSuspend)
            })
        }
    }
    return Program(p.funs, p.classes.map { c -> added[c.name]?.let { ClassD(c.name, c.fields, c.supers, c.methods + it, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs) } ?: c },
        p.ifaces.map { d -> added[d.name]?.let { InterfaceD(d.name, d.methods + it, d.line, d.typeParams, d.supers) } ?: d }, p.globals, p.companions)
}

/**
 * Local `var`s assigned inside a lambda are boxed: `var x = e` -> `val x = $Ref(e)`, uses `x` -> `x.v`,
 * so closures and the enclosing function share one mutable cell (a generic class `$Ref<T>`).
 */
private val INLINE_LAMBDAS = setOf("map", "filter", "forEach", "sumOf", "count", "usePinned")

private fun boxCapturedVars(p: Program): Program {
    val implicitIt = -2
    var used = false
    /** Variables of a function type with a receiver: `s.f(1)` is a use of `f`. */
    val receiverFuns = HashSet<String>()
    fun receiverFun(callee: E): String? = (callee as? MemberE)?.n?.takeIf { it in receiverFuns && !callee.safe }
    /**
     * The `var`s of [b] that need a cell: assigned by a lambda inside their own, or read by one and assigned anywhere.
     * Each name means the nearest declaration around its use. Only the names are returned: a second `var` of the same
     * name gets a cell too, which costs time but changes nothing.
     */
    fun captured(b: Block, inline: Boolean): Set<String> {
        val assigned = HashSet<String>(); val assignedInside = HashSet<String>(); val readInside = HashSet<String>()
        val w = object {
            /** The names in scope, innermost last, with the lambda depth of a `var`, [implicitIt] or -1 for everything else. */
            val scope = ArrayList<Pair<String, Int>>()
            fun use(n: String, d: Int, write: Boolean) {
                // An `it` that is assigned is never the implicit parameter.
                val at = scope.lastOrNull { it.first == n && !(write && it.second == implicitIt) }?.second ?: return
                if (at < 0) return
                if (write) assigned.add(n)
                if (d > at) (if (write) assignedInside else readInside).add(n)
            }
            /** [d], or one deeper for what a change of a `subList` evaluates in the lambda that [viewAssign] and [viewCall] make. */
            fun inPart(view: E?, d: Int) = if (((view as? CallE)?.callee as? MemberE)?.n == "subList") d + 1 else d
            /** [names]: declared for [bl] only; [after] still sees the variables of [bl]. */
            fun blk(bl: Block, d: Int, names: List<String> = emptyList(), kind: Int = -1, after: () -> Unit = {}) {
                val outer = scope.size
                names.forEach { scope.add(it to kind) }
                bl.stmts.forEach { st(it, d) }
                after()
                while (scope.size > outer) scope.removeAt(scope.size - 1)
            }
            fun lam(bl: Block, d: Int) = if (bl.params.isEmpty()) blk(bl, d, listOf("it"), implicitIt) else blk(bl, d, bl.params)
            fun asg(t: E, d: Int) { if (t is NameE) use(t.n, d, write = true) }
            fun e(x: E, d: Int) {
                when (x) {
                    is NameE -> use(x.n, d, write = false)
                    is PostIncE -> { asg(x.target, d); e(x.target, d) }
                    is StrL -> x.parts.forEach { if (it is E) e(it, d) }
                    // Inline builtin lambdas (forEach, map, ...) are expanded in place, so they do not add depth.
                    is CallE -> { receiverFun(x.callee)?.let { use(it, d, write = false) }; e(x.callee, d); val a = (x.callee as? MemberE)?.let { inPart(it.recv, d) } ?: d; x.args.forEach { e(it, a) }; x.lambda?.let { lam(it, if (inline && x.callee is MemberE && x.callee.n in INLINE_LAMBDAS) d else d + 1) } }
                    is MemberE -> e(x.recv, d)
                    is IndexE -> { e(x.recv, d); e(x.idx, inPart(x.recv, d)) }
                    is BinE -> { e(x.l, d); e(x.r, d) }
                    is UnE -> e(x.e, d)
                    is NamedE -> e(x.e, d)
                    is IsE -> e(x.e, d)
                    is AsE -> e(x.e, d)
                    is IfE -> { e(x.cond, d); blk(x.th, d); x.el?.let { blk(it, d) } }
                    is WhenE -> { x.subj?.let { e(it, d) }; x.branches.forEach { (c, bl) -> c?.forEach { e(it, d) }; blk(bl, d) } }
                    is LambdaE -> lam(x.body, d + 1)
                    is TryE -> { blk(x.body, d); x.catches.forEach { blk(it.body, d, listOf(it.name)) }; x.fin?.let { blk(it, d) } }
                    else -> {}
                }
            }
            fun st(x: S, d: Int) {
                when (x) {
                    is VarS -> { e(x.init, d); scope.add(x.name to if (x.isVar) d else -1) }
                    is AssignS -> { asg(x.target, d); e(x.target, d); e(x.value, inPart((x.target as? IndexE)?.recv ?: x.target, d)) }
                    is IncS -> { asg(x.target, d); e(x.target, d) }
                    is WhileS -> if (x.isDo) blk(x.body, d, after = { e(x.cond, d) }) else { e(x.cond, d); blk(x.body, d) }
                    is ForS -> { e(x.iter, d); blk(x.body, d, listOf(x.name)) }
                    is RetS -> x.e?.let { e(it, d) }
                    is ExprS -> e(x.e, d)
                    is JumpS -> {}
                    is LocalDeclS -> {}
                }
            }
        }
        w.blk(b, 0)
        // Not the value of `return@label` ([returnLocal]): the jump after it needs the lambda expanded in place anyway.
        return (assignedInside + (readInside intersect assigned)).filterTo(HashSet()) { !it.startsWith(RETURN_LOCAL) }
    }
    fun box(body: Block): Block {
        receiverFuns.clear()
        Subst(emptyMap(), srw = { x -> if (x is VarS && x.isVar && (x.type?.name == "\$FnR" || x.type?.name == "\$FnRS")) receiverFuns.add(x.name); null }).block(body)
        // Whether `x.forEach { }` is inlined depends on the type of `x`, not known yet: genLambda reports the variables of
        // the ones that are not.
        val certain = captured(body, inline = true); val possible = captured(body, inline = false)
        val boxed = certain + possible.filter { it in compilationContext.closureVars }
        compilationContext.unboxedVars.addAll(possible - boxed)
        if (boxed.isEmpty()) return body
        used = true
        lateinit var sub: Subst
        fun cell(n: String, line: Int) = MemberE(NameE(n, line = line), "v", false, line = line)
        /** Names that mean something nearer than the variable with the cell. */
        var hidden = emptySet<String>()
        /** [hidden] at the end of the last block. */
        var inBlock = emptySet<String>()
        sub = object : Subst(emptyMap(), { x -> if (x is NameE && x.n in boxed && x.n !in hidden) cell(x.n, x.line)
            else if (x is CallE && receiverFun(x.callee)?.let { it in boxed && it !in hidden } == true)
                CallE(cell((x.callee as MemberE).n, x.line), x.typeArgs, (listOf(x.callee.recv) + x.args).map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = x.line)
            else null },
            { x -> if (x is VarS && x.isVar && x.name in boxed)
                VarS(x.name, false, null, CallE(NameE("\$Ref"), listOfNotNull(x.type), listOf(sub.e(x.init)), null, line = x.line), line = x.line)
                else if (x is WhileS && x.isDo) {
                    // The condition after the body still sees the variables of the body.
                    val body = sub.block(x.body); val around = hidden
                    hidden = inBlock
                    WhileS(sub.e(x.cond), body, true).also { it.label = x.label; hidden = around }
                } else null }) {
            override fun block(b: Block, declared: String?): Block {
                val around = hidden
                hidden = around + b.params + listOfNotNull(declared)
                val stmts = b.stmts.map { st -> s(st).also { if (st is VarS) hidden = if (st.isVar && st.name in boxed) hidden - st.name else hidden + st.name } }
                inBlock = hidden
                hidden = around
                return Block(stmts, b.params, b.paramTypes)
            }
        }
        return sub.block(body)
    }
    fun boxE(x: E): E { val b = Block(listOf(ExprS(x))); val nb = box(b); return if (nb === b) x else (nb.stmts.single() as ExprS).e }
    fun fn(f: FunD): FunD {
        f.exprBody?.let { x -> val nx = boxE(x); return if (nx === x) f else FunD(f.name, f.params, f.ret, f.body, nx, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend) }
        val body = f.body ?: return f
        val nb = box(body)
        return if (nb === body) f else FunD(f.name, f.params, f.ret, nb, f.exprBody, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend)
    }
    /** Property initializers and `init` blocks run in the constructor; box their captured vars too. */
    fun cls(c: ClassD): ClassD {
        val fm = HashMap<FieldD, FieldD>()
        val inits = c.inits.map { i -> when (i) {
            is FieldD -> i.init?.let { x -> boxE(x).takeIf { it !== x }?.let { nx -> FieldD(i.name, i.type, i.isVar, nx, i.lateinit, i.modifier).also { fm[i] = it } } } ?: i
            is Block -> box(i)
            else -> i
        } }
        val fields = c.fields.map { fm[it] ?: it }
        return ClassD(c.name, fields, c.supers, c.methods.map { fn(it) }, c.line, c.ctorParams, inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }
    val globals = p.globals.map { g ->
        val b = Block(listOf(ExprS(g.init)))
        val nb = box(b)
        if (nb === b) g else VarS(g.name, g.isVar, g.type, (nb.stmts.single() as ExprS).e, line = g.line)
    }
    val funs = p.funs.map { fn(it) }
    val classes = p.classes.map { cls(it) }
    if (!used && !LiftedLocals.usesRef) return p
    val ref = ClassD("\$Ref", listOf(FieldD("v", TypeRef("T", emptyList(), false), true)), emptyList(), emptyList(), 0, typeParams = listOf("T"))
    return Program(funs, classes + ref, p.ifaces, globals, p.companions)
}

/** The `Any` functions ([withAny]) list the classes written in the program; adds the instances of generic classes. */
private fun withAnyDispatch(funs: List<FunD>, instances: Collection<ClassD>): List<FunD> {
    if (instances.isEmpty() || funs.none { it.name == "anyToString__" }) return funs
    fun ClassD.data() = methods.any { it.name == "\$equals" }
    fun ClassD.has(n: String) = methods.any { m -> m.name == n && (n != "equals" || m.params.singleOrNull()?.type?.name == "Any") && (n == "equals" || m.params.isEmpty()) }
    fun cases(f: (ClassD) -> String?): List<S> {
        val text = instances.mapNotNull(f).joinToString("\n")
        return if (text.isEmpty()) emptyList() else Parser(Lexer("fun f(a: Any?, b: Any?): Any? {\n$text\n}").lex()).program().funs.single().body!!.stmts
    }
    return funs.map { f ->
        val extra = when (f.name) {
            "anyToString__" -> cases { c -> if (c.has("toString") || c.data()) "if (x is `${c.name}`) return x.toString()" else null }
            "anyHashCode__" -> cases { c -> if (c.has("hashCode") || c.isValue || c.data()) "if (x is `${c.name}`) return x.hashCode()" else null }
            "anyEquals__" -> cases { c ->
                if (c.has("equals")) "if (a is `${c.name}`) return a.equals(b)"
                else if (c.data() || c.methods.any { it.name == "equals" }) "if (a is `${c.name}`) return b is `${c.name}` && a == b" else null }
            else -> emptyList()
        }
        val body = f.body
        if (extra.isEmpty() || body == null) f
        else FunD(f.name, f.params, f.ret, Block(body.stmts.dropLast(1) + extra + body.stmts.last(), body.params, body.paramTypes), f.exprBody, f.line, f.typeParams, f.recv, isSuspend = f.isSuspend)
    }
}

/** A function type written as a supertype (`class A : Int.() -> String`), see Parser.fnSuper. */
fun isFnSuper(s: String) = s == "\$Fn" || s == "\$FnR"
/** `Box` + [Int, ArrayList<String>] -> `Box$Int$ArrayList$String$$`: a valid LLVM identifier, unique per argument list. */
fun mangle(n: String, args: List<TypeRef>): String =
    n + args.joinToString("") { "$" + it.toString().replace("<", "$").replace(">", "$$").replace(",", "$").replace("?", "_N") }

private val RUNTIME_MAP_KEYS = setOf("Byte", "Int", "Long", "UInt", "ULong", "Char", "String")

/** Canonical spelling of a concrete type argument (`List<Int>` -> `ArrayList<Int>`), matching [tyRef]. */
fun canon(t: TypeRef): TypeRef = TypeRef(when (t.name) { "List", "MutableList" -> "ArrayList"; "Map", "MutableMap", "LinkedHashMap" -> "HashMap"
    "Set", "MutableSet", "LinkedHashSet" -> "HashSet"; "Short" -> "Int"; "UByte", "UShort" -> "UInt"; else -> t.name },
    t.args.map { canon(it) }, t.nullable && t.name in ANY_BOXED && t.name != "String")

/** Concrete type back to a type reference (for type arguments inferred from values). */
fun tyRef(t: Ty): TypeRef = when (t) {
    is Ty.ListTy -> TypeRef("ArrayList", listOf(tyRef(t.elem)), false)
    is Ty.MapTy -> TypeRef("HashMap", listOf(tyRef(t.k), tyRef(t.v)), false)
    is Ty.NBox -> tyRef(t.inner).let { TypeRef(it.name, it.args, true) }
    else -> TypeRef(t.toString(), emptyList(), false)
}

/**
 * Static references: `E.A` -> the enum entry global `E$A`; `E.values()` / `E.entries` -> `E$values`;
 * `C.x` / `C.Companion.x` -> `C$Companion.x` (companion object members). Inside an enum body its entries, and inside
 * a class its companion's members, are in scope unqualified.
 */
private fun rewriteStatics(p: Program): Program {
    val enums = p.classes.filter { it.enumEntries != null }.associate { c -> c.name to c.enumEntries!!.map { it.first }.toSet() }
    val comps = p.companions
    if (enums.isEmpty() && comps.isEmpty()) return p
    fun valueOf(enum: String, x: CallE) = CallE(NameE("kxEnumValueOf"), emptyList(), listOf(NameE("$enum\$values"), x.args[0], strL(enum)), null)
    val global: (E) -> E? = { x ->
        when {
            x is MemberE && x.recv is NameE && enums[x.recv.n]?.contains(x.n) == true -> NameE("${x.recv.n}$${x.n}")
            x is MemberE && x.recv is NameE && x.recv.n in enums && x.n == "entries" -> NameE("${x.recv.n}\$values")
            x is CallE && x.args.isEmpty() && x.callee is MemberE && x.callee.recv is NameE && x.callee.recv.n in enums && x.callee.n == "values" ->
                NameE("${x.callee.recv.n}\$values")
            x is CallE && x.args.size == 1 && x.callee is MemberE && x.callee.recv is NameE && x.callee.recv.n in enums && x.callee.n == "valueOf" -> valueOf(x.callee.recv.n, x)
            x is MemberE && x.recv is MemberE && x.recv.recv is NameE && comps[x.recv.recv.n]?.let { it.first == "${x.recv.recv.n}$${x.recv.n}" } == true ->
                MemberE(NameE(comps.getValue(x.recv.recv.n).first), x.n, x.safe)
            x is MemberE && x.recv is NameE && comps[x.recv.n]?.second?.contains(x.n) == true ->
                if (comps.getValue(x.recv.n).first == "${x.recv.n}$${x.n}") NameE(comps.getValue(x.recv.n).first)
                else MemberE(NameE(comps.getValue(x.recv.n).first), x.n, x.safe)
            else -> null
        }?.also { it.line = x.line }
    }
    val sub = Subst(emptyMap(), global)
    val byName = p.classes.associateBy { it.name }
    val classes = p.classes.map { c ->
        // Enum entry bodies (hidden subclasses `E__A`) see the entries of their enum class.
        val en = if (c.name in enums) c.name else c.superClass?.takeIf { it in enums && c.name.startsWith("${it}__") } ?: c.name
        val enumOf = if (en in enums) en else comps.entries.firstOrNull { it.value.first == c.name && it.key in enums }?.key
        // The companions in scope: the class's own, then those of its superclasses (an enum class is one for its entries).
        val supers = generateSequence(c) { it.superClass?.let(byName::get) }.toList()
        // The nearest companion with the member [n], unless a superclass before it has an instance member of that name.
        fun companion(n: String): String? = supers.takeWhile { s -> s === c || s.fields.none { it.name == n } && s.methods.none { it.name == n || it.name == "\$prop\$$n" } }
            .firstNotNullOfOrNull { s -> comps[s.name]?.takeIf { n in it.second && it.first != "${s.name}$$n" }?.first }
        // The entries, `entries`, `values()` and `valueOf()` of the enum class around, unless a nearer declaration has the name.
        fun ofEnum(x: E): E? = when {
            enumOf == null -> null
            x is NameE && x.n in enums.getValue(enumOf) -> NameE("$enumOf$${x.n}", line = x.line)
            x is NameE && x.n == "entries" && c.fields.none { it.name == "entries" } -> NameE("$enumOf\$values", line = x.line)
            x is CallE && x.args.isEmpty() && x.lambda == null && (x.callee as? NameE)?.n == "values" && c.methods.none { it.name == "values" } -> NameE("$enumOf\$values", line = x.line)
            x is CallE && x.args.size == 1 && (x.callee as? NameE)?.n == "valueOf" && c.methods.none { it.name == "valueOf" } -> valueOf(enumOf, x).also { it.line = x.line }
            else -> null
        }
        val mine = c.fields.map { it.name }.toSet() + c.methods.map { it.name } + c.ctorParams.map { it.name }
        // Inside a companion object, `C.x` is its own member: use `this` (the global is not assigned during its init).
        if (comps.values.any { it.first == c.name }) return@map ScopedNames { x ->
            ofEnum(x) ?: global(x)?.let { g -> if (g is MemberE && g.recv is NameE && g.recv.n == c.name) MemberE(NameE("this", line = x.line), g.n, g.safe, line = x.line) else g }
        }.cls(c, c.name, keepTypeParams = true)
        if (enumOf == null && supers.none { it.name in comps }) return@map sub.cls(c, c.name, keepTypeParams = true)
        ScopedNames { x ->
            when {
                x is NameE && x.n !in mine && companion(x.n) != null -> MemberE(NameE(companion(x.n)!!), x.n, false, line = x.line)
                else -> ofEnum(x) ?: global(x)
            }
        }.cls(c, c.name, keepTypeParams = true)
    }
    return Program(p.funs.map { sub.fn(it) }, classes, p.ifaces, p.globals.map { sub.s(it) as VarS }, comps)
}

/** Rewrites expressions by [names], which is not asked about a name that a parameter or a local variable hides there. */
internal class ScopedNames(names: (E) -> E?) : Subst(emptyMap()) {
    private var hidden: Set<String> = emptySet()
    /** Those of [hidden] that hold a value and not a function: `val size = 3; size()` calls the method. */
    private var values: Set<String> = emptySet()
    override val rw: (E) -> E? = { x ->
        val f = (x as? CallE)?.callee
        if (f is NameE && f.n in values) names(f)?.let { g -> e(CallE(g, x.typeArgs, x.args, x.lambda, line = x.line).also { it.infix = x.infix }) }
        else if (x is NameE && x.n in hidden) null else names(x)
    }

    override fun fn(f: FunD): FunD {
        val around = hidden
        hidden = around + f.params.map { it.name }
        return super.fn(f).also { hidden = around }
    }

    override fun block(b: Block, declared: String?): Block {
        val around = hidden; val valuesAround = values
        hidden = around + b.params + listOfNotNull(declared)
        values = values - b.params.toSet() - listOfNotNull(declared).toSet()
        val stmts = b.stmts.map { st ->
            s(st).also {
                if (st is VarS) {
                    hidden = hidden + st.name
                    values = if (st.init is IntL || st.init is StrL || st.init is CharL || st.init is DblL || st.init is BoolL || st.type?.name in VALUE_TYPE_NAMES || st.type?.name == "String") values + st.name else values - st.name
                }
            }
        }
        hidden = around; values = valuesAround
        return Block(stmts, b.params, b.paramTypes.map { it?.let { t -> ty(t) } })
    }
}

/** Substitutes type parameters by concrete type references throughout a class declaration ([rw]: optional expression rewrite). */
open class Subst(val env: Map<String, TypeRef>, open val rw: ((E) -> E?)? = null, val srw: ((S) -> S?)? = null) {
    val fieldMemo = HashMap<FieldD, FieldD>()

    // `Outer.Box<Int>` for a nested class: the replacement `Box` takes the arguments.
    open fun ty(t: TypeRef): TypeRef = env[t.name]?.let { if (t.args.isNotEmpty() && it.args.isEmpty()) TypeRef(it.name, t.args.map { a -> ty(a) }, t.nullable) else if (t.nullable) TypeRef(it.name, it.args, true) else it }
        ?: TypeRef(t.name, t.args.map { ty(it) }, t.nullable)

    fun cls(c: ClassD, name: String, keepTypeParams: Boolean = false): ClassD {
        val fields = c.fields.map { field(it) }
        return ClassD(name, fields, c.supers, c.methods.map { fn(it) }, c.line, c.ctorParams.map { Param(it.name, ty(it.type), it.default?.let { d -> e(d) }, it.vararg, it.ctx) },
            c.inits.map { if (it is FieldD) field(it) else block(it as Block) }, c.superArgs?.map { e(it) },
            if (keepTypeParams) c.typeParams else emptyList(), c.enumEntries?.map { (n, a) -> n to a.map { e(it) } }, c.isValue,
            c.superTypeArgs.mapValues { (_, a) -> a.map { ty(it) } })
    }

    fun iface(d: InterfaceD, name: String): InterfaceD = InterfaceD(name, d.methods.map { fn(it) }, d.line)

    fun field(f: FieldD): FieldD = fieldMemo.getOrPut(f) { FieldD(f.name, f.type?.let { ty(it) }, f.isVar, f.init?.let { e(it) }, f.lateinit, f.modifier) }

    open fun fn(f: FunD): FunD = FunD(f.name, f.params.map { Param(it.name, ty(it.type), it.default?.let { d -> e(d) }, it.vararg, it.ctx) }, f.ret?.let { ty(it) },
        f.body?.let { block(it) }, f.exprBody?.let { e(it) }, f.line, f.typeParams, isSuspend = f.isSuspend)

    /** [declared]: a name visible in [b] only, the variable of a `for` or a `catch`. */
    open fun block(b: Block, declared: String? = null): Block = Block(b.stmts.map { s(it) }, b.params, b.paramTypes.map { it?.let { t -> ty(t) } })
    fun blockN(b: Block?): Block? = b?.let { block(it) }

    fun s(x: S): S = srw?.invoke(x) ?: when (x) {
        is VarS -> VarS(x.name, x.isVar, x.type?.let { ty(it) }, e(x.init))
        is AssignS -> AssignS(e(x.target), x.op, e(x.value))
        is IncS -> IncS(e(x.target), x.op)
        is WhileS -> WhileS(e(x.cond), block(x.body), x.isDo).also { it.label = x.label }
        is ForS -> ForS(x.name, e(x.iter), block(x.body, x.name)).also { it.label = x.label }
        is RetS -> RetS(x.e?.let { e(it) }).like(x)
        is ExprS -> ExprS(e(x.e))
        is JumpS -> JumpS(x.isBreak).also { it.label = x.label }
        // Left as is: callers that care (Parser.liftLocals) handle local declarations in [srw].
        is LocalDeclS -> x
    }.also { it.line = x.line }

    fun e(x: E): E = rw?.invoke(x) ?: when (x) {
        is IntL, is CharL, is DblL, is BoolL, is NullL, is NameE -> x
        is PostIncE -> PostIncE(e(x.target), x.op)
        is StrL -> StrL(x.parts.map { if (it is E) e(it) else it })
        is CallE -> CallE(e(x.callee), x.typeArgs.map { ty(it) }, x.args.map { e(it) }, blockN(x.lambda))
        is MemberE -> MemberE(e(x.recv), x.n, x.safe, x.implicit)
        is IndexE -> IndexE(e(x.recv), e(x.idx))
        is BinE -> BinE(x.op, e(x.l), e(x.r))
        is UnE -> UnE(x.op, e(x.e), x.ref)
        is NamedE -> NamedE(x.name, e(x.e))
        is IsE -> IsE(e(x.e), ty(x.type), x.neg)
        // `x as T` is unchecked (erasure): with T a class type a null passes through, as in Kotlin.
        is AsE -> AsE(e(x.e), ty(x.type).let { t -> if (x.type.name in env && x.type.args.isEmpty() && !x.type.nullable && t.name !in VALUE_TYPE_NAMES && (!t.name.startsWith("\$") || t.name.startsWith(INTERSECTION))) TypeRef(t.name, t.args, true) else t }, x.safe)
        is IfE -> IfE(e(x.cond), block(x.th), blockN(x.el))
        is LambdaE -> LambdaE(block(x.body))
        is TryE -> TryE(block(x.body), x.catches.map { Catch(it.name, ty(it.type), block(it.body, it.name)) }, blockN(x.fin), cleanup = x.cleanup)
        is WhenE -> WhenE(x.subj?.let { e(it) }, x.branches.map { (c, b) -> WhenBranch(c?.map { e(it) }, block(b)) })
    }.also { if (it !== x) { it.line = x.line; it.outerThis = x.outerThis } }
}

/** Type names whose nullable form is boxed (a cast to them stays non-null in generic instances). */
private val VALUE_TYPE_NAMES = setOf("Int", "Long", "Short", "Byte", "Double", "Float", "Boolean", "Char", "UInt", "ULong", "UShort", "UByte", "Unit", "Any", "Nothing")

/**
 * Instances of generic types with an argument `Nothing` (`Res<Nothing>`) -> the other instances they can stand for
 * (`Res<Int>`), as an `out T` allows: no value of type `T` can come out of them. Objects of both are laid out alike as far
 * as they can exist, so they are used as they are, unless a method takes a `T`: its parameter differs. One that no class
 * overrides (`fun <T> Res<T>.or(other: T)`) is called without the vtable of the object ([takesOwnArgs]).
 */
internal fun NativeBackend.nothingInstances(): Map<String, List<String>> {
    fun nothing(t: TypeRef) = t.name == "Nothing" && !t.nullable
    val res = HashMap<String, List<String>>()
    for ((n, o) in instOrigin) {
        if (o.second.none(::nothing) || n !in classes && n !in ifaces) continue
        val tps = genericClasses[o.first]?.typeParams ?: genericIfaces[o.first]?.typeParams ?: continue
        val methods = genericClasses[o.first]?.methods ?: genericIfaces.getValue(o.first).methods
        val free = tps.filterIndexed { i, _ -> nothing(o.second[i]) }
        if (methods.any { m -> m.typeParams.isEmpty() && m.params.any { it.type.name in free } && (o.first !in genericClasses || m.body == null && m.exprBody == null || overridden(o.first, m.name)) }) continue
        res[n] = instOrigin.filter { (m, x) -> m != n && x.first == o.first && (m in classes || m in ifaces) &&
            o.second.indices.all { i -> nothing(o.second[i]) || o.second[i].toString() == x.second[i].toString() } }.keys.sorted()
    }
    return res
}

/** A class below the generic class [name] has a method [m] of its own. */
private fun NativeBackend.overridden(name: String, m: String): Boolean {
    fun below(c: ClassD): Boolean = c.supers.any { s -> (instOrigin[s]?.first ?: s) == name || (classDecls[s] ?: genericClasses[s])?.let(::below) == true }
    return (classDecls.values + genericClasses.values).any { c -> c.name != name && c.methods.any { it.name == m } && below(c) }
}

/** Is method [n] of class [c] one that takes a `T` of its class, although instances for `Nothing` are among its objects? */
internal fun NativeBackend.takesOwnArgs(c: String, n: String): Boolean {
    if (nothingInstances.values.none { c in it }) return false
    val d = instOrigin[c]?.first?.let { genericClasses[it] } ?: return false
    return d.methods.firstOrNull { it.name == n }?.params?.any { it.type.name in d.typeParams } == true
}

/** Supertypes of [c] that it has only because its declared ones have an argument `Nothing` ([nothingInstances]). */
internal fun NativeBackend.nothingSupers(c: ClassInfo): Set<String> =
    if (nothingInstances.isEmpty()) emptySet() else (c.supers + c.ancestors + c.name).flatMap { nothingInstances[it].orEmpty() }.toSet()

/** `is Ok` for `is Ok<Int>`: the arguments of the generic type [t] that follow from the static type [from] of the value. */
internal fun NativeBackend.inferTypeArgs(t: TypeRef, from: Ty?): TypeRef {
    if (t.args.isNotEmpty() || t.name in tenv) return t
    val tps = genericClasses[t.name]?.typeParams ?: genericIfaces[t.name]?.typeParams ?: return t
    val (base, args) = instOrigin[(from as? Ty.Cls)?.name ?: (from as? Ty.Iface)?.name ?: return t] ?: return t
    fun find(x: TypeRef): TypeRef? {
        if (x.name == base) return x
        val own = genericClasses[x.name]?.typeParams ?: genericIfaces[x.name]?.typeParams ?: return null
        val sub = Subst(own.zip(x.args).toMap())
        val supers = genericClasses[x.name]?.superTypeArgs ?: IfaceSuperArgs.map[x.name].orEmpty()
        return supers.firstNotNullOfOrNull { (n, a) -> find(TypeRef(n, a.map { sub.ty(it) }, false)) }
    }
    val sup = find(TypeRef(t.name, tps.map { TypeRef(it, emptyList(), false) }, false)) ?: return t
    val env = HashMap<String, TypeRef>()
    fun bind(p: TypeRef, a: TypeRef) {
        if (p.name in tps && p.args.isEmpty()) { if (p.name !in env) env[p.name] = a } else if (p.args.size == a.args.size) p.args.forEachIndexed { i, x -> bind(x, a.args[i]) }
    }
    sup.args.forEachIndexed { i, p -> bind(p, args[i]) }
    return if (tps.all { it in env }) TypeRef(t.name, tps.map { env.getValue(it) }, t.nullable) else t
}
