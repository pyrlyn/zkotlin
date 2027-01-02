package zkotlin

// Built-in members of standard types (strings, collections, data classes, ranges, chars) and their lowering.
// Members of [NativeBackend], split out by concern (extension functions on the backend instance).

private val REGEX_ARGUMENT = setOf("replace", "replaceFirst", "split", "contains")
private val CHAR_AS_STRING = setOf("indexOf", "lastIndexOf", "contains", "startsWith", "endsWith", "replace", "split", "substringBefore", "substringAfter", "substringBeforeLast", "substringAfterLast")

/** A loop over a map: [body] reads the entry's [key] and [value] variables; [entryUsed]: it also needs the entry itself. */
internal class MapLoop(val key: String, val value: String, val body: Block, val entryUsed: Boolean)

/** Replaces the entry variable of [s] by a key and a value variable. */
internal fun NativeBackend.mapLoop(s: ForS): MapLoop {
    val n = compilationContext.mapLoops.size
    val key = "\$mk$n"; val value = "\$mv$n"
    var used = false
    fun isEntry(x: E) = x is NameE && x.n == s.name
    // A lambda or a declaration inside the loop with the same name (often `it`) hides the entry.
    fun hides(b: Block?) = b != null && (s.name in b.params || s.name == "it" && b.params.isEmpty())
    val body = Subst(emptyMap(), rw = { x ->
        val c = (x as? CallE)?.takeIf { it.args.isEmpty() && it.lambda == null }?.callee as? MemberE
        when {
            x is CallE && hides(x.lambda) || x is LambdaE && hides(x.body) -> { used = true; null }
            c != null && isEntry(c.recv) && c.n == "component1" -> NameE(key, line = x.line)
            c != null && isEntry(c.recv) && c.n == "component2" -> NameE(value, line = x.line)
            x is MemberE && isEntry(x.recv) && x.n == "key" -> NameE(key, line = x.line)
            x is MemberE && isEntry(x.recv) && x.n == "value" -> NameE(value, line = x.line)
            isEntry(x) -> { used = true; null }
            else -> null
        }
    }, srw = { x -> if (x is VarS && x.name == s.name || x is ForS && x.name == s.name) used = true; null }).block(s.body)
    return MapLoop(key, value, body, used)
}

/**
 * `for ((k, v) in m)` / `for (e in m)` (`e.key`, `e.value`) over a map, in insertion order: the destructured
 * components and the entry's key/value read the entry at the current position (borrowed from the map).
 */
internal fun NativeBackend.mapFor(coll: Val, t: Ty.MapTy, s: ForS, lc: String, lb: String, ls: String, le: String) {
    if (coll.owned) declare("\$coll${tmpN++}", coll.t, false, true).let { emit("store ptr ${coll.v}, ptr ${it.slot}") }
    val loop = compilationContext.mapLoops.getOrPut(s.body) { mapLoop(s) }
    if (loop.entryUsed) fail("a map entry is only supported through key/value or destructuring")
    val kn = loop.key; val vn = loop.value; val body = loop.body
    val idx = "%l.idx.${tmpN++}"
    allocas.append("  $idx = alloca i64\n")
    emit("store i64 0, ptr $idx")
    val kl = declare(kn, t.k, false, false); val vl = declare(vn, t.v, false, false)
    br(lc); startBlock(lc)
    val i = emitT("load i64, ptr $idx")
    condBr(emitT("icmp slt i64 $i, ${emitT("call i64 @rt_map_end(ptr ${coll.v})")}"), lb, le)
    startBlock(lb)
    val live = label("mfor.live")
    condBr(emitT("icmp ne i32 ${emitT("call i32 @rt_map_live(ptr ${coll.v}, i64 $i)")}, 0"), live, ls)
    startBlock(live)
    emit("store ${t.k.llvm} ${fromSlot(emitT("call i64 @rt_map_key_at(ptr ${coll.v}, i64 $i)"), t.k)}, ptr ${kl.slot}")
    emit("store ${t.v.llvm} ${fromSlot(emitT("call i64 @rt_map_val_at(ptr ${coll.v}, i64 $i)"), t.v)}, ptr ${vl.slot}")
    pushLoop(Triple(ls, le, scopes.size))
    genBlockBody(body, false)
    popLoop()
    if (!term) br(ls)
    startBlock(ls)
    emit("store i64 ${emitT("add i64 ${emitT("load i64, ptr $idx")}, 1")}, ptr $idx")
    br(lc)
    startBlock(le)
    releaseIfOwned(coll)
}

/** Runs [body] with every key and value (borrowed) of the non-null map [m], in insertion order. */
internal fun NativeBackend.mapEach(m: Val, t: Ty.MapTy, body: (k: Val, v: Val) -> Unit) {
    val idx = "%l.idx.${tmpN++}"
    allocas.append("  $idx = alloca i64\n")
    emit("store i64 0, ptr $idx")
    val lc = label("meach.cond"); val lb = label("meach.body"); val ll = label("meach.live"); val ls = label("meach.step"); val le = label("meach.end")
    br(lc); startBlock(lc)
    val i = emitT("load i64, ptr $idx")
    condBr(emitT("icmp slt i64 $i, ${emitT("call i64 @rt_map_end(ptr ${m.v})")}"), lb, le)
    startBlock(lb)
    condBr(emitT("icmp ne i32 ${emitT("call i32 @rt_map_live(ptr ${m.v}, i64 $i)")}, 0"), ll, ls)
    startBlock(ll)
    val k = Val(fromSlot(emitT("call i64 @rt_map_key_at(ptr ${m.v}, i64 $i)"), t.k), t.k)
    body(k, Val(fromSlot(emitT("call i64 @rt_map_val_at(ptr ${m.v}, i64 $i)"), t.v), t.v))
    br(ls); startBlock(ls)
    emit("store i64 ${emitT("add i64 ${emitT("load i64, ptr $idx")}, 1")}, ptr $idx")
    br(lc)
    startBlock(le)
}

/**
 * `equals` of two values out of a collection or a value class (borrowed), as an i1. Unlike `==` of two `Double` variables it
 * compares floating point numbers by their bits: NaN equals NaN, and 0.0 does not equal -0.0.
 */
internal fun NativeBackend.elementEquals(a: Val, b: Val): String {
    fun isFp(t: Ty) = t.isFp || t is Ty.NBox && t.inner.isFp
    val byBits = a.t == b.t && isFp(a.t)
    fun operand(v: Val): Val = if (byBits) method(Val(v.v, v.t, false), "\$bits", CallE(NameE("\$bits"), emptyList(), emptyList(), null, line = line)) else if (v.t == Ty.Char) Val(v.v, Ty.I32) else v
    val x = operand(a); val y = operand(b)
    return coerce(compare(BinOp.EQ, x, y), Ty.I1).v
}

/** `a == b` of maps of one type: the same size, and every key of `a` has an equal value in `b` (null-safe). */
internal fun NativeBackend.mapEq(op: BinOp, a: Val, b: Val, t: Ty.MapTy): Val {
    val res = "%l.meq.${tmpN++}"
    allocas.append("  $res = alloca i1\n")
    val le = label("meq.end"); val ln = label("meq.nn"); val ls = label("meq.size"); val lc = label("meq.cmp")
    emit("store i1 true, ptr $res")
    condBr(emitT("icmp eq ptr ${a.v}, ${b.v}"), le, ln)
    startBlock(ln)
    emit("store i1 false, ptr $res")
    condBr(emitT("or i1 ${emitT("icmp eq ptr ${a.v}, null")}, ${emitT("icmp eq ptr ${b.v}, null")}"), le, ls)
    startBlock(ls)
    condBr(emitT("icmp eq i64 ${emitT("call i64 @rt_map_size(ptr ${a.v})")}, ${emitT("call i64 @rt_map_size(ptr ${b.v})")}"), lc, le)
    startBlock(lc)
    mapEach(a, t) { k, v ->
        val key = mapKey(k, t)
        val has = label("meq.has"); val same = label("meq.same")
        condBr(emitT("icmp ne i32 ${emitT("call i32 @rt_map_contains(ptr ${b.v}, i64 $key)")}, 0"), has, le)
        startBlock(has)
        val w = Val(fromSlot(emitT("call i64 @rt_map_get(ptr ${b.v}, i64 $key)"), t.v), t.v)
        condBr(elementEquals(v, w), same, le)
        startBlock(same)
    }
    emit("store i1 true, ptr $res")
    br(le); startBlock(le)
    val r = emitT("load i1, ptr $res")
    releaseIfOwned(a); releaseIfOwned(b)
    return Val(if (op == BinOp.EQ) r else emitT("xor i1 $r, true"), Ty.I1)
}

/**
 * `m[k]`, null when the key is absent: a borrowed reference or a boxed primitive (`Int?`). With [nonNull] (`m[k]!!`) a
 * primitive is not boxed and an absent key throws NullPointerException.
 */
internal fun NativeBackend.mapGet(m: Val, t: Ty.MapTy, key: String, nonNull: Boolean): Val {
    if (t.v.llvm == "ptr") return Val(fromSlot(emitT("call i64 @rt_map_get_or(ptr ${m.v}, i64 $key, i64 ${toSlot(Val("null", t.v))})"), t.v), t.v)
    if (!nonNull && !canBox(t.v)) { if ("Any" !in ifaces) throw NeedAny(); fail("nullable ${t.v} values of a map are not supported") }
    val has = label("mget.has"); val none = label("mget.none"); val le = label("mget.end")
    condBr(emitT("icmp ne i32 ${emitT("call i32 @rt_map_contains(ptr ${m.v}, i64 $key)")}, 0"), has, none)
    startBlock(none)
    if (nonNull) {
        if (excMode) throwNew("NullPointerException", Val("null", Ty.Str))
        else { emit("call void @rt_panic(ptr ${cstr("NullPointerException")})"); emit("unreachable"); term = true }
        startBlock(has)
        return Val(fromSlot(emitT("call i64 @rt_map_get(ptr ${m.v}, i64 $key)"), t.v), t.v)
    }
    br(le)
    startBlock(has)
    val b = consume(coerce(Val(fromSlot(emitT("call i64 @rt_map_get(ptr ${m.v}, i64 $key)"), t.v), t.v), Ty.NBox(t.v)))
    val end = cur
    br(le); startBlock(le)
    return Val(emitT("phi ptr [ null, %$none ], [ ${b.v}, %$end ]"), Ty.NBox(t.v), true)
}

