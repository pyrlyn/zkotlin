package zkotlin

/**
 * Functions that earlier generation passes of [compileGenerics] generated with nothing missing. A pass that only collects
 * what is missing does not generate them again: it asks for the generic instances they use and goes on. The IR of such
 * a pass is never used; the result comes from a pass over the whole program.
 */
internal class SettledFunctions {
    /** An instance of a generic function asked for by a function; [cls] is the receiver class of a generic method. */
    class Request(val sym: String, val instance: Triple<FunD, Map<String, Ty>, FunSig>, val cls: String?)
    private class Settled(val f: FunD, val requests: List<Request>)
    private val funs = HashMap<String, Settled>()

    /** The requests of the function [name] when it is settled and its declaration is still [f]. */
    fun requests(name: String, f: FunD): List<Request>? = funs[name]?.takeIf { it.f === f }?.requests
    fun add(name: String, f: FunD, requests: List<Request>) { funs[name] = Settled(f, requests) }
    fun remove(name: String) { funs.remove(name) }
    fun clear() { funs.clear() }
}

/** Generates the function [name] with [gen], unless it is settled and this pass may skip such functions. */
internal inline fun NativeBackend.genUnlessSettled(name: String, f: FunD, gen: () -> Unit) {
    val known = settled
    if (known == null) { skipWhileCollecting(gen); return }
    if (skipSettled) known.requests(name, f)?.let { if (request(it)) { skippedSettled = true; return } }
    known.remove(name)
    touchedMissing = false; requested.clear()
    skipWhileCollecting {
        gen()
        if (!touchedMissing) known.add(name, f, requested.toList())
    }
}

/** Asks for the instances in [rs] as the function that used them did; false if one of them has another declaration now. */
internal fun NativeBackend.request(rs: List<SettledFunctions.Request>): Boolean {
    if (rs.any { r -> r.cls != null && r.cls !in classes || genericFuns[r.instance.first.name].let { r.cls == null && it != null && it !== r.instance.first } }) return false
    for (r in rs) if (r.sym !in instances) {
        r.cls?.let { instCls[r.sym] = classes.getValue(it) }
        instances[r.sym] = r.instance; pending.add(r.sym)
    }
    return true
}
