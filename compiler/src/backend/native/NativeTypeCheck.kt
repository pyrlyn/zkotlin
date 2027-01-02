package zkotlin

// Type tests and casts: `is`/`as`/`as?`, smart casts, runtime class names and class literals.
// Members of [NativeBackend], split out by concern (extension functions on the backend instance).

/** Classes that are [cls] or derive from it. */
internal fun NativeBackend.subclassesOf(cls: String): List<String> = classes.values.filter { it.name == cls || cls in it.ancestors }.map { it.name }.sorted()

/** Dynamic type test of a non-null object pointer against class [cls] (compares vtables). */
internal fun NativeBackend.isInstance(p: String, cls: String): String {
    if (clrPreludeException(cls)) return clrExceptionIs(p, cls)
    val subs = subclassesOf(cls)
    if (subs.isEmpty()) return "false"
    if (compilationContext.clrObjects) {
        val id = emitT("load i64, ptr ${emitT("getelementptr i8, ptr $p, i64 ${ClrObj.OFF_ID}")}")
        var r: String? = null
        for (x in subs) { val c = emitT("icmp eq i64 $id, ${clrObjectId(x)}"); r = if (r == null) c else emitT("or i1 $r, $c") }
        return r!!
    }
    val vt = emitT("load ptr, ptr ${emitT("getelementptr i8, ptr $p, i64 8")}")
    var r: String? = null
    for (x in subs) { val c = emitT("icmp eq ptr $vt, @vt.$x"); r = if (r == null) c else emitT("or i1 $r, $c") }
    return r!!
}

/** i1 for `v is t` (does not consume [v]). */
internal fun NativeBackend.isCheck(v: Val, t0: TypeRef): String {
    val t = inferTypeArgs(t0, v.t)
    // A nullable primitive is null or an AnyBox: checked like an `Any?`.
    if (v.t is Ty.NBox) return isCheck(Val(v.v, Ty.Iface("Any"), false), t)
    if (Regex("Function\\d+").matches(t.name)) fail("type checks against ${t.name} are not supported")
    val star = t.args.any { it.name == "*" }
    val target = if (star || t.name == "Number") null else resolveOrNull(t)
    if ((v.t == Ty.UnitV || v.t == Ty.Unit) && (target == Ty.UnitV || target == Ty.Unit)) return "true"
    // The library's own comparable types do not implement the interface `Comparable` here.
    val comparable = star && t.name == "Comparable"
    if (comparable && (v.t.isNum || v.t == Ty.Char || v.t == Ty.I1)) return "true"
    if (v.t.llvm != "ptr") return if (target == v.t || t.name == "Any") "true" else "false"
    if (v.v == "null") return if (t.nullable) "true" else "false"
    val nonNull = if (t.nullable) "true" else emitT("icmp ne ptr ${v.v}, null")
    if (t.name == "Any" || comparable && v.t == Ty.Str) return nonNull
    if (target == Ty.UnitV && isAny(v.t)) unitObject()?.let { unit ->
        val isUnit = emitT("icmp eq ptr ${v.v}, $unit")
        return if (t.nullable) emitT("or i1 $isUnit, ${emitT("icmp eq ptr ${v.v}, null")}") else isUnit
    }
    if (target != null && statically(v.t, target)) return nonNull
    if (!(v.t is Ty.Cls || v.t is Ty.Iface)) return if (target == v.t) nonNull else "false"
    // The object over a library collection ([toIterable]) does not tell which one it is.
    if (iterableElem(v.t) != null && (target == null || target is Ty.ListTy || copiesToList(target))) fail("type check of an Iterable against ${t.name} is not supported")
    if (isAny(v.t) && target is Ty.Iface && target.name.substringBefore('$') == "Comparable") fail("Any as Comparable is not supported")
    if (isAny(v.t) && target != null && target !is Ty.Cls && target !is Ty.Iface && anyBoxName(target) == null) fail("type check of Any against $target is not supported")
    val boxed = if (isAny(v.t)) target?.let { anyBoxName(it) } else null
    val special = if (isAny(v.t) && t.name in LISTY && (star || target is Ty.ListTy)) (if (target is Ty.ListTy) listOfNotNull(anyBoxName(target)?.let { "AnyBox$it" }) else (listOf("") + ANY_BOXED).map { "AnyBoxList$it" } + classes.keys.filter { it.startsWith("AnyBoxOf\$ArrayList") })
    else if (isAny(v.t) && star && t.name in MAP_TYPES) classes.keys.filter { it.startsWith("AnyBoxOf\$HashMap") } + instanceClasses(OBJ_MAP, true)
    else if (isAny(v.t) && star && t.name in setOf("Set", "MutableSet", "LinkedHashSet")) instanceClasses("HashSet", true)
    else if (comparable) instanceClasses("Comparable", true) + classes.keys.filter { isEnumTy(Ty.Cls(it)) } + (if (isAny(v.t)) ANY_BOXED.map { "AnyBox$it" } else emptyList())
    else if (target == null && !star) when (t.name) {
        "Number" -> if (isAny(v.t)) listOf("Int", "Long", "Double", "Float", "Byte", "UInt", "ULong").map { "AnyBox$it" } else emptyList()
        "CharSequence" -> if (isAny(v.t)) listOf("AnyBoxString") else emptyList()
        else -> fail("unknown type ${t.name}")
    } else null
    val subs = if (special != null) special else if (boxed != null) listOf("AnyBox$boxed") else {
        val name = (target as? Ty.Cls)?.name ?: (target as? Ty.Iface)?.name ?: if (star) t.name else return "false"
        instanceClasses(name, star)
    }
    if (subs.isEmpty()) return if (t.nullable) emitT("icmp eq ptr ${v.v}, null") else "false"
    val from = cur
    val lc = label("is.chk"); val le = label("is.end")
    val isNull = emitT("icmp eq ptr ${v.v}, null")
    condBr(isNull, le, lc)
    startBlock(lc)
    val r = if (target is Ty.Cls && clrPreludeException(target.name) && subs.all { clrPreludeException(it) }) clrExceptionIs(v.v, target.name)
        else if (compilationContext.clrObjects) {
            val id = emitT("load i64, ptr ${emitT("getelementptr i8, ptr ${v.v}, i64 ${ClrObj.OFF_ID}")}")
            var acc: String? = null
            for (x in subs) { val c = emitT("icmp eq i64 $id, ${clrObjectId(x)}"); acc = if (acc == null) c else emitT("or i1 $acc, $c") }
            acc!!
        } else {
            val vt = emitT("load ptr, ptr ${emitT("getelementptr i8, ptr ${v.v}, i64 8")}")
            var acc: String? = null
            for (x in subs) { val c = emitT("icmp eq ptr $vt, @vt.$x"); acc = if (acc == null) c else emitT("or i1 $acc, $c") }
            acc!!
        }
    val fromC = cur
    br(le); startBlock(le)
    return emitT("phi i1 [ ${t.nullable}, %$from ], [ $r, %$fromC ]")
}