/** The map and the key of the lookup [e] (`m[k]`, `m.get(k)`) in a map of primitives. */
internal fun NativeBackend.primitiveGet(e: E): Pair<E, E>? {
    val (m, k) = when {
        e is IndexE -> e.recv to e.idx
        e is CallE && e.args.size == 1 && e.lambda == null && (e.callee as? MemberE)?.let { it.n == "get" && !it.safe } == true -> e.callee.recv to e.args[0]
        else -> return null
    }
    return if ((probeType(m) as? Ty.MapTy)?.v?.isRef == false) m to k else null
}

/** `m[k] ?: d` for a map of primitives without boxing the value; null when [e] is not such an expression. */
internal fun NativeBackend.mapElvis(e: BinE): Val? {
    val (m, k) = primitiveGet(e.l) ?: return null
    val vt = (probeType(m) as Ty.MapTy).v
    val rt = probeType(e.r)
    if (rt != vt && rt != Ty.Nothing && !(e.r is IntL && vt.isInt && rt?.isInt == true)) return null
    return withTemps(listOf(genExpr(m), genExpr(k))) { (x, y) ->
        val get = IndexE(x, y, line = line)
        val has = label("melvis.has"); val none = label("melvis.none"); val le = label("melvis.end")
        condBr(genExpr(CallE(MemberE(x, "containsKey", false, line = line), emptyList(), listOf(y), null, line = line)).v, has, none)
        startBlock(none)
        val d = genExpr(e.r).let { if (term) null else coerce(it, vt) }
        val dEnd = cur
        if (d != null) br(le)
        startBlock(has)
        val v = genExpr(UnE(UnOp.NOT_NULL, get, line = line))
        val vEnd = cur
        br(le); startBlock(le)
        if (d == null) v else Val(emitT("phi ${vt.llvm} [ ${v.v}, %$vEnd ], [ ${d.v}, %$dEnd ]"), vt)
    }
}

/** `m.keys` / `m.values`: a new list of the map's keys or values in insertion order. */
internal fun NativeBackend.mapToList(m: Val, t: Ty.MapTy, keys: Boolean): Val {
    val et = if (keys) t.k else t.v
    val l = emitT("call ptr @rt_list_new(ptr ${releaseFn(et) ?: "null"})")
    val idx = "%l.idx.${tmpN++}"
    allocas.append("  $idx = alloca i64\n")
    emit("store i64 0, ptr $idx")
    val lc = label("mkeys.cond"); val lb = label("mkeys.body"); val ll = label("mkeys.live"); val ls = label("mkeys.step"); val le = label("mkeys.end")
    br(lc); startBlock(lc)
    val i = emitT("load i64, ptr $idx")
    condBr(emitT("icmp slt i64 $i, ${emitT("call i64 @rt_map_end(ptr ${m.v})")}"), lb, le)
    startBlock(lb)
    condBr(emitT("icmp ne i32 ${emitT("call i32 @rt_map_live(ptr ${m.v}, i64 $i)")}, 0"), ll, ls)
    startBlock(ll)
    val x = emitT("call i64 @rt_map_${if (keys) "key" else "val"}_at(ptr ${m.v}, i64 $i)")
    if (et.isRef) retain(fromSlot(x, et), et)
    emit("call void @rt_list_add(ptr $l, i64 $x)")
    br(ls); startBlock(ls)
    emit("store i64 ${emitT("add i64 ${emitT("load i64, ptr $idx")}, 1")}, ptr $idx")
    br(lc)
    startBlock(le)
    releaseIfOwned(m)
    return Val(l, Ty.ListTy(et), true)
}

internal fun NativeBackend.isData(t: Ty) = t is Ty.Cls && "\$equals" in classes.getValue(t.name).methods

/** Generated members (`copy`, default `equals`/`hashCode`/`toString`) and built-in `hashCode`/`componentN`; null if not one. */
internal fun NativeBackend.dataMethod(r: Val, n: String, e: CallE): Val? {
    val t = r.t
    if (t is Ty.Cls && (!hasMember(t, n) || isGeneratedCopy(t, n, e))) {
        when (n) {
            "copy" -> if (isData(t)) {
                val cd = classDecls.getValue(t.name)
                if (cd.ctorParams.any { p -> cd.fields.none { it.name == p.name } && "\$prop\$${p.name}" !in classes.getValue(t.name).methods }) fail("copy() of a data class with plain constructor parameters is not supported")
                val named = e.args.filterIsInstance<NamedE>().associateBy { it.name }
                named.keys.forEach { k -> if (cd.ctorParams.none { it.name == k }) fail("unknown copy() parameter $k") }
                val pos = e.args.filter { it !is NamedE }
                return withTemps(listOf(r)) { (x) ->
                    val args = cd.ctorParams.mapIndexed { i, p -> pos.getOrNull(i) ?: named[p.name]?.e ?: MemberE(x, p.name, false, line = line) }
                    genNamedCall(t.name, CallE(NameE(t.name), emptyList(), args, null, line = line))
                }
            }
            "equals" -> return compare(BinOp.EQ, r, genExpr(e.args.singleOrNull() ?: fail("equals takes one argument")))
            "hashCode" -> {
                needRangeEquality(t)
                // A value class hashes like its property, any other class by identity.
                val only = classDecls[t.name]?.takeIf { it.isValue }?.fields?.singleOrNull()
                if (only != null) return withTemps(listOf(r)) { (x) ->
                    val p = genExpr(MemberE(x, only.name, false, line = line))
                    val h = hashOrZero(Val(p.v, p.t, false), e)
                    releaseIfOwned(p)
                    Val(h, Ty.I32)
                }
                val v = Val(emitT("trunc i64 ${emitT("ptrtoint ptr ${r.v} to i64")} to i32"), Ty.I32); releaseIfOwned(r); return v
            }
            "toString" -> return sbMsg(r)
        }
    }
    if (n == "compareTo" && e.args.size == 1 && (t == Ty.Str || t.isNum || t == Ty.Char || t == Ty.I1)) {
        val o = genExpr(e.args[0])
        if (t == Ty.Str) { val c = emitT("call i32 @rt_str_cmp(ptr ${r.v}, ptr ${coerce(o, Ty.Str).v})"); releaseIfOwned(r); releaseIfOwned(o); return Val(c, Ty.I32) }
        if (t.isFp || o.t.isFp) {
            // Total order (Double.compare): -0.0 < 0.0, NaN is greatest and equal to itself.
            val x = coerce(r, Ty.F64).v; val y = coerce(o, Ty.F64).v
            fun bits(d: String) = emitT("select i1 ${emitT("fcmp uno double $d, $d")}, i64 9221120237041090560, i64 ${emitT("bitcast double $d to i64")}")
            val bx = bits(x); val by = bits(y)
            val bc = emitT("select i1 ${emitT("icmp slt i64 $bx, $by")}, i32 -1, i32 ${emitT("zext i1 ${emitT("icmp ne i64 $bx, $by")} to i32")}")
            val gt = emitT("select i1 ${emitT("fcmp ogt double $x, $y")}, i32 1, i32 $bc")
            return Val(emitT("select i1 ${emitT("fcmp olt double $x, $y")}, i32 -1, i32 $gt"), Ty.I32)
        }
        val lt = coerce(compare(BinOp.LT, r, o), Ty.I1).v; val gt = coerce(compare(BinOp.GT, r, o), Ty.I1).v
        return Val(emitT("select i1 $lt, i32 -1, i32 ${emitT("zext i1 $gt to i32")}"), Ty.I32)
    }
    if (n == "hashCode" && e.args.isEmpty()) when {
        t == Ty.Unit || t == Ty.UnitV -> return Val("0", Ty.I32)
        t == Ty.Str -> { val v = Val(emitT("call i32 @rt_str_hash(ptr ${r.v})"), Ty.I32); releaseIfOwned(r); return v }
        t == Ty.I1 -> return Val(emitT("select i1 ${r.v}, i32 1231, i32 1237"), Ty.I32)
        t == Ty.F64 -> return Val(emitT("call i32 @rt_double_hash(double ${r.v})"), Ty.I32)
        t == Ty.F32 -> return Val(emitT("select i1 ${emitT("fcmp uno float ${r.v}, ${r.v}")}, i32 2143289344, i32 ${emitT("bitcast float ${r.v} to i32")}"), Ty.I32)
        t == Ty.I64 || t == Ty.U64 -> { val x = emitT("xor i64 ${r.v}, ${emitT("lshr i64 ${r.v}, 32")}"); return Val(emitT("trunc i64 $x to i32"), Ty.I32) }
        t == Ty.Char || t.isInt -> return Val(coerce(Val(r.v, if (t == Ty.Char) Ty.I32 else t), Ty.I32).v, Ty.I32)
        // Arrays hash by identity, as in Kotlin (`contentHashCode()` is the structural one).
        t is Ty.Arr -> { val v = Val(emitT("trunc i64 ${emitT("ptrtoint ptr ${r.v} to i64")} to i32"), Ty.I32); releaseIfOwned(r); return v }
        // A C pointer hashes by its address; a type argument bound by `null` alone is one, too, and hashes to 0.
        t == Ty.RawPtr -> return Val(emitT("trunc i64 ${emitT("ptrtoint ptr ${r.v} to i64")} to i32"), Ty.I32)
    }
    if (t is Ty.ListTy && n == "hashCode" && e.args.isEmpty()) {
        // 31 * h + element hash over the elements, starting from 1 (null elements hash to 0).
        val h = "%l.lh.${tmpN++}"; val idx = "%l.lhi.${tmpN++}"
        allocas.append("  $h = alloca i32\n  $idx = alloca i64\n")
        emit("store i32 1, ptr $h"); emit("store i64 0, ptr $idx")
        val lc = label("lh.cond"); val lb = label("lh.body"); val le = label("lh.end")
        val n0 = emitT("call i64 @rt_list_size(ptr ${r.v})")
        br(lc); startBlock(lc)
        val i = emitT("load i64, ptr $idx")
        condBr(emitT("icmp slt i64 $i, $n0"), lb, le)
        startBlock(lb)
        val et = t.elem
        val ev = Val(fromSlot(emitT("call i64 @rt_list_get(ptr ${r.v}, i64 $i)"), et), et, false)
        val eh = hashOrZero(ev, e)
        emit("store i32 ${emitT("add i32 ${emitT("mul i32 ${emitT("load i32, ptr $h")}, 31")}, $eh")}, ptr $h")
        emit("store i64 ${emitT("add i64 $i, 1")}, ptr $idx")
        br(lc); startBlock(le)
        val v = Val(emitT("load i32, ptr $h"), Ty.I32)
        releaseIfOwned(r); return v
    }
    if (t is Ty.MapTy && e.args.isEmpty() && e.lambda == null) when (n) {
        "toString" -> return sbMsg(r)
        // The sum of `key.hashCode() xor value.hashCode()`, so the order of the entries does not matter.
        "hashCode" -> {
            val h = "%l.mh.${tmpN++}"
            allocas.append("  $h = alloca i32\n")
            emit("store i32 0, ptr $h")
            mapEach(r, t) { k, v ->
                val x = emitT("xor i32 ${hashOrZero(k, e)}, ${hashOrZero(v, e)}")
                emit("store i32 ${emitT("add i32 ${emitT("load i32, ptr $h")}, $x")}, ptr $h")
            }
            val v = Val(emitT("load i32, ptr $h"), Ty.I32)
            releaseIfOwned(r); return v
        }
    }
    if (t is Ty.ListTy && e.args.isEmpty() && n.startsWith("component") && n.removePrefix("component").toIntOrNull() != null)
        return method(r, "get", CallE(e.callee, emptyList(), listOf(IntL(n.removePrefix("component").toLong() - 1, false)), null, line = line))
    return null
}

