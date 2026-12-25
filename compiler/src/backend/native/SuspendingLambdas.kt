package zkotlin

/**
 * A lambda calls a suspend function though it was not compiled as one (to class [cls], if its type was known before its
 * body): the pass is redone without that class and with a suspending copy of the function it is passed to.
 */
internal class SuspendingLambda(val cls: String?) : Exception("suspending lambda")

/**
 * A suspend function is called where the generated code is not a coroutine. In a lambda (of an inline function, or the
 * call would be an error in Kotlin) the lambda is recorded: from the next pass on the function it is passed to is a
 * suspending copy ([suspendingCopy]), whose lambda parameter is a suspend function.
 */
internal fun NativeBackend.requireCoroutine() {
    if (inCoroutine) return
    val probed = probedLambda
    val cls = if (probed == null) owner?.name else null
    val lambda = probed ?: cls?.let { compilationContext.lambdaBlocks[it] }
    // Recorded by an earlier pass, but the call did not take the lambda as a suspending one.
    if (lambda == null || !compilationContext.suspendingLambdas.add(lambda) && missing.values.none { it is SuspendingLambda })
        fail("suspend function called outside a coroutine (call it from a suspend function or a suspend lambda)")
    val need = SuspendingLambda(cls)
    missing.getOrPut("\$suspending\$${cls ?: LamIds.id(lambda)}") { need }
    throw need
}

/**
 * The copy of [f] to call instead when [e] passes it lambdas that suspend (or suspend function values, inside such a
 * copy): a suspend function with suspend function types for these parameters. Null when there are none.
 */
internal fun NativeBackend.suspendingCopy(f: FunD, e: CallE): FunD? {
    if (compilationContext.suspendingLambdas.isEmpty() || f.isSuspend) return null
    val all = allArgs(e)
    if (all.size != f.params.size) return null
    val which = all.indices.filter { i ->
        val a = all[i].let { if (it is NamedE) it.e else it }
        val plain = f.params[i].type.name.let { it == "\$Fn" || it == "\$FnR" }
        plain && when (a) {
            is LambdaE -> a.body in compilationContext.suspendingLambdas || RecvLambdas.map[a.body]?.let { it in compilationContext.suspendingLambdas } == true
            is NameE -> (lookup(a.n)?.t ?: capturedFnType(a.n))?.let { t -> t is Ty.Iface && (t.name.startsWith("\$FnS$") || t.name.startsWith("\$FnRS$")) } == true
            else -> false
        }
    }
    if (which.isEmpty()) return null
    return compilationContext.suspendingCopies.getOrPut(f to which) {
        val c = Subst(emptyMap()).fn(f)  // its own lambda blocks: they are found by identity
        val ps = c.params.mapIndexed { i, p ->
            if (i !in which) p else Param(p.name, TypeRef(if (p.type.name == "\$Fn") "\$FnS" else "\$FnRS", p.type.args, p.type.nullable), p.default, p.vararg, p.ctx)
        }
        FunD(f.name + "\$suspend" + which.joinToString("_"), ps, c.ret, c.body, c.exprBody, f.line, f.typeParams, f.recv, isSuspend = true)
    }
}