/** True if [e] is a parameter of the current generic instance typed by a type parameter whose bound is not
 *  `Double`/`Double?` (e.g. `Any`): `==` on it is boxed `equals`, which compares Doubles by bits (0.0 != -0.0). */
internal fun NativeBackend.boxedDoubleOperand(e: E): Boolean {
    val f = instFun ?: return false
    if (e !is NameE) return false
    val p = f.params.firstOrNull { it.name == e.n } ?: return false
    if (p.type.name !in tenv) return false
    val bound = TypeParamBounds.bounds["$instLine:${p.type.name}"]
    return bound == null || bound.name !in setOf("Double", "Float")
}

/** Library functions with an overload for `Double` in Kotlin, which compares numbers: `(-0.0).coerceIn(0.0, 1.0)` is -0.0. */
private val OVERLOADED_FOR_DOUBLE = setOf("coerceIn", "coerceAtLeast", "coerceAtMost")

/**
 * Does [e] compare two floating point numbers of a type parameter? Then `==` is `equals`, and `<` is `compareTo`, for which
 * NaN is the greatest number and -0.0 is less than 0.0. A local variable counts as one of the type parameter's type.
 */
internal fun NativeBackend.comparesAsObjects(e: BinE): Boolean {
    if (e.op == BinOp.EQ || e.op == BinOp.NE) { if (boxedDoubleOperand(e.l) || boxedDoubleOperand(e.r)) return true }
    else if (e.op !in ORDERINGS) return false
    val f = instFun ?: return false
    if (tenv.none { (tp, t) -> t.isFp && TypeParamBounds.bounds["$instLine:$tp"]?.name !in setOf("Double", "Float") }) return false
    if (f.name in CLOSED_RANGE_MEMBERS && owner?.name?.startsWith("KxClosedRange") == true || f.name.substringAfterLast('_').substringAfterLast('$') in OVERLOADED_FOR_DOUBLE) return false
    fun isNumber(x: E) = x is DblL || x is NameE && f.params.any { it.name == x.n && (it.type.name == "Double" || it.type.name == "Float") }
    return !isNumber(e.l) && !isNumber(e.r)
}
private val CLOSED_RANGE_MEMBERS = setOf("contains", "isEmpty")
private val ORDERINGS = setOf(BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE)

/** An Int64 that orders like `Double.compareTo`: the bits, with the order of the negative numbers reversed. */
internal fun NativeBackend.doubleOrder(v: Val): String {
    val bits = doubleBits(v)
    val magnitude = emitT("lshr i64 ${emitT("ashr i64 $bits, 63")}, 1")
    return emitT("xor i64 $bits, $magnitude")
}