/** Is [t] the library's set or deque? */
internal fun NativeBackend.isLibCollection(t: Ty?): Boolean =
    t is Ty.Cls && instOrigin[t.name]?.first.let { (it == "HashSet" || it == "ArrayDeque") && it in compilationContext.libClasses }

private val TUPLES = mapOf("Pair" to listOf("first", "second"), "Triple" to listOf("first", "second", "third"))

/** Library collections other than lists that have `toList()`: sets, ranges, deques. */
internal fun NativeBackend.copiesToList(t: Ty?) = t is Ty.Cls && (t.name in compilationContext.libClasses || instOrigin[t.name]?.first in compilationContext.libClasses) && hasMember(t, "toList")

/** `list + x` and `list - x` for an element or a collection [arg]. */
private fun NativeBackend.listOperator(r: Val, t: Ty.ListTy, n: String, arg: E): Val {
    val at = probeType(arg)
    val all = at is Ty.ListTy || at is Ty.Arr || copiesToList(at) || isIterable(at)
    if (all && at == t.elem) fail("'$n' of a list of collections with a collection of its element type is not supported")
    val name = (if (n == "plus") "kxListPlus" else "kxListMinus") + if (all) "All" else ""
    val x = if (all && at !is Ty.ListTy) CallE(MemberE(arg, "toList", false, line = line), emptyList(), emptyList(), null, line = line) else arg
    return method(r, name, CallE(NameE(name, line = line), emptyList(), listOf(x), null, line = line))
}

/** The library declares collection parameters as lists: `list.addAll(set)` passes `set.toList()`. Null if no argument needs it. */
private fun NativeBackend.listArgs(t: Ty, n: String, e: CallE): CallE? {
    if (e.args.isEmpty() || e.args.any { it is NamedE }) return null
    val lib = compilationContext.libFuns
    val params = if (hasMember(t, n)) {
        if (!copiesToList(t)) return null
        classDecls[(t as Ty.Cls).name]?.methods?.firstOrNull { it.name == n }?.params
    } else (extFuns["kxa${allArgs(e).size}_$n"].orEmpty() + extFuns[n].orEmpty()).firstOrNull { it.name in lib && extMatches(t, it.params[0].type, it.typeParams) }?.params?.drop(1)
        ?: extFuns[n]?.firstOrNull { it.name in lib && n in COLLECTION_FUN_NAMES }?.params?.drop(1)
    if (params == null || params.any { it.vararg }) return null
    var changed = false
    val args = e.args.mapIndexed { i, a ->
        val pt = params.getOrNull(i)?.type
        if (a is LambdaE || pt == null || pt.name !in setOf("ArrayList", "List") || probeType(a).let { it is Ty.Arr || copiesToList(it) || isIterable(it) || it == Ty.Str && t == Ty.Str }.not()) a
        else { changed = true; CallE(MemberE(a, "toList", false, line = line), emptyList(), emptyList(), null, line = line) }
    }
    return if (changed) CallE(e.callee, e.typeArgs, args, e.lambda, line = line) else null
}

/** The text of the `StringBuilder` [r], which stays borrowed. */
internal fun NativeBackend.sbText(r: Val) = Val(emitT("call ptr @rt_sb_tostring(ptr ${r.v})"), Ty.Str, true)

/** Can the receiver [r] of the call [e] be null? Not `this`, a new object or the receiver of `?.`, which is checked already. */
private fun NativeBackend.mayBeNull(r: Val, e: CallE): Boolean {
    if (r.t.llvm != "ptr" || r.v == "%this") return false
    val callee = e.callee as? MemberE ?: return true
    val recv = callee.recv
    return !callee.safe && !(recv is NameE && recv.n == "this") && !(recv is CallE && (recv.callee as? NameE)?.n in classDecls)
}

/** The member `toString` or `hashCode` ([n]) that [call] calls on [r], or what the extension on `Any?` gives for null: "null" and 0. */
private fun NativeBackend.orForNull(r: Val, n: String, call: () -> Val): Val {
    val none = if (n == "toString") cstr("null") else "0"
    val from = cur; val lv = label("nr.val"); val le = label("nr.end")
    condBr(emitT("icmp eq ptr ${r.v}, null"), le, lv)
    startBlock(lv)
    val v = call()
    val sure = if (term) null else cur.also { br(le) }
    startBlock(le)
    if (sure == null) return Val(none, if (n == "toString") Ty.Str else Ty.I32)
    return Val(emitT("phi ${v.t.llvm} [ $none, %$from ], [ ${v.v}, %$sure ]"), v.t, v.owned)
}

/** `hashCode()` of the borrowed [v] (0 for null), as an i32. */
private fun NativeBackend.hashOrZero(v: Val, e: CallE): String {
    fun hash() = coerce(method(v, "hashCode", CallE(e.callee, emptyList(), emptyList(), null, line = line)), Ty.I32).v
    if (v.t.llvm != "ptr") return hash()
    val ln = label("lh.nn"); val lj = label("lh.join"); val from = cur
    condBr(emitT("icmp eq ptr ${v.v}, null"), lj, ln)
    startBlock(ln)
    val x = hash()
    val fromN = cur
    br(lj); startBlock(lj)
    return emitT("phi i32 [ 0, %$from ], [ $x, %$fromN ]")
}

/** The call [e] of the best one of the extensions [fs] named [n] on receiver [r]. */
private fun NativeBackend.extensionCall(r: Val, n: String, fs: List<FunD>, e: CallE): Val = withTemps(listOf(r)) { (x) ->
    val f = chooseExtension(fs, CallE(NameE(n), e.typeArgs, listOf(x) + e.args, e.lambda, line = line))
    genNamedCall(f.name, CallE(NameE(f.name), e.typeArgs, listOf(x) + e.args, e.lambda, line = line))
}