internal fun NativeBackend.fpToInt(r: Val, target: Ty): Val {
    val w = if (target == Ty.I8) Ty.I32 else target
    val fn = "llvm.${if (w.isUnsigned) "fptoui" else "fptosi"}.sat.${w.llvm}.${if (r.t == Ty.F32) "f32" else "f64"}"
    val v = Val(emitT("call ${w.llvm} @$fn(${r.t.llvm} ${r.v})"), w)
    return if (target == Ty.I8) Val(emitT("trunc i32 ${v.v} to i8"), Ty.I8) else v
}

internal fun NativeBackend.doubleBits(v0: Val): String {
    val v = coerce(v0, Ty.F64)
    val b = emitT("bitcast double ${v.v} to i64")
    val nan = emitT("fcmp uno double ${v.v}, ${v.v}")
    return emitT("select i1 $nan, i64 9221120237041090560, i64 $b")
}

internal fun NativeBackend.genAs(cast: AsE): Val {
    val raw = cast.type.args.isEmpty() && (cast.type.name in genericClasses || cast.type.name in genericIfaces)
    val e0 = if (raw) AsE(cast.e, inferTypeArgs(cast.type, probeType(cast.e)), cast.safe, line = cast.line) else cast
    // `(x as Any) as X<*>` is `x as X<*>`, which keeps the static type arguments of `x`.
    (e0.e as? AsE)?.let { inner ->
        if (e0.type.args.any { it.name == "*" } && inner.type.name == "Any" && !inner.type.nullable && !inner.safe &&
            probeType(inner.e).let { it == null || it is Ty.Cls || it is Ty.Iface }) return genAs(AsE(inner.e, e0.type, e0.safe, line = e0.line))
    }
    // `x as T` in an instance with `T = Int?`: a cast to a nullable type.
    (tenv[e0.type.name] as? Ty.NBox)?.let { return genAs(AsE(e0.e, tyRef(it), e0.safe, line = e0.line)) }
    // `x as T` with an unbounded type parameter (implicit bound `Any?`) is unchecked: a null passes through.
    val e = if (instLine >= 0 && e0.type.name in tenv && !e0.type.nullable && !e0.safe && "$instLine:${e0.type.name}" in TypeParamBounds.unbounded)
        AsE(e0.e, TypeRef(e0.type.name, e0.type.args, true), false, line = e0.line) else e0
    // `x as T` with a class-bounded type parameter (`T : C`) is unchecked beyond the bound, as with erasure:
    // check against the bound, then view the value as the instance's type.
    if (instLine >= 0 && e0.type.name in tenv && !e0.type.nullable && !e0.safe && e0.type.args.isEmpty()) {
        val b = TypeParamBounds.bounds["$instLine:${e0.type.name}"]
        val tt = tenv.getValue(e0.type.name)
        if (b != null && b.args.isEmpty() && !b.nullable && b.name in classes && tt is Ty.Cls && tt.name != b.name) {
            val r = genAs(AsE(e0.e, b, false, line = e0.line))
            return Val(r.v, tt, r.owned)
        }
    }
    val v = genExpr(e.e)
    // `x as T` in an instance with `T = Unit` is unchecked, and a Unit result is the one `Unit`.
    if (!e0.safe && tenv[e0.type.name]?.isUnit == true) { releaseIfOwned(v); return Val("false", Ty.UnitV) }
    if (e.type.name == "Any" && "Any" in ifaces && (anyBoxName(v.t) != null || v.t.isUnit || v.t is Ty.Iface || v.t is Ty.Cls))
        // `x as Any` of a reference that may be null at run time (an unchecked `T` result): NullPointerException.
        return coerce(if (!e.type.nullable && !e.safe && v.t.llvm == "ptr" && v.v != "null") genNonNull(v) else v, Ty.Iface("Any"))
    if (e.type.name == "Number" && !isAny(v.t) && !v.t.isNum) fail("cast to Number is not supported")
    val star = e.type.args.any { it.name == "*" }
    val target = if (e.type.name == "Any") v.t else if (star) starArgs(e.type, v.t)?.let { resolve(TypeRef(it.name, it.args, false)) } ?: openStar(e.type)?.takeIf { !statically(v.t, it) } ?: (v.t.takeIf { v.t is Ty.Cls || v.t is Ty.Iface } ?: fail("unsupported cast to ${e.type.name}<*>")) else resolve(TypeRef(e.type.name, e.type.args, false))
    // `c as Continuation<Any>` with `c: Continuation<IC>`: unchecked (erased) between instances of one generic
    // interface whose type arguments are all references (same layout of the objects behind them).
    if (v.t is Ty.Iface && target is Ty.Iface && v.t != target && !e0.safe) {
        val oa = instOrigin[v.t.name]; val ob = instOrigin[target.name]
        val prim = setOf("Int", "Long", "Double", "Float", "Boolean", "Char", "Short", "Byte", "Unit", "UInt", "ULong", "UByte", "UShort")
        // Continuations convert their values (`Any` holds boxed primitives and strings): an adapter.
        if (oa != null && ob != null && oa.first == "Continuation" && ob.first == "Continuation" && "KcCastCont" in genericClasses) {
            val tmp = "\$ccast${suspConvN++}"
            val l = declare(tmp, v.t, false, true)
            emit("store ptr ${consume(v).v}, ptr ${l.slot}")
            return genExpr(CallE(NameE("KcCastCont", line = line), listOf(oa.second[0], ob.second[0]), listOf(NameE(tmp, line = line)), null, line = line)).let { r -> Val(r.v, target, r.owned) }
        }
        if (oa != null && ob != null && oa.first == ob.first && (oa.second + ob.second).none { it.name in prim && !it.nullable || isStar(it) }) return Val(v.v, target, v.owned)
    }
    // Instances of one generic class with different type arguments are distinct monomorphized classes.
    if (v.t is Ty.Cls && target is Ty.Cls && v.t != target && '$' in v.t.name && v.t.name.substringBefore('$') == target.name.substringBefore('$'))
        fail("unchecked cast between instances of generic class ${e.type.name} is not supported")
    // `xs as Array<Any?>` with `xs: Array<Int>` (an unchecked erasing cast that Kotlin code relies on): list
    // elements are stored in their own representation (an Int unboxed, an Any? boxed), so the list cannot be
    // reinterpreted and the runtime check would always fail. Other list casts keep that check, which only fails
    // when it runs.
    if (v.t is Ty.ListTy && target is Ty.ListTy && isAny(target.elem) && !statically(v.t, target))
        fail("unchecked cast from ${v.t} to $target is not supported")
    // `x as Int?` with `x: Int?`: the value itself, also when it is null.
    if (v.t is Ty.NBox && v.t.inner == target && e.type.nullable) return v
    if (v.v == "null" && target.llvm != "ptr" && (e.type.nullable || e.safe)) return Val("null", resolve(TypeRef(e.type.name, e.type.args, true)))
    // `null as Int` (also `null as T` in an instance with T = Int): always a NullPointerException, as in Kotlin.
    if (v.v == "null" && target.llvm != "ptr") {
        if (excMode) throwNew("NullPointerException", Val("null", Ty.Str))
        else { emit("call void @rt_panic(ptr ${cstr("NullPointerException")})"); emit("unreachable"); term = true }
        return Val("undef", Ty.Nothing)
    }
    // `x as Int` with `x: Int?` (also `v as T` in an instance with T = Int): null check, then unbox.
    if (v.t is Ty.NBox && target.llvm != "ptr" && !e0.type.nullable && !e0.safe) {
        if (v.t.inner == target) return genNonNull(v)
        fail("unsupported cast from ${v.t} to $target")
    }
    if (v.t.llvm != "ptr") {
        if (v.t == target) return v
        if (v.t.isUnit && target.isUnit) return coerce(v, target)
        // `f() as? Int` and `4 as? Unit`: never a Unit and something else.
        if (e.safe && (v.t.isUnit || target.isUnit)) return Val("null", if (target.llvm == "ptr") target else Ty.NBox(target))
        fail("unsupported cast from ${v.t} to $target")
    }
    if (v.v == "null") {
        if (e.type.nullable || e.safe) return Val("null", target)
    }
    if (statically(v.t, target) && (e.type.nullable || e.safe) && v.v != "null") return Val(v.v, target, v.owned)
    // `x as? Unit`, `x as Unit?`, `x as Unit` from Any: the one `Unit` is its own object, not a box.
    if (target == Ty.UnitV && v.t == Ty.NBox(target) && e.safe) return v
    if (target == Ty.UnitV && isAny(v.t)) unitObject()?.let { unit ->
        val orNull = Ty.NBox(target)
        if (e.safe) {
            val r = emitT("select i1 ${isCheck(v, TypeRef(e.type.name, e.type.args, false))}, ptr $unit, ptr null")
            releaseIfOwned(v)
            return Val(r, orNull)
        }
        val r = genAsChecked(v, e.type, orNull)
        if (e.type.nullable) return r
        releaseIfOwned(r)
        return Val("false", target)
    }
    if (target == Ty.UnitV && e.safe && !isAny(v.t)) { releaseIfOwned(v); return Val("null", Ty.NBox(target)) }
    val unboxing = isAny(v.t) && anyBoxName(target) != null
    // `a as T` (T unbounded, so nullable) unboxing from Any in an instance where T is a primitive or String:
    // a null passes through for String; otherwise checked like a non-null cast.
    if (unboxing && !e.safe && e.type.nullable && e !== e0) {
        if (target == Ty.Str) {
            val ln = label("asn.null"); val lv = label("asn.val"); val le = label("asn.end")
            condBr(emitT("icmp eq ptr ${v.v}, null"), ln, lv)
            startBlock(ln); br(le)
            startBlock(lv)
            val r = genAsChecked(v, e0.type, target)
            val vFrom = cur; br(le)
            startBlock(le)
            return Val(emitT("phi ptr [ null, %$ln ], [ ${r.v}, %$vFrom ]"), target, r.owned)
        }
        return genAsChecked(v, e0.type, target)
    }
    // `x as? Int`, `x as String?` from Any: null, or the checked value (a nullable primitive is the box itself).
    if (unboxing && (e.safe || e.type.nullable)) {
        val rt = if (target.llvm == "ptr") target else Ty.NBox(target)
        val lok = label("as.val"); val lno = label("as.null"); val le = label("as.end")
        condBr(if (e.safe) isCheck(v, TypeRef(e.type.name, e.type.args, false)) else emitT("icmp ne ptr ${v.v}, null"), lok, lno)
        startBlock(lno); releaseIfOwned(v); val nFrom = cur; br(le)
        startBlock(lok)
        val r = if (e.safe && rt is Ty.NBox) Val(v.v, rt, v.owned) else if (e.safe) unbox(v, target) else coerce(genAsChecked(v, TypeRef(e.type.name, e.type.args, false), target), rt)
        val vFrom = cur; br(le)
        startBlock(le)
        return Val(emitT("phi ptr [ null, %$nFrom ], [ ${r.v}, %$vFrom ]"), rt, r.owned)
    }
    // A safe cast of a reference to a primitive type would need a nullable primitive result (was invalid IR).
    if (e.safe && target.llvm != "ptr") fail("safe cast from ${v.t} to $target is not supported")
    if (!e.safe) return genAsChecked(v, e.type, target)
    val ok = isCheck(v, e.type)
    val lok = label("as.ok"); val lbad = label("as.bad")
    if (e.safe) {
        val from = cur
        condBr(ok, lok, lbad)
        startBlock(lbad)
        releaseIfOwned(v)
        val fromB = cur
        br(lok); startBlock(lok)
        return Val(emitT("phi ptr [ ${v.v}, %$from ], [ null, %$fromB ]"), target, v.owned)
    }
    error("unreachable")
}

/** Checked cast of reference [v] to [type] (resolved [target]): ClassCastException on mismatch, unboxing from Any. */
internal fun NativeBackend.genAsChecked(v: Val, type: TypeRef, target: Ty): Val {
    val unboxing = isAny(v.t) && anyBoxName(target) != null
    val ok = isCheck(v, type)
    val lok = label("as.ok"); val lbad = label("as.bad")
    condBr(ok, lok, lbad)
    startBlock(lbad)
    // A null reaching a non-null cast (an unchecked `T` holding null) is a NullPointerException, as in Kotlin.
    if (excMode && !type.nullable) {
        val lnull = label("as.npe"); val lcce = label("as.cce")
        condBr(emitT("icmp eq ptr ${v.v}, null"), lnull, lcce)
        startBlock(lnull); throwNew("NullPointerException", Val("null", Ty.Str))
        startBlock(lcce)
    }
    releaseIfOwned(v)
    val msg = "class ${v.t} cannot be cast to class ${type.name}"
    if (excMode) throwNew("ClassCastException", Val(cstr(msg), Ty.Str))
    else { emit("call void @rt_panic(ptr ${cstr("ClassCastException: $msg")})"); emit("unreachable"); term = true }
    startBlock(lok)
    // A cast between different representations (`it as Int` with `it: String`) always fails: the ok branch is
    // dead, its value only has to have the target's IR type.
    return if (unboxing) unbox(v, target) else if (v.t.llvm != target.llvm) Val("undef", target) else Val(v.v, target, v.owned)
}