internal fun NativeBackend.method(r: Val, n0: String, e0: CallE): Val {
    val n = methodName(r.t, n0, e0)
    // `map + map` and `map += map`; the extensions `plus` and `plusAssign` take a pair.
    if ((n == "plus" || n == "plusAssign") && e0.args.size == 1 && mapArgs(r.t) != null && mapArgs(probeType(e0.args[0])) != null)
        return method(r, if (n == "plus") "plusMap" else "putAll", e0)
    val t = r.t
    if (e0.args.size == 1 && e0.lambda == null && e0.args[0] !is NamedE) operatorExtensions(t, n, e0.args[0]).takeIf { it.isNotEmpty() }?.let { return extensionCall(r, n, it, e0) }
    // `equals`/`hashCode`/`toString` that a supertype does not declare are the object's own: dispatch as `Any`.
    if (n in ANY_MEMBERS && e0.lambda == null && e0.args.size == (if (n == "equals") 1 else 0) && overriddenBelow(t, n)) {
        if (n == "equals") return compare(BinOp.EQ, r, genExpr(e0.args[0]))
        if (n == "toString") return sbMsg(r)
        // A null property of a data class hashes to 0.
        val h = hashOrZero(Val(r.v, Ty.Iface("Any"), false), e0)
        releaseIfOwned(r); return Val(h, Ty.I32)
    }
    if (t is Ty.NBox && t.inner.isNum && n == "\$bits" && e0.args.isEmpty()) {
        // Data class equality on `Double?`: canonical bits, null -> a pattern no canonical Double has.
        val from = cur; val lv = label("nb.val"); val le = label("nb.end")
        condBr(emitT("icmp eq ptr ${r.v}, null"), le, lv)
        startBlock(lv)
        val x = unbox(Val(r.v, t, false), t.inner)
        val b = if (x.t == Ty.F64) Val(doubleBits(x), Ty.I64) else coerce(x, Ty.I64); val vEnd = cur
        br(le); startBlock(le)
        val res = Val(emitT("phi i64 [ 9221120237041090561, %$from ], [ ${b.v}, %$vEnd ]"), Ty.I64)
        releaseIfOwned(r); return res
    }
    if (t is Ty.NBox && n == "hashCode" && e0.args.isEmpty()) {
        // null -> 0, else the value's hashCode.
        val from = cur; val lv = label("nh.val"); val le = label("nh.end")
        condBr(emitT("icmp eq ptr ${r.v}, null"), le, lv)
        startBlock(lv)
        val h = coerce(method(unbox(Val(r.v, t, false), t.inner), n, e0), Ty.I32); val vEnd = cur
        br(le); startBlock(le)
        val res = Val(emitT("phi i32 [ 0, %$from ], [ ${h.v}, %$vEnd ]"), Ty.I32)
        releaseIfOwned(r); return res
    }
    // `isPermanent()` (kotlin.native.internal): an object is permanent (statically initialized) when it has no
    // initializer code other than `const val`s.
    if (n == "isPermanent" && e0.args.isEmpty() && t is Ty.Cls && prog.globals.any { it.name == "\$o\$${t.name}" }) {
        val c = classDecls.getValue(t.name)
        releaseIfOwned(r)
        val permanent = c.inits.all { it is FieldD && "${c.name}.${it.name}" in ConstFields.names }
        return Val(if (permanent) "true" else "false", Ty.I1)
    }
    if (n == "collectReferenceFieldValues" && e0.args.isEmpty() && e0.lambda == null) return collectRefFields(r)
    // Property delegate (see Parser.provided): `provideDelegate(thisRef, p)` if the delegate has that operator.
    if (n == "\$provideDelegate") {
        val m = "provideDelegate"
        val has = hasMethod(t, m) || extFuns[m]?.any { extMatches(t, it.params[0].type, it.typeParams) } == true || hasMext(m, t)
        return if (has) method(r, m, CallE(MemberE((e0.callee as MemberE).recv, m, false, line = e0.line), emptyList(), e0.args, null, line = e0.line)) else r
    }
    // Compiler-generated accesses to a delegate `$dg$x` carry the declared type of the property as a type argument.
    val dg = ((e0.callee as? MemberE)?.recv as? NameE)?.n?.takeIf { it.startsWith("\$dg\$") && (n == "getValue" || n == "setValue") }
    if (dg != null && e0.args.size == (if (n == "getValue") 2 else 3)) {
        // `val x: T by map`: the value of the key "x", cast to the declared type.
        if (t is Ty.MapTy) {
            val key = strL(dg.substringAfterLast('$'))
            val m = e0.callee.recv
            if (n == "setValue") return method(r, "put", CallE(MemberE(m, "put", false, line = line), emptyList(), listOf(key, e0.args[2]), null, line = line))
            val v = CallE(MemberE(m, "getValue", false, line = line), emptyList(), listOf(key), null, line = line)
            releaseIfOwned(r)
            return genExpr(e0.typeArgs.singleOrNull()?.takeIf { resolve(it) != t.v }?.let { AsE(v, it, false, line = line) } ?: v)
        }
        if (e0.typeArgs.isNotEmpty()) return method(r, n, CallE(e0.callee, emptyList(), e0.args, e0.lambda, line = line))
    }
    // A property reference is itself a delegate (`val y by ::x`, `by a::x`, `by A::x`): `getValue(thisRef, p)` is
    // `get()`, or `get(thisRef)` for an unbound reference; `setValue` likewise calls `set`. These are stdlib
    // extensions, so a user extension on `Any`/`Any?`/`T` takes precedence (not supported on references: an error).
    if (t is Ty.Cls && t.name.startsWith("\$PRef") && extFuns[n].orEmpty().none { it.params[0].type.name == "Any" || it.params[0].type.name in it.typeParams } && (n == "getValue" && e0.args.size == 2 || n == "setValue" && e0.args.size == 3) && e0.args.none { it is NamedE }) {
        val unbound = methodSigs["${t.name}.get"]?.params?.size == 1
        val args = (if (unbound) e0.args.take(1) else emptyList()) + e0.args.drop(2)
        return method(r, if (n == "getValue") "get" else "set", CallE(e0.callee, emptyList(), args, null, line = e0.line))
    }
    // Member extension of the enclosing class (dispatch receiver `this`).
    owner?.let { o -> if (hasMemberExt(Ty.Cls(o.name), n, t) && !hasMember(t, n)) {
        return withTemps(listOf(r)) { (x) -> callMethod(Val("%this", Ty.Cls(o.name)), o, "mext\$$n", CallE(NameE("mext\$$n"), e0.typeArgs, listOf(x) + e0.args, e0.lambda, line = line)) }
    } }
    // Member extension of the companion object of the enclosing class or of a class it is nested in (an implicit receiver).
    owner?.let { o -> companionMext(o.name, n, t)?.let { cn ->
        return withTemps(listOf(r)) { (x) -> method(genExpr(NameE(cn, line = line)), "mext\$$n", CallE(NameE("mext\$$n"), e0.typeArgs, listOf(x) + e0.args, e0.lambda, line = line)) }
    } }
    // Member extension of an implicit receiver (`with(obj) { x.ext() }`, a lambda with receiver).
    lookup("this")?.let { l -> val rt = l.t
        if ((rt is Ty.Cls && rt.name != owner?.name || rt is Ty.Iface) && hasMemberExt(rt, n, t) && !hasMember(t, n))
            return withTemps(listOf(r)) { (x) -> method(genExpr(NameE("this", line = line)), "mext\$$n", CallE(NameE("mext\$$n"), e0.typeArgs, listOf(x) + e0.args, e0.lambda, line = line)) }
    }
    // Member extension of an object around the current lambda, which captured it (see callsMemberExt).
    if (!hasMember(t, n)) capturedMext(n, t)?.let { o ->
        return withTemps(listOf(r)) { (x) -> method(genExpr(o), "mext\$$n", CallE(NameE("mext\$$n"), e0.typeArgs, listOf(x) + e0.args, e0.lambda, line = line)) }
    }
    if (isAny(t) && n == "toString" && e0.args.isEmpty()) { val s = anyCall("anyToString__", listOf(Val(r.v, t, false))); releaseIfOwned(r); return s }
    // With `Any` in the program [overriddenBelow] has found no class with a hashCode or toString of its own: these are
    // the ones of the object's identity.
    if (t is Ty.Iface && !isAny(t) && (n == "hashCode" || n == "toString") && e0.args.isEmpty() && !hasMember(t, n)) {
        if ("Any" !in ifaces) throw NeedAny()
        if (n == "toString") return sbMsg(r)
        val h = Val(emitT("trunc i64 ${emitT("ptrtoint ptr ${r.v} to i64")} to i32"), Ty.I32); releaseIfOwned(r); return h
    }
    if ((t is Ty.Iface && !hasMember(t, n) || t is Ty.ListTy || t is Ty.MapTy) && n == "equals" && e0.args.size == 1) return compare(BinOp.EQ, r, genExpr(e0.args[0]))
    if (isAny(t) && e0.args.isEmpty() && n.startsWith("to") && "numTo${n.drop(2)}__" in funDecls) { val c = anyCall("numTo${n.drop(2)}__", listOf(Val(r.v, t, false))); releaseIfOwned(r); return c }
    if (isAny(t) && n == "hashCode" && e0.args.isEmpty()) { val h = anyCall("anyHashCode__", listOf(Val(r.v, t, false))); releaseIfOwned(r); return h }
    // Internal: canonical bits of a Double (all NaNs equal), used by data class equals. A property typed by a type parameter
    // asks for them whatever its type is.
    if (n == "\$bits" && e0.args.isEmpty() && !t.isFp) return r
    if (t.isFp && n == "\$bits" && e0.args.isEmpty()) {
        if (t == Ty.F32) return Val(doubleBits(r), Ty.I64)
        val b = emitT("bitcast double ${r.v} to i64")
        val nan = emitT("fcmp uno double ${r.v}, ${r.v}")
        return Val(emitT("select i1 $nan, i64 9221120237041090560, i64 $b"), Ty.I64)
    }
    if (t.isFp && e0.args.isEmpty() && n in setOf("toBits", "toRawBits", "isNaN", "isInfinite", "isFinite") && n !in extFuns) {
        val f32 = t == Ty.F32; val i = if (f32) Ty.I32 else Ty.I64
        if (n == "isNaN") return Val(emitT("fcmp uno ${t.llvm} ${r.v}, ${r.v}"), Ty.I1)
        val b = emitT("bitcast ${t.llvm} ${r.v} to ${i.llvm}")
        if (n == "toRawBits") return Val(b, i)
        if (n == "toBits") return Val(emitT("select i1 ${emitT("fcmp uno ${t.llvm} ${r.v}, ${r.v}")}, ${i.llvm} ${if (f32) "2143289344" else "9221120237041090560"}, ${i.llvm} $b"), i)
        // Without the sign, the bits of infinity are above those of every finite number and below those of NaN.
        val magnitude = emitT("and ${i.llvm} $b, ${if (f32) "2147483647" else "9223372036854775807"}")
        return Val(emitT("icmp ${if (n == "isFinite") "ult" else "eq"} ${i.llvm} $magnitude, ${if (f32) "2139095040" else "9218868437227405312"}"), Ty.I1)
    }
    // Operators of numbers and strings called as methods: `1.plus(2)`, `"a".plus("b")`, `1.rangeTo(3)`, `x.equals(y)`.
    val opOf = mapOf("plus" to BinOp.PLUS, "minus" to BinOp.MINUS, "times" to BinOp.TIMES, "div" to BinOp.DIV, "rem" to BinOp.REM, "rangeTo" to BinOp.RANGE, "equals" to BinOp.EQ,
        "until" to BinOp.UNTIL, "downTo" to BinOp.DOWN_TO)
    // `equals` is boxed equality: false for another type; Double.equals compares canonical bits (0.0 != -0.0, NaN == NaN).
    if (n == "equals" && t.isFp && e0.args.size == 1) {
        val a = genExpr(e0.args[0])
        if (a.t != t) { releaseIfOwned(a); return if (isAny(a.t) || a.t is Ty.NBox) fail("$t.equals() of a value of type ${a.t} is not supported") else Val("false", Ty.I1) }
        return withTemps(listOf(r, a)) { (x, y) -> genExpr(BinE(BinOp.EQ, CallE(MemberE(x, "\$bits", false, line = line), emptyList(), emptyList(), null, line = line), CallE(MemberE(y, "\$bits", false, line = line), emptyList(), emptyList(), null, line = line), line = line)) }
    }
    if (n == "equals" && (t == Ty.I32 || t == Ty.I64 || t == Ty.U32 || t == Ty.U64 || t == Ty.Char || t == Ty.Str) && e0.args.size == 1 && e0.args[0] !is NamedE &&
        extFuns[n]?.none { extMatches(t, it.params[0].type, it.typeParams) } != false) {
        val a = genExpr(e0.args[0])
        if (a.t is Ty.NBox && a.t.inner == t) return nboxEq(BinOp.EQ, r, a)
        if (a.t != t) { releaseIfOwned(a); releaseIfOwned(r); return Val("false", Ty.I1) }
        return compare(BinOp.EQ, r, a)
    }
    if (n != "equals" && (t == Ty.I32 || t == Ty.I64 || t == Ty.U32 || t == Ty.U64 || t.isFp || t == Ty.Char || (t == Ty.Str && (n == "plus" || n == "equals"))) &&
        n in opOf && e0.args.size == 1 && e0.args[0] !is NamedE && e0.lambda == null && (!e0.infix || extFuns[n]?.none { extMatches(t, it.params[0].type, it.typeParams) } != false))
        return withTemps(listOf(r)) { (x) -> genExpr(BinE(opOf.getValue(n), x, e0.args[0], line = line)) }
    // Built-in members `inc()`/`dec()` of numbers and chars win over extensions.
    // Byte (I8) is excluded: its inc() must wrap at 8 bits.
    if ((t == Ty.I32 || t == Ty.I64 || t == Ty.U32 || t == Ty.U64 || t == Ty.Char) && (n == "inc" || n == "dec") && e0.args.isEmpty() && !incViaExt)
        return withTemps(listOf(r)) { (x) -> genExpr(BinE(if (n == "inc") BinOp.PLUS else BinOp.MINUS, x, IntL(1, false), line = line)) }
    if (e0.args.isEmpty() && (n == "not" && t == Ty.I1 || (n == "unaryMinus" || n == "unaryPlus") && (t == Ty.I32 || t == Ty.I64 || t.isFp)))
        return withTemps(listOf(r)) { (x) -> genExpr(UnE(when (n) { "not" -> UnOp.NOT; "unaryMinus" -> UnOp.NEG; else -> UnOp.PLUS }, x, line = line)) }
    if (t == Ty.I1 && (n == "and" || n == "or" || n == "xor") && e0.args.size == 1 && e0.lambda == null && operatorExtensions(t, n, e0.args[0]).isEmpty())
        return withTemps(listOf(r)) { (x) -> genExpr(BinE(BinOp.of(n), x, e0.args[0], line = line)) }
    val nn = nonNullRecv; nonNullRecv = false
    // Bitwise members called as methods: `x.shl(2)`, `x.inv()` (they win over an extension when the receiver is `y!!`).
    if ((t == Ty.I32 || t == Ty.I64 || t == Ty.U32 || t == Ty.U64) && (nn || extFuns[n]?.none { extMatches(t, it.params[0].type, it.typeParams) } != false) && e0.lambda == null && e0.args.none { it is NamedE }) {
        if (n in setOf("and", "or", "xor", "shl", "shr", "ushr") && e0.args.size == 1)
            return withTemps(listOf(r)) { (x) -> genExpr(BinE(BinOp.of(n), x, e0.args[0], line = line)) }
        if (n == "inv" && e0.args.isEmpty())
            return withTemps(listOf(r)) { (x) -> genExpr(BinE(BinOp.XOR, x, UnE(UnOp.NEG, IntL(1, t == Ty.I64 || t == Ty.U64), line = line), line = line)) }
    }
    // `x.pow(y)` of kotlin.math: `y` may be an Int.
    if (n == "pow" && t.isFp && e0.args.size == 1 && extFuns[n].orEmpty().none { extMatches(t, it.params[0].type, it.typeParams) }) return mathCall("pow", t, r, genExpr(e0.args[0]))
    // `(1..9).step(2)`.
    if (n == "step" && progKind(t) != null && e0.args.size == 1 && e0.args[0] !is NamedE)
        return withTemps(listOf(r)) { (x) -> genExpr(BinE(BinOp.STEP, x, e0.args[0], line = line)) }
    // Enum entries compare by position.
    if (n == "compareTo" && isEnumTy(t) && !hasMember(t, n) && e0.args.size == 1) return withTemps(listOf(r)) { (x) ->
        genExpr(BinE(BinOp.MINUS, MemberE(x, "ordinal", false, line = line), MemberE(e0.args[0], "ordinal", false, line = line), line = line)) }
    // `sortedWith { a, b -> }`: SAM conversion to the library's `Comparator`.
    if (n in COMPARATOR_FUN_NAMES && t is Ty.ListTy && "Comparator" in compilationContext.libFuns && (e0.lambda != null || e0.args.singleOrNull() is LambdaE))
        return method(r, n, CallE(e0.callee, e0.typeArgs, listOf(CallE(NameE("Comparator", line = line), emptyList(), e0.args, e0.lambda, line = line)), null, line = line))
    // `filterIsInstance<R>()` is `mapNotNull { it as? R }`.
    if (n == "filterIsInstance" && e0.typeArgs.size == 1 && allArgs(e0).isEmpty() && "mapNotNull" in extFuns)
        return method(r, "mapNotNull", CallE(e0.callee, emptyList(), emptyList(), compilationContext.instanceFilters.getOrPut(e0) { Block(listOf(ExprS(AsE(NameE("it", line = line), e0.typeArgs[0], true, line = line), line = line))) }, line = line))
    // `toList` always copies here.
    if (n == "toMutableList" && e0.args.isEmpty() && !hasMember(t, n) && extFuns[n].orEmpty().none { extMatches(t, it.params[0].type, it.typeParams) }) return method(r, "toList", e0)
    // `text.replace(regex, "x")`, `text.split(regex)`: the library's extensions under names of their own, for the members of a string take strings.
    if (t == Ty.Str && n in REGEX_ARGUMENT && "kxr_$n" in extFuns && e0.args.isNotEmpty() && (probeType(e0.args[0].let { if (it is NamedE) it.e else it }) as? Ty.Cls)?.name == "Regex")
        return method(r, if (n == "replace" && allArgs(e0).last().let { it is LambdaE || probeType(it) != Ty.Str }) "kxrp_$n" else "kxr_$n", e0)
    // `split(",", ";", limit = 2)`: several delimiters, a limit or `ignoreCase`.
    if (t == Ty.Str && n == "split" && "kxSplit" in extFuns && e0.args.size > 1 && e0.args.all { it !is NamedE || it.name == "limit" || it.name == "ignoreCase" }) {
        val delims = e0.args.filter { it !is NamedE }.map { if (probeType(it) == Ty.Char) strL(it) else it }
        fun named(n: String) = e0.args.firstNotNullOfOrNull { a -> (a as? NamedE)?.takeIf { it.name == n }?.e }
        val limit = named("limit") ?: IntL(0, false, line = line); val ignoreCase = named("ignoreCase") ?: BoolL(false, line = line)
        return method(r, "kxSplit", CallE(e0.callee, emptyList(), listOf(CallE(NameE("arrayListOf", line = line), emptyList(), delims, null, line = line), limit, ignoreCase), null, line = line))
    }
    // `trim('x', 'y')`, `trimStart('0')`, `trimEnd(',')`.
    if (t == Ty.Str && n in TRIMS && "kxTrim" in extFuns && e0.args.isNotEmpty() && e0.lambda == null && e0.args.all { it !is NamedE && probeType(it) == Ty.Char }) {
        val chars = e0.args.map { strL(it) as E }.reduce { a, b -> BinE(BinOp.PLUS, a, b, line = line) }
        return method(r, "kxTrim", CallE(e0.callee, emptyList(), listOf(chars, BoolL(n != "trimEnd", line = line), BoolL(n != "trimStart", line = line)), null, line = line))
    }
    // `list + x`, `list.plus(x)`.
    if ((n == "plus" || n == "minus") && t is Ty.ListTy && e0.args.size == 1 && e0.args[0] !is NamedE && "kxListPlus" in extFuns &&
        extFuns[n]?.any { extMatches(t, it.params[0].type, it.typeParams) } != true) return listOperator(r, t, n, e0.args[0])
    if (n == "plus" && t is Ty.Arr && e0.args.size == 1 && probeType(e0.args[0]) == t) return method(r, "kxAll_plus", e0)
    // `pair.toList()`, `triple.toList()`: a list of the common type.
    if (n == "toList" && t is Ty.Cls && instOrigin[t.name]?.first in TUPLES && e0.args.isEmpty() && !hasMember(t, n) && extFuns[n].orEmpty().none { it.name !in compilationContext.libFuns && extMatches(t, it.params[0].type, it.typeParams) })
        return withTemps(listOf(r)) { (x) -> genExpr(CallE(NameE("arrayListOf", line = line), emptyList(), TUPLES.getValue(instOrigin.getValue(t.name).first).map { MemberE(x, it, false, line = line) }, null, line = line)) }
    // `s.slice(range)`, `s.substring(range)`, `s.removeRange(range)` and `s.replaceRange(range, text)`.
    if (t == Ty.Str && "kxRange_$n" in extFuns && e0.args.isNotEmpty() && e0.args[0] !is NamedE && (probeType(e0.args[0]) as? Ty.Cls)?.name == "IntRange") return method(r, "kxRange_$n", e0)
    // `s.startsWith(prefix, startIndex)`; a Boolean there is `ignoreCase`.
    if (t == Ty.Str && "kxFrom_$n" in extFuns && e0.args.getOrNull(1)?.let { a -> if (a is NamedE) a.name == "startIndex" else probeType(a) == Ty.I32 } == true) return method(r, "kxFrom_$n", e0)
    // `list.removeAll(collection)`: without a prefix it is the overload that takes a predicate.
    if ((n == "removeAll" || n == "retainAll") && e0.args.size == 1 && (hasMember(t, "kxAll_$n") || !hasMember(t, n) && extFuns["kxAll_$n"].orEmpty().any { extMatches(t, it.params[0].type, it.typeParams) }))
        probeType(e0.args[0]).let { a ->
            if (t is Ty.ListTy && "kxSet_$n" in extFuns && instOrigin[(a as? Ty.Cls)?.name]?.first == "HashSet") return method(r, "kxSet_$n", e0)
            val empty = a == null && ((e0.args[0] as? CallE)?.callee as? NameE)?.n == "emptyList"
            if (empty || a is Ty.ListTy || a is Ty.Arr || copiesToList(a) || isIterable(a)) return method(r, "kxAll_$n", e0)
        }
    // `set + collection`.
    if ((n == "plus" || n == "minus") && e0.args.size == 1 && t is Ty.Cls && hasMember(t, "kxAll_$n") &&
        probeType(e0.args[0])?.let { a -> (a is Ty.ListTy || a is Ty.Arr || copiesToList(a) || isIterable(a)) && a != instOrigin.getValue(t.name).second.singleOrNull()?.let { resolve(it) } } == true)
        return method(r, "kxAll_$n", e0)
    // `map - keys`, `map += pairs`.
    if (mapArgs(t) != null && e0.args.size == 1 && extFuns["kxAll_$n"].orEmpty().any { extMatches(t, it.params[0].type, it.typeParams) } &&
        probeType(e0.args[0])?.let { a -> (a is Ty.ListTy || a is Ty.Arr || copiesToList(a) || isIterable(a)) && a != mapArgs(t)?.first } == true) return method(r, "kxAll_$n", e0)
    if (n == "add" && e0.args.size == 2 && hasMember(t, "kxInsert")) return method(r, "kxInsert", e0)
    // `deque.sort()`: a list of the elements is changed and put back.
    if (n in LIST_CHANGES && !hasMember(t, n) && hasMember(t, "kxRefill")) return withTemps(listOf(r)) { (x) ->
        withTemps(listOf(method(genExpr(x), "toList", CallE(MemberE(x, "toList", false, line = line), emptyList(), emptyList(), null, line = line)))) { (list) ->
            genStmt(ExprS(CallE(MemberE(list, n, false, line = line), e0.typeArgs, e0.args, e0.lambda, line = line), line = line))
            genExpr(CallE(MemberE(x, "kxRefill", false, line = line), emptyList(), listOf(list), null, line = line))
        }
    }
    sequenceMethod(r, n, e0)?.let { return it }
    listArgs(t, n, e0)?.let { return method(r, n, it) }
    // `toString(16)`, `equals("a", ignoreCase = true)`: the library's overload with this number of arguments (Prelude.TEXT_FUNS).
    val argc = allArgs(e0).size
    extFuns["kxa${argc}_$n"]?.firstOrNull { f -> extMatches(t, f.params[0].type, f.typeParams) && f.name in compilationContext.libFuns &&
        e0.args.all { a -> a !is NamedE || f.params.any { it.name == a.name } } }?.let {
        return method(r, "kxa${argc}_$n", e0)
    }
    // `first { }`, `any { }`, `joinToString { }`: the library's overload with a predicate or transform (Prelude.COLLECTION_FUNS).
    if ((t is Ty.ListTy || t is Ty.Cls || t == Ty.Str && (n in TRIMS || n == "chunked" || n == "windowed")) && extFuns["kxp_$n"]?.any { extMatches(t, it.params[0].type, it.typeParams) } == true && !hasMember(t, n) && (e0.lambda != null || e0.args.lastOrNull()?.let { a -> (if (a is NamedE) a.e else a).let { it is LambdaE || it is UnE && it.op == UnOp.REF || probeType(it)?.let { x -> fnSig(x) } != null } } == true) &&
        extFuns[n].orEmpty().all { it.name in compilationContext.libFuns })
        return method(r, "kxp_$n", CallE(e0.callee, e0.typeArgs, e0.args, e0.lambda, line = line))
    // The library's String functions take strings: a Char argument (`s.indexOf(',')`) is passed as a string.
    if (t == Ty.Str && n in CHAR_AS_STRING &&
        extFuns[n]?.firstOrNull { extMatches(t, it.params[0].type, it.typeParams) }?.let { it.name in compilationContext.libFuns && it.params.getOrNull(1)?.type?.name == "String" } == true &&
        e0.args.any { it !is NamedE && probeType(it) == Ty.Char })
        return withTemps(listOf(r)) { (x) -> method(genExpr(x), n, CallE(e0.callee, e0.typeArgs, e0.args.map { if (it !is NamedE && probeType(it) == Ty.Char) strL(it) else it }, e0.lambda, line = line)) }
    // An extension `compareTo` that [operatorExtensions] left out above has a built-in one for these operands.
    val ordered = n == "compareTo" && e0.args.size == 1 && (t.isNum || t == Ty.Char || t == Ty.I1 || t == Ty.Str)
    if (!hasMember(t, n)) extFuns[n]?.filter { extMatches(t, it.params[0].type, it.typeParams) && !(nn && it.params[0].type.nullable && t.llvm != "ptr") && (!ordered || it.params[0].type.nullable) }?.takeIf { it.isNotEmpty() }?.let { return extensionCall(r, n, it, e0) }
    // The list functions of sets, ranges, primitive arrays, strings and maps work on a copy of the elements.
    if (n in COLLECTION_FUN_NAMES && "kxEntries" in extFuns && (!hasMember(t, n) || argc > 0 && n in setOf("count", "first", "last", "firstOrNull", "lastOrNull")) && !(n == "forEach" && t is Ty.MapTy)) {
        val copy = if (mapArgs(t) != null) "kxEntries" else "toList"
        if (mapArgs(t) != null || t is Ty.Arr || t == Ty.Str || n != "reversed" && t is Ty.Cls && t.name in compilationContext.libClasses && hasMember(t, copy) || isLibCollection(t))
            return method(method(r, copy, CallE(MemberE((e0.callee as? MemberE)?.recv ?: e0.callee, copy, false, line = line), emptyList(), emptyList(), null, line = line)), n, e0)
    }
    // `x.p(args)` for a property `p` of function type with a getter (a class getter or an extension property): invoke its value.
    if ((t is Ty.Cls && classes.getValue(t.name).methods.let { "\$prop\$$n" in it && n !in it }) ||
        (!hasMember(t, n) && extFuns["\$prop\$$n"]?.any { it.params.size == 1 && extMatches(t, it.params[0].type, it.typeParams) } == true)) {
        return withTemps(listOf(r)) { (x) ->
            val pe = MemberE(x, n, false, line = line)
            val f = genExpr(pe)
            invokeValue(f, CallE(pe, e0.typeArgs, e0.args, e0.lambda, line = line)) ?: fail("unknown method ${t}.$n()")
        }
    }
    if (n == "count" && argc == 0 && t is Ty.ListTy) return property(r, "size")
    // The operators of primitive arrays called by name: `bytes?.set(0, 1)`.
    if (t is Ty.Arr && (n == "get" && argc == 1 || n == "set" && argc == 2) && e0.args.size == argc && e0.args.none { it is NamedE }) return withTemps(listOf(r)) { (x) ->
        val element = IndexE(x, e0.args[0], line = line)
        if (n == "get") genExpr(element) else { genStmt(AssignS(element, "=", e0.args[1], line = line)); Val("", Ty.Unit) }
    }
    dataMethod(r, n, e0)?.let { return it }
    // `forEach` of a map, a string, a primitive array or a range whose receiver is already evaluated (see scopeFn).
    if (n == "forEach" && eachLoop(t) && e0.lambda != null && e0.args.isEmpty() && e0.lambda.params.size <= 1)
        return withTemps(listOf(r)) { (x) -> genStmt(ForS(e0.lambda.params.firstOrNull() ?: "it", x, e0.lambda, line)); Val("", Ty.Unit) }
    if ((t is Ty.ListTy && n in setOf("map", "filter", "forEach", "sumOf", "count") || n == "forEach" && eachLoop(t)) && e0.lambda == null && e0.args.size == 1 && e0.args[0] !is NamedE) {
        // A function value or callable reference argument becomes an inline lambda `{ f(it) }`.
        val a = e0.args[0]
        val it0 = NameE("it", line = line)
        val tn = ((a as? UnE)?.e as? NameE)?.n
        val call: E = when {
            a is UnE && a.op == UnOp.REF && a.e is NullL && lookup(a.ref!!) == null -> CallE(NameE(a.ref), emptyList(), listOf(it0), null)
            // `xs.map(O::f)` of an object, `xs.map(C::f)` of a function of the companion object.
            a is UnE && a.op == UnOp.REF && tn != null && lookup(tn) == null && tn in classes && ("\$get\$$tn" in sigs || !hasMemberNamed(Ty.Cls(tn), a.ref!!) && a.ref in prog.companions[tn]?.second.orEmpty()) ->
                CallE(MemberE(a.e, a.ref!!, false, line = line), emptyList(), listOf(it0), null)
            a is UnE && a.op == UnOp.REF && tn != null && lookup(tn) == null && tn in classes -> {
                val m = a.ref!!
                if (m in classes.getValue(tn).methods && !m.startsWith("\$prop\$")) CallE(MemberE(it0, m, false), emptyList(), emptyList(), null) else MemberE(it0, m, false)
            }
            // `xs.forEach(sb::append)`: a direct call picks the overload by the element type.
            a is UnE && a.op == UnOp.REF && tn != null && tn != "it" && lookup(tn)?.t == Ty.SB -> CallE(MemberE(a.e, a.ref!!, false, line = line), emptyList(), listOf(it0), null)
            else -> CallE(a, emptyList(), listOf(it0), null)
        }.also { it.line = line }
        return method(r, n, CallE(e0.callee, e0.typeArgs, emptyList(), Block(listOf(ExprS(call, line = line))), line = e0.line))
    }
    // A trailing lambda on a built-in method that is not an inline lambda builtin is an ordinary last argument.
    val e = if (e0.lambda != null && t !is Ty.Cls && t !is Ty.Iface && !(t is Ty.ListTy && n in setOf("map", "filter", "forEach", "sumOf", "count")) && n != "usePinned")
        CallE(e0.callee, e0.typeArgs, allArgs(e0), null) else e0
    val res: Val = when {
        t.isNum && !t.isFp && (n == "toUByte" || n == "toUShort") -> {
            val w = if (n == "toUByte") "i8" else "i16"
            val narrow = when (t) {
                Ty.I8 -> if (w == "i8") r.v else emitT("sext i8 ${r.v} to i16")
                else -> emitT("trunc ${t.llvm} ${r.v} to $w")
            }
            Val(emitT("zext $w $narrow to i32"), Ty.U32)
        }
        (t.isNum || t == Ty.Char) && n == "toShort" -> {
            val i = if (t == Ty.Char) Val(r.v, Ty.I32) else if (t.isFp) fpToInt(r, Ty.I32) else coerce(r, Ty.I32)
            Val(emitT("sext i16 ${emitT("trunc i32 ${i.v} to i16")} to i32"), Ty.I32)
        }
        (t.isNum && n in setOf("toInt", "toUInt", "toLong", "toULong", "toByte", "toDouble", "toFloat", "toString")) ||
            // `Int?.toString()` too: appendVal prints a null NBox as "null".
            ((t == Ty.Char || t == Ty.I1 || t is Ty.ListTy || t is Ty.Arr || t is Ty.NBox || t.isUnit) && n == "toString" && e.args.isEmpty()) -> {
            if (n == "toString") { val sb = emitT("call ptr @rt_sb_new()"); appendVal("rt_sb_", "ptr $sb, ", r); return Val(emitT("call ptr @rt_sb_done(ptr $sb)"), Ty.Str, true) }
            val target = when (n) { "toInt" -> Ty.I32; "toUInt" -> Ty.U32; "toLong" -> Ty.I64; "toULong" -> Ty.U64; "toByte" -> Ty.I8; "toFloat" -> Ty.F32; else -> Ty.F64 }
            when {
                // Kotlin conversions saturate and map NaN to 0 (llvm.fpto[su]i.sat); Byte goes through Int.
                t.isFp && target.isInt -> fpToInt(r, target)
                t == Ty.F64 && target == Ty.F32 -> Val(emitT("fptrunc double ${r.v} to float"), target)
                else -> coerce(r, target)
            }
        }
        t == Ty.RawPtr && r.v == "null" && n == "toString" && e.args.isEmpty() -> Val(cstr("null"), Ty.Str)
        t == Ty.RawPtr && n == "toKString" -> Val(emitT("call ptr @rt_str_from_c(ptr ${r.v})"), Ty.Str, true)
        t == Ty.Str && n == "toKString" -> return r
        // A null String (e.g. `T = String?` in a generic) prints as "null"; literals are immortal, so ownership holds.
        t == Ty.Str && n == "toString" -> return if (r.v.startsWith("@")) r else Val(emitT("select i1 ${emitT("icmp eq ptr ${r.v}, null")}, ptr ${cstr("null")}, ptr ${r.v}"), Ty.Str, r.owned)
        t == Ty.Pinned && n == "addressOf" -> {
            val i = coerce(genExpr(e.args.single()), Ty.I64)
            Val(emitT("getelementptr i8, ptr ${emitT("getelementptr i8, ptr ${r.v}, i64 8")}, i64 ${i.v}"), Ty.RawPtr)
        }
        t is Ty.Cls && n !in classes.getValue(t.name).methods && classes.getValue(t.name).index(n) >= 0 && callable(classes.getValue(t.name).let { c -> c.fields[c.index(n)].second }) -> {
            return invokeValue(property(r, n), e)!! // property() takes over an owned receiver
        }
        t is Ty.Cls || t is Ty.Iface -> {
            fun call() = if (t is Ty.Cls) callMethod(r, classes.getValue(t.name), n, e) else callIface(r, ifaces.getValue((t as Ty.Iface).name), n, e)
            val v = if (e.args.isEmpty() && (n == "toString" || n == "hashCode") && mayBeNull(r, e)) orForNull(r, n, ::call) else call()
            releaseIfOwned(r); return v
        }
        t == Ty.Char && (n == "toInt" || n == "code") -> charCode(r)
        t.isInt && n == "toChar" -> Val(emitT("and i32 ${coerce(r, Ty.I32).v}, 65535"), Ty.Char)
        t == Ty.SB && n == "append" -> {
            withPendingTemp(r) {
                // `append(s, start, end)` takes a part of `s`; `append(a, b)` takes several strings.
                val range = e.args.size == 3 && probeType(e.args[1])?.isInt == true
                for (a in if (range) listOf(CallE(MemberE(e.args[0], "substring", false, line = line), emptyList(), e.args.drop(1), null, line = line)) else e.args)
                    appendVal("rt_sb_", "ptr ${r.v}, ", genExpr(a))
            }
            return r
        }
        t == Ty.SB && n == "appendLine" && e.args.size <= 1 -> {
            withPendingTemp(r) {
                if (e.args.isNotEmpty()) appendVal("rt_sb_", "ptr ${r.v}, ", genExpr(e.args[0]))
                appendVal("rt_sb_", "ptr ${r.v}, ", Val("10", Ty.Char))
            }
            return r
        }
        t == Ty.SB && (n == "setLength" && e.args.size == 1 || n == "clear" && e.args.isEmpty()) -> {
            val len = if (n == "clear") "0" else withPendingTemp(r) { coerce(genExpr(e.args[0]), Ty.I64).v }
            emit("call void @rt_sb_set_length(ptr ${r.v}, i64 $len)")
            if (n == "clear") return r else Val("", Ty.Unit)
        }
        t == Ty.SB && n == "toString" -> sbText(r)
        t is Ty.MapTy && e.args.isEmpty() && e.lambda == null && n in setOf("isEmpty", "isNotEmpty", "clear") -> when (n) {
            "clear" -> { emit("call void @rt_map_clear(ptr ${r.v})"); Val("", Ty.Unit) }
            else -> Val(emitT("icmp ${if (n == "isEmpty") "eq" else "ne"} i64 ${emitT("call i64 @rt_map_size(ptr ${r.v})")}, 0"), Ty.I1)
        }
        // `remove(k)`: a reference value is handed over to the caller (null when absent).
        t is Ty.MapTy && n == "remove" && e.args.size == 1 -> {
            val kv = genExpr(e.args[0])
            val k = mapKey(kv, t)
            val old = if (t.v.isRef || e0.callee === unusedCall) null else mapGet(r, t, k, false)
            val x = emitT("call i64 @rt_map_remove(ptr ${r.v}, i64 $k, i64 0)")
            releaseIfOwned(kv)
            if (t.v.isRef) Val(fromSlot(x, t.v), t.v, true) else old ?: Val("", Ty.Unit)
        }
        t is Ty.MapTy && (n == "containsKey" || n == "get" || n == "put" || n == "getOrDefault") -> {
            val kv = genExpr(e.args[0])
            val k = mapKey(kv, t)
            // String keys are retained by the map; an owned temporary key is released after the call.
            when (n) {
                "containsKey" -> Val(emitT("icmp ne i32 ${emitT("call i32 @rt_map_contains(ptr ${r.v}, i64 $k)")}, 0"), Ty.I1)
                "get" -> mapGet(r, t, k, e0 === nonNullGet || e === nonNullGet).let { v -> if (r.owned) consume(v) else v }
                "getOrDefault" -> if (t.v.isRef) {
                    // Result is owned: the default is consumed; a found value is retained and the default released.
                    val d = consume(coerce(genArg(e.args[1]), t.v))
                    val ds = toSlot(d)
                    val vs = emitT("call i64 @rt_map_get_or(ptr ${r.v}, i64 $k, i64 $ds)")
                    val v = fromSlot(vs, t.v)
                    val hit = label("godhit"); val done = label("goddone")
                    // CLR slot conversions must feed only the map ABI. Compare the unpacked handles.
                    val different = if (compilationContext.clrObjects) "icmp ne ptr $v, ${d.v}" else "icmp ne i64 $vs, $ds"
                    condBr(emitT(different), hit, done)
                    startBlock(hit); retain(v, t.v); release(d); br(done)
                    startBlock(done)
                    Val(v, t.v, true)
                } else Val(fromSlot(emitT("call i64 @rt_map_get_or(ptr ${r.v}, i64 $k, i64 ${toSlot(coerce(genExpr(e.args[1]), t.v))})"), t.v), t.v)
                else -> {
                    val v = if (t.v.isRef) consume(coerce(genArg(e.args[1]), t.v)) else coerce(genExpr(e.args[1]), t.v)
                    val old = if (e0.callee === unusedCall) Val("", Ty.Unit) else consume(mapGet(r, t, k, false))
                    emit("call void @rt_map_put(ptr ${r.v}, i64 $k, i64 ${toSlot(v)})"); old
                }
            }.also { releaseIfOwned(kv) }
        }
        t is Ty.ListTy && e.lambda != null && n in setOf("map", "filter", "forEach", "sumOf", "count") -> listLambda(r, t, n, e.lambda)
        // `sum()` of a numeric list: `sumOf { it }` (Int/Long/Double/... element types).
        t is Ty.ListTy && n == "sum" && e.args.isEmpty() && e.lambda == null && t.elem.isNum ->
            listLambda(r, t, "sumOf", Block(listOf(ExprS(NameE("it", line = line)))))
        t == Ty.Arr(Ty.I8) && n == "usePinned" -> {
            val lam = e.lambda ?: fail("usePinned needs a lambda")
            scopes.add(Scope())
            val it = declare("it", Ty.Pinned, false, false)
            emit("store ptr ${r.v}, ptr ${it.slot}")
            val v = genBlockBody(lam, true)
            scopes.removeAt(scopes.size - 1)
            v
        }
        t is Ty.ListTy && n == "add" -> {
            val v = consume(coerce(argFor(e.args.single(), t.elem, true), t.elem))
            emit("call void @rt_list_add(ptr ${r.v}, i64 ${toSlot(v)})")
            Val("true", Ty.I1)
        }
        t is Ty.ListTy && n == "get" -> {
            val i = withPendingTemp(r) { coerce(genExpr(e.args.single()), Ty.I64) }
            listIdx(r, i)
            val v = Val(fromSlot(emitT("call i64 @rt_list_get(ptr ${r.v}, i64 ${i.v})"), t.elem), t.elem)
            if (r.owned) consume(v) else v
        }
        t is Ty.ListTy && n == "removeAt" -> {
            val i = withPendingTemp(r) { coerce(genExpr(e.args.single()), Ty.I64) }
            listIdx(r, i)
            Val(fromSlot(emitT("call i64 @rt_list_remove_at(ptr ${r.v}, i64 ${i.v})"), t.elem), t.elem, t.elem.isRef)
        }
        // The read-only functions of `CharSequence` work on the current text.
        t == Ty.SB -> method(sbText(r), n, e0)
        else -> { needStarMember(r.t, n); fail("unknown method ${r.t}.$n()") }
    }
    releaseIfOwned(r)
    return res
}