/** Smart casts implied by [cond] being true (positive) or false: local name -> narrowed type. */
internal fun NativeBackend.smartCasts(cond: E, positive: Boolean): List<Pair<String, TypeRef>> = when {
    cond is IsE && isProperty(cond.e) -> if (cond.neg == positive || cond.type.args.any { it.name == "*" } || cond.type.name == "Any") emptyList()
        else stablePath(cond.e)?.let { p -> listOf(p to inferTypeArgs(cond.type, probeType(cond.e))) }.orEmpty()
    // `x is D<*>` with `x: B<Int>`: a `D<Int>`.
    cond is IsE && cond.e is NameE && cond.neg != positive && cond.type.args.any { it.name == "*" } -> {
        val from = lookup(cond.e.n)?.t ?: owner?.takeIf { cond.e.n == "this" }?.let { Ty.Cls(it.name) }
        // A check against a supertype would only hide members.
        listOfNotNull((starArgs(cond.type, from) ?: cond.type.takeIf { from != null && openStar(it) != null })?.takeIf { !statically(from!!, resolve(it)) }?.let { cond.e.n to TypeRef(it.name, it.args, false) })
    }
    cond is IsE && cond.e is NameE && cond.neg != positive && cond.type.args.none { it.name == "*" } && cond.type.name != "Any" -> listOf(cond.e.n to inferTypeArgs(cond.type, lookup(cond.e.n)?.t ?: owner?.takeIf { cond.e.n == "this" }?.let { Ty.Cls(it.name) }))
    // `x != null` narrows a nullable primitive local to its value.
    cond is BinE && ((cond.op == BinOp.NE && positive) || (cond.op == BinOp.EQ && !positive)) && cond.l is NameE && cond.r is NullL -> listOf(cond.l.n to TypeRef("\$nn", emptyList(), false))
    cond is BinE && cond.op == (if (positive) BinOp.AND else BinOp.OR) -> smartCasts(cond.l, positive).let { first ->
        // `e is C && e.p is D`: the second one is about a property of the class of the first.
        if (first.isEmpty()) smartCasts(cond.r, positive) else {
            scopes.add(Scope())
            try { first + probe { applyCasts(first); smartCasts(cond.r, positive) }.orEmpty() } finally { scopes.removeAt(scopes.size - 1) }
        }
    }
    cond is UnE && cond.op == UnOp.NOT -> smartCasts(cond.e, !positive)
    cond is CallE -> contractCasts(cond, if (positive) Returned.TRUE else Returned.FALSE)
    cond is BinE && (cond.op == BinOp.NE || cond.op == BinOp.EQ) && cond.l is CallE && cond.r is NullL ->
        contractCasts(cond.l, if ((cond.op == BinOp.NE) == positive) Returned.NOT_NULL else Returned.NULL)
    else -> emptyList()
}