/** [recv]: an owned receiver, released if an argument throws. */
internal fun NativeBackend.methodArgs(sig: FunSig, e: CallE, recv: Val? = null): List<Val> {
    val all = allArgs(e)
    if (sig.params.size != all.size) fail("${sig.name} expects ${sig.params.size} arguments")
    val base = argTemps.size
    if (recv != null && recv.owned) argTemps.add(Triple(recv, tryStack.size, body))
    try { return evalArgs(all.size) { i -> coerce(argFor(all[i], sig.params[i]), sig.params[i]) } }
    finally { while (argTemps.size > base) argTemps.removeAt(argTemps.size - 1) }
}

/** Call arguments including a trailing lambda (`f(x) { ... }`). */
internal fun NativeBackend.allArgs(e: CallE): List<E> = if (e.lambda != null) e.args + LambdaE(e.lambda) else e.args

/** Inline expansion of map/filter/forEach/sumOf/count (Kotlin's are inline functions too). */
internal fun NativeBackend.listLambda(r: Val, t: Ty.ListTy, n: String, lam: Block): Val {
    val param = lam.params.firstOrNull() ?: "it"
    val initPos = body.length
    val res = if (n == "map" || n == "filter") tmp() else ""
    val acc = if (n == "sumOf" || n == "count") "%l.acc.${tmpN++}" else ""
    var accTy: Ty = Ty.I32
    var mapTy: Ty = Ty.Unit
    val idx = "%l.idx.${tmpN++}"
    allocas.append("  $idx = alloca i64\n")
    emit("store i64 0, ptr $idx")
    val lc = label("lam.cond"); val lb = label("lam.body"); val ls = label("lam.step"); val le = label("lam.end")
    startBlock(lc)
    val i = emitT("load i64, ptr $idx")
    condBr(emitT("icmp slt i64 $i, ${emitT("call i64 @rt_list_size(ptr ${r.v})")}"), lb, le)
    startBlock(lb)
    val elem = Val(fromSlot(emitT("call i64 @rt_list_get(ptr ${r.v}, i64 $i)"), t.elem), t.elem)
    scopes.add(Scope())
    val pl = declare(param, t.elem, false, false)
    emit("store ${t.elem.llvm} ${elem.v}, ptr ${pl.slot}")
    // An abrupt exit abandons both the receiver and any partially built result.
    // All lists use rt_list_release. The allocation below supplies the element destructor.
    val v = withPendingTemp(r) {
        if (res.isEmpty()) genBlockBody(lam, n != "forEach")
        else withPendingTemp(Val(res, t, true)) { genBlockBody(lam, true) }
    }
    scopes.removeAt(scopes.size - 1)
    when (n) {
        "map" -> { val x = if (v.t == Ty.Unit) coerce(usedValue(v), Ty.UnitV) else v; mapTy = x.t; val c = consume(x); emit("call void @rt_list_add(ptr $res, i64 ${toSlot(c)})") }
        "filter" -> {
            val add = label("lam.add")
            condBr(coerce(v, Ty.I1).v, add, ls)
            startBlock(add)
            if (t.elem.isRef) retain(elem.v, t.elem)
            emit("call void @rt_list_add(ptr $res, i64 ${toSlot(elem)})")
        }
        "forEach" -> releaseIfOwned(v)
        "sumOf" -> {
            if (!v.t.isNum) fail("sumOf selector must return a number")
            accTy = if (v.t == Ty.I8) Ty.I32 else v.t
            val cur = emitT("load ${accTy.llvm}, ptr $acc")
            val nv = arith(BinOp.PLUS, Val(cur, accTy), v)
            emit("store ${accTy.llvm} ${nv.v}, ptr $acc")
        }
        "count" -> {
            val inc = label("lam.inc")
            condBr(coerce(v, Ty.I1).v, inc, ls)
            startBlock(inc)
            emit("store i32 ${emitT("add i32 ${emitT("load i32, ptr $acc")}, 1")}, ptr $acc")
        }
    }
    startBlock(ls)
    emit("store i64 ${emitT("add i64 ${emitT("load i64, ptr $idx")}, 1")}, ptr $idx")
    br(lc)
    startBlock(le)
    val init = when (n) {
        "map" -> "  $res = call ptr @rt_list_new(ptr ${releaseFn(mapTy) ?: "null"})\n"
        "filter" -> "  $res = call ptr @rt_list_new(ptr ${releaseFn(t.elem) ?: "null"})\n"
        "sumOf", "count" -> {
            allocas.append("  $acc = alloca ${accTy.llvm}\n")
            "  store ${accTy.llvm} ${if (accTy.isFp) "0.0" else "0"}, ptr $acc\n"
        }
        else -> ""
    }
    body.insert(initPos, init)
    return when (n) {
        "map" -> { if (mapTy == Ty.Unit) fail("map lambda must return a value"); Val(res, Ty.ListTy(mapTy), true) }
        "filter" -> Val(res, t, true)
        "sumOf", "count" -> Val(emitT("load ${accTy.llvm}, ptr $acc"), accTy)
        else -> Val("", Ty.Unit)
    }
}