/** Is [e] the property of an object, also of `this`, and not a local or global variable? */
private fun NativeBackend.isProperty(e: E): Boolean = e is MemberE && !e.safe || e is NameE && e.n != "this" && e.n != "\$self" && lookup(e.n) == null

/**
 * The key of a smart cast of [e]: a chain of `val`s without getters that starts at a local `val` or `this`, whose value
 * cannot change; null for another expression. It names the slot of the local, so another variable of its name differs.
 */
internal fun NativeBackend.stablePath(e: E): String? {
    fun field(recv: String?, t: Ty?, n: String): String? {
        val c = clsOf(t) ?: return null
        return if (recv != null && plainField(c, n) && (c.ancestors + c.name).none { fieldIsVar(Ty.Cls(it), n) }) "$recv.$n" else null
    }
    return when (e) {
        is NameE -> {
            val l = lookup(e.n); val o = owner
            if (l != null) (if (l.isVar) null else ".${l.slot}")
            else if (o != null && (e.n == "this" || e.n == "\$self")) ".%this"
            else if (extRecvHas(e.n, false)) null
            else if (o != null && o.index(e.n) >= 0) field(".%this", Ty.Cls(o.name), e.n)
            else lookup("this")?.let { field(".${it.slot}", it.t, e.n) }
        }
        is MemberE -> if (e.safe) null else stablePath(e.recv)?.let { field(it, probeType(e.recv), e.n) }
        else -> null
    }
}

/** The value [v] of the property [e] named [n] as the type that the smart casts around it give. */
internal fun NativeBackend.narrowed(e: E, n: String, v: Val): Val {
    if (scopes.none { s -> s.paths.keys.any { it.endsWith(".$n") } }) return v
    val path = stablePath(e) ?: return v
    val to = scopes.asReversed().firstNotNullOfOrNull { it.paths[path] } ?: return v
    if (to.name == "\$nn") return if (v.t is Ty.NBox) unbox(v, v.t.inner) else v
    val t = resolveOrNull(to) ?: return v
    return when {
        v.t is Ty.NBox -> if (!to.nullable && t == v.t.inner) unbox(v, t) else v
        isAny(v.t) && to.nullable && canBox(t) -> Val(v.v, Ty.NBox(t), v.owned)
        isAny(v.t) && to.nullable && anyBoxName(t) != null -> unboxOrNull(v, t)
        isAny(v.t) && anyBoxName(t) != null -> unbox(v, t)
        // Only a subtype: as an interface that its class does not implement, the value would lose the members of the class.
        (t is Ty.Cls || t is Ty.Iface) && (isAny(v.t) || t != v.t && statically(t, v.t) || t is Ty.Iface && v.t is Ty.Iface && ifaceDecls[t.name]?.supers?.contains(v.t.name) == true) -> Val(v.v, t, v.owned)
        else -> v
    }
}