private val TRIMS = setOf("trim", "trimStart", "trimEnd")

/** Element kind (I, L, C, or O for a range that is not iterated) of a range built from [a] and [b]. */
internal fun NativeBackend.rangeKind(a: Ty, b: Ty): String = when {
    a == Ty.Char && b == Ty.Char -> "C"
    a.isUnsigned || b.isUnsigned -> if (a == Ty.U64 || b == Ty.U64 || a == Ty.I64 || b == Ty.I64) "UL" else "U"
    a == Ty.I64 || b == Ty.I64 -> "L"
    a.isInt && b.isInt -> "I"
    a == b && (a.isFp || a == Ty.Str) -> "O"
    else -> fail("cannot build a range of $a and $b")
}

internal fun NativeBackend.progKind(t: Ty): String? = (t as? Ty.Cls)?.let { PROGRESSIONS[it.name] }

/** The library's ranges declare `equals` and `hashCode` in a program with `Any` only. */
internal fun NativeBackend.needRangeEquality(t: Ty) {
    val name = when (t) { is Ty.Cls -> t.name; is Ty.Iface -> t.name; else -> return }.substringBefore('$')
    if ("Any" !in ifaces && (name in PROGRESSIONS || name == "KxClosedRange" || name == "ClosedRange")) throw NeedAny()
}