internal fun NativeBackend.nullableAlias(e: E) = e is NameE && lookup(e.n)?.slot?.let { it in nullableAliases } == true

/** The value of type [t] in the box [v], or null if there is no box. */
private fun NativeBackend.unboxOrNull(v: Val, t: Ty): Val {
    val from = cur; val some = label("unbox.some"); val end = label("unbox.end")
    condBr(emitT("icmp eq ptr ${v.v}, null"), end, some)
    startBlock(some)
    val x = unbox(v, t)
    val someEnd = cur
    br(end); startBlock(end)
    return Val(emitT("phi ${t.llvm} [ null, %$from ], [ ${x.v}, %$someEnd ]"), t, x.owned)
}

/** Declares borrowed narrowed aliases of the [casts] locals in the current scope (skipping reassigned vars). */
internal fun NativeBackend.applyCasts(casts: List<Pair<String, TypeRef>>) {
    for ((n, tr) in casts) {
        if (n.startsWith(".")) { scopes.last().paths += n to tr; continue }
        // `this` of a method is not a local: one with its value takes the narrowed type.
        if (n == "this" && lookup(n) == null && owner != null) {
            val t = resolveOrNull(tr)
            if (t is Ty.Cls || t is Ty.Iface) if (t != Ty.Cls(owner!!.name)) emit("store ptr %this, ptr ${declare(n, t, false, false).slot}")
            continue
        }
        val l = lookup(n) ?: continue
        if (l.isVar || l.t.llvm != "ptr") continue
        // `a is Float` on a `Float?` local: the unboxed value.
        if (l.t is Ty.NBox && !tr.nullable && resolveOrNull(tr) == l.t.inner) {
            val x = unbox(Val(emitT("load ptr, ptr ${l.slot}"), l.t), l.t.inner)
            val nl = declare(n, l.t.inner, false, false)
            emit("store ${x.t.llvm} ${x.v}, ptr ${nl.slot}")
            continue
        }
        if (tr.name == "\$nn") {
            if (l.t is Ty.NBox) {
                val x = unbox(Val(emitT("load ptr, ptr ${l.slot}"), l.t), l.t.inner)
                val nl = declare(n, l.t.inner, false, false)
                emit("store ${x.t.llvm} ${x.v}, ptr ${nl.slot}")
            }
            continue
        }
        val t = resolveOrNull(tr) ?: continue
        // `x is Int?`: still possibly null, so the alias is a nullable primitive (same box pointer).
        if (isAny(l.t) && tr.nullable && canBox(t)) { scopes.last().vars[n] = Local(l.slot, Ty.NBox(t), false); continue }
        if (isAny(l.t) && anyBoxName(t) != null) {
            // Smart cast of an Any to a primitive or String: a borrowed unboxed alias.
            val boxed = Val(emitT("load ptr, ptr ${l.slot}"), l.t)
            val x = if (tr.nullable) unboxOrNull(boxed, t) else unbox(boxed, t)
            val nl = declare(n, t, false, false)
            emit("store ${t.llvm} ${x.v}, ptr ${nl.slot}")
            if (tr.nullable) nullableAliases.add(nl.slot)
            continue
        }
        if (t == l.t || !(t is Ty.Cls || t is Ty.Iface)) continue
        scopes.last().vars[n] = Local(l.slot, t, false)
    }
}

internal val ENUM_FUNS = setOf("enumValues", "enumEntries", "enumValueOf")

/** `enumValues<T>()`, `enumEntries<T>()` and `enumValueOf<T>(name)`: `T` is concrete here, also a reified one. */
internal fun NativeBackend.genEnumFun(n: String, e: CallE): Val {
    val t = resolve(e.typeArgs.single())
    val name = (t as? Ty.Cls)?.name?.takeIf { classDecls[it]?.enumEntries != null } ?: fail("$n needs an enum class, found $t")
    val all = NameE("$name\$values", line = line)
    if (n != "enumValueOf") return genExpr(all)
    return genNamedCall("kxEnumValueOf", CallE(NameE("kxEnumValueOf", line = line), emptyList(),
        listOf(all, e.args.singleOrNull() ?: fail("enumValueOf needs one argument"), strL(name).also { it.line = line }), null, line = line))
}

/** Simple name of a value's static type when that is also its runtime class (primitives, strings, final classes). */
internal fun NativeBackend.runtimeClassName(t: Ty): String? = when (t) {
    Ty.I32 -> "Int"; Ty.I64 -> "Long"; Ty.F64 -> "Double"; Ty.F32 -> "Float"; Ty.I1 -> "Boolean"; Ty.Char -> "Char"; Ty.I8 -> "Byte"
    Ty.U32 -> "UInt"; Ty.U64 -> "ULong"; Ty.Str -> "String"
    is Ty.Cls -> t.name.takeIf { n -> '$' !in n && classes.values.none { n in it.ancestors } && (n in classDecls || n in PRELUDE_EXCEPTIONS) }
    else -> null
}

/** Simple and qualified name of the program's class [n] (a generic instance has its class's); null for one without a name. */
private fun NativeBackend.classNames(n: String): Pair<String, String>? {
    val base = instOrigin[n]?.first ?: n
    if (base !in classDecls && base !in genericClasses && base !in PRELUDE_EXCEPTIONS && base !in NestedClasses.outer.values) return null
    val outer = NestedClasses.outer[base]
    val simple = writtenName(if (outer == null) base else base.removePrefix("$outer$"))
    if ('$' in simple) return null
    return simple to (if (outer == null) simple else (classNames(outer) ?: return null).second + "." + simple)
}

/**
 * `T::class` / `e::class`: a `KClass(simpleName, qualifiedName)`. A type name is resolved statically (type parameters
 * are concrete after monomorphization); for an expression the runtime class is its static type or, for an interface or
 * a class with subclasses, found with `is` checks. User classes have no package: their qualified name is the simple name.
 */
internal fun NativeBackend.classLiteral(x: E): Val {
    val tn = (x as? NameE)?.n?.takeIf { lookup(it) == null && it != "this" && owner?.let { o -> o.index(it) >= 0 } != true }
    val n: String = if (tn != null && tn in STD_KCLASS && tn !in classDecls) tn else if (tn != null) {
        val t = try { resolve(TypeRef(tn, emptyList(), false)) } catch (er: Exception) { fail("class literal of unknown type $tn is not supported") }
        if (tn in STD_KCLASS) tn else runtimeClassName(t) ?: (t as? Ty.Cls)?.name ?: (t as? Ty.Iface)?.name ?: fail("class literal of $t is not supported")
    } else {
        val v = genExpr(x)
        if (runtimeClassName(v.t) == null && (v.t is Ty.Cls || v.t is Ty.Iface) && fnSig(v.t) == null) return classOfValue(v)
        releaseIfOwned(v)
        runtimeClassName(v.t) ?: fail("class literal of a ${v.t} value is not supported (runtime class unknown)")
    }
    if (n !in STD_KCLASS && n !in classDecls) fail("class literal of $n is not supported")
    val names = classNames(n)
    val q = STD_KCLASS[n] ?: names?.second ?: n
    fun str(s: String) = strL(s).also { it.line = line }
    return genExpr(CallE(NameE("KClass", line = line), emptyList(), listOf(str(names?.first ?: n), str(q)), null, line = line))
}

/** Name of the exception class [n] as the JVM prints it. */
internal fun NativeBackend.exceptionName(n: String): String = when {
    n in compilationContext.libClasses || n in PRELUDE_EXCEPTIONS -> EXCEPTIONS[n] ?: (if (n == "Throwable") "java.lang.$n" else "kotlin.$n")
    else -> classNames(n)?.second?.replace('.', '$') ?: n
}

/** Name of the class of the exception [x], found with `is` checks; subclasses are checked first. */
internal fun NativeBackend.exceptionName(x: E): Val {
    val all = instanceClasses("Throwable", false).filter { it in classes && it != "Throwable" }.sortedByDescending { classes.getValue(it).ancestors.size }
    fun name(n: String) = Block(listOf(ExprS(strL(exceptionName(n)).also { it.line = line }, line = line)))
    return genExpr(WhenE(null, all.map { c -> WhenBranch(listOf(IsE(x, TypeRef(c, emptyList(), false), false, line = line)), name(c)) } + WhenBranch(null, name("Throwable")), line = line))
}

/** The `KClass` of [v], whose static type may be a supertype of its class: subclasses are checked first. */
private fun NativeBackend.classOfValue(v: Val): Val {
    val all = instanceClasses((v.t as? Ty.Cls)?.name ?: (v.t as Ty.Iface).name, false).filter { it in classes }.sortedByDescending { classes.getValue(it).ancestors.size }
    if (all.isEmpty()) fail("class literal of a ${v.t} value is not supported (no class implements it)")
    fun str(s: String) = strL(s).also { it.line = line }
    return withTemps(listOf(v)) { (x) ->
        val branches = all.mapIndexed { i, c ->
            val (simple, qualified) = classNames(c) ?: fail("class literal of a ${v.t} value is not supported (it can be of the unnamed class $c)")
            val k = CallE(NameE("KClass", line = line), emptyList(), listOf(str(simple), str(qualified)), null, line = line)
            WhenBranch(if (i == all.lastIndex) null else listOf(IsE(x, TypeRef(c, emptyList(), false), false, line = line)), Block(listOf(ExprS(k, line = line))))
        }
        genExpr(WhenE(null, branches, line = line))
    }
}