/** `a..b`, `a until b`, `a downTo b`, `p step n` as values: progression objects from the prelude. */
internal fun NativeBackend.rangeValue(e: BinE): Val {
    val a = genExpr(e.l)
    // `C(0)..C(2)` on a class: its `operator fun rangeTo` (member or extension), not a prelude progression.
    val isObject = a.t is Ty.Cls || a.t is Ty.Iface
    if (e.op == BinOp.RANGE && isObject && progKind(a.t) == null && hasRangeTo(a.t)) return method(a, "rangeTo", opCall("rangeTo", e.r))
    val b = genExpr(e.r)
    val k = if (e.op == BinOp.STEP) progKind(a.t) ?: fail("step on ${a.t}") else if (isObject && a.t == b.t) "O" else rangeKind(a.t, b.t)
    if (k == "O" && e.op != BinOp.RANGE) fail("'${if (e.op == BinOp.UNTIL) "until" else "downTo"}' on ${a.t} is not supported")
    val fn = "kt_" + when (e.op) { BinOp.RANGE -> "rangeTo"; BinOp.UNTIL -> "until"; BinOp.DOWN_TO -> "downTo"; BinOp.STEP -> "step"; else -> error("internal: range operator ${e.op}") } + k
    return withTemps(listOf(a, b)) { (x, y) -> genNamedCall(fn, CallE(NameE(fn), emptyList(), listOf(x, y), null)) }
}

private fun NativeBackend.hasRangeTo(t: Ty): Boolean =
    hasMember(t, "rangeTo") || extFuns["rangeTo"].orEmpty().any { extMatches(t, it.params[0].type, it.typeParams) }

/** `x in r`: range literals compare against their bounds directly; other values call `contains`. */
internal fun NativeBackend.inRange(xe: E, re: E): Val {
    if (re is BinE && re.op in setOf(BinOp.RANGE, BinOp.UNTIL, BinOp.DOWN_TO) && probeType(re.l).let { it != Ty.Str && it !is Ty.Cls && it !is Ty.Iface }) {
        val x = genExpr(xe); val lo = genExpr(re.l); val hi = genExpr(re.r)
        val k = rangeKind(lo.t, hi.t)
        if (k == "O" && (x.t != lo.t || re.op != BinOp.RANGE)) fail("'in' of ${x.t} and a range of ${lo.t} is not supported")
        val t0 = when (k) { "O" -> x.t; "C" -> Ty.I32; "L" -> Ty.I64; "U" -> Ty.U32; "UL" -> Ty.U64; else -> if (x.t == Ty.I64) Ty.I64 else Ty.I32 }
        // A wider value is compared in its own type (`x: ULong in UInt.MIN_VALUE..UInt.MAX_VALUE`).
        val t = if (k != "C" && x.t.isInt && x.t.rank > t0.rank && x.t.isUnsigned == t0.isUnsigned) x.t else t0
        val c = { v: Val -> if (v.t == Ty.Char) Val(v.v, Ty.I32) else coerce(v, t) }
        // `10L in 1..10` with an extension `ClosedRange<Int>.contains(value: Long)` of the program calls the extension.
        if (x.t != lo.t && extFuns["contains"].orEmpty().any { it.params.size == 2 && it.params[0].type.name == "ClosedRange" && resolveOrNull(it.params[1].type) == x.t })
            fail("'in' of ${x.t} and a range of ${lo.t} with an extension contains is not supported")
        if (k == "C" && x.t != Ty.Char) fail("type mismatch: expected Char, found ${x.t}")
        val xv = c(x); val l = c(lo); val h = c(hi)
        val (p, q) = when (re.op) {
            BinOp.RANGE -> compare(BinOp.LE, l, xv) to compare(BinOp.LE, xv, h)
            BinOp.UNTIL -> compare(BinOp.LE, l, xv) to compare(BinOp.LT, xv, h)
            else -> compare(BinOp.LE, h, xv) to compare(BinOp.LE, xv, l)
        }
        return Val(emitT("and i1 ${p.v}, ${q.v}"), Ty.I1)
    }
    val r = genExpr(re)
    return withTemps(listOf(r)) { (rv) -> genExpr(CallE(MemberE(rv, "contains", false, line = line), emptyList(), listOf(xe), null, line = line)) }
}

internal fun NativeBackend.charOp(op: BinOp, a: Val, b: Val): Val {
    val asInt = { v: Val -> if (v.t == Ty.Char) Val(v.v, Ty.I32) else v }
    return when {
        op in setOf(BinOp.EQ, BinOp.NE, BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE) && a.t == Ty.Char && b.t == Ty.Char -> compare(op, asInt(a), asInt(b))
        op == BinOp.MINUS && a.t == Ty.Char && b.t == Ty.Char -> arith(BinOp.MINUS, asInt(a), asInt(b))
        // Char arithmetic wraps modulo 2^16.
        (op == BinOp.PLUS || op == BinOp.MINUS) && a.t == Ty.Char && b.t.isInt -> Val(emitT("and i32 ${arith(op, asInt(a), coerce(b, Ty.I32)).v}, 65535"), Ty.Char)
        op == BinOp.PLUS && (a.t == Ty.Str || a.t == Ty.Char && b.t == Ty.Str) -> concat(a, b)
        else -> fail("operator $op on ${a.t} and ${b.t}")
    }
}

internal fun NativeBackend.concat(a: Val, b: Val): Val {
    val sb = emitT("call ptr @rt_sb_new()")
    appendVal("rt_sb_", "ptr $sb, ", a); appendVal("rt_sb_", "ptr $sb, ", b)
    return Val(emitT("call ptr @rt_sb_done(ptr $sb)"), Ty.Str, true)
}
