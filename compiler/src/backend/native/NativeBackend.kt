package zkotlin

/** Kotlin `shl` / `shr` / `ushr` keep only the low bits of the count: 5 for 32-bit, 6 for 64-bit. */
internal const val INT_SHIFT_MASK = 31
internal const val LONG_SHIFT_MASK = 63

/** Generates LLVM IR for a whole program. */
class NativeBackend internal constructor(internal val prog: Program, internal val genericClasses: Map<String, ClassD> = emptyMap(),
                                         /** Instance class name -> (generic class, type arguments), for inference against `Box<T>` parameters. */
                                         internal val instOrigin: Map<String, Pair<String, List<TypeRef>>> = emptyMap(),
                                         internal val genericIfaces: Map<String, InterfaceD> = emptyMap(),
                                         /** What the earlier passes over this program have settled; [skipSettled]: this pass only collects. */
                                         internal val settled: SettledFunctions? = null, internal val skipSettled: Boolean = false) {
    internal val globals = StringBuilder()
    internal val funcs = StringBuilder()
    internal val strMap = HashMap<String, String>()
    internal val classes = HashMap<String, ClassInfo>()
    internal val sigs = HashMap<String, FunSig>()
    internal val ifaces = HashMap<String, IfaceInfo>()
    internal val methodSigs = HashMap<String, FunSig>() // "Class.method"
    internal val slots = ArrayList<String>()             // interface method name -> vtable slot (index + VT_HEADER)
    internal var owner: ClassInfo? = null
    /** Generic functions by name; each call site instantiates (monomorphizes) one copy per type-argument list. */
    internal val genericFuns = HashMap<String, FunD>()
    /** Instance symbol -> (declaration, bindings, signature); `pending` are instances not generated yet. */
    internal val instances = HashMap<String, Triple<FunD, Map<String, Ty>, FunSig>>()
    internal val pending = ArrayList<String>()
    /** Receiver class of generic method instances (absent for top-level generic functions). */
    internal val instCls = HashMap<String, ClassInfo>()
    /** The instances that the function being generated asked for, in order ([SettledFunctions]). */
    internal val requested = ArrayList<SettledFunctions.Request>()
    /** The function being generated used something that is [missing]. */
    internal var touchedMissing = false
    /** This pass left out a settled function, so its IR is incomplete. */
    internal var skippedSettled = false
    /** Type-parameter bindings of the generic instance being generated. */
    internal var tenv: Map<String, Ty> = emptyMap()

    // per-function state
    internal var allocas = StringBuilder()
    internal var body = StringBuilder()
    internal var tmpN = 0
    internal var lblN = 0
    internal var cur = "entry"
    internal var term = false
    internal val scopes = ArrayList<Scope>()
    internal var retTy: Ty = Ty.Unit
    /** The function being generated is a coroutine (suspend fun or suspend lambda): it may suspend and await. */
    internal var inCoroutine = false
    /** The lambda whose body is being probed for its type, see [requireCoroutine]. */
    internal var probedLambda: Block? = null
    internal var line = 0
    /** True while a prelude or `Any` function is being lowered, so closures it creates stay unmapped. */
    internal var compilingLibrary = false
    /** Debug-info state: see NativeDebug.kt. */
    internal var dbgStarted = false
    internal var dbgNextId = 0
    internal var dbgSub: Int? = null
    internal val dbgLocs = HashMap<Pair<Int, Int>, Int>()
    internal val dbgDecls = StringBuilder()

    internal fun fail(msg: String): Nothing = throw CompileError("line $line: $msg")
    internal fun tmp() = "%t${tmpN++}"
    internal fun label(p: String) = "$p${lblN++}"
    internal fun emit(s: String) {
        if (term) startBlock(label("dead"))
        body.append("  ").append(withDbg(s)).append('\n')
    }
    internal fun emitT(s: String): String { val t = tmp(); emit("$t = $s"); return t }
    /** Calls a [LIBC_SIGS] function: `size_t` / `long` arguments are i64 values, such results come back as i64. */
    internal fun libcCall(name: String, args: List<String>): String {
        val (ret, ps) = LIBC_SIGS.getValue(name)
        val a = ps.mapIndexed { i, p ->
            val t = llvmTarget.cType(p)
            "$t ${if (t != p && t != "i64") emitT("trunc i64 ${args[i]} to $t") else args[i]}"
        }
        val rt = llvmTarget.cType(ret)
        val r = emitT("call $rt @$name(${a.joinToString(", ")})")
        return if (rt != ret && rt != "i64") emitT("${if (ret == "size") "zext" else "sext"} $rt $r to i64") else r
    }
    internal fun startBlock(l: String) {
        if (!term) body.append("  ").append(withDbg("br label %$l")).append("\n")
        body.append("$l:\n"); cur = l; term = false
    }
    internal fun br(l: String) { emit("br label %$l"); term = true }
    internal fun condBr(c: String, a: String, b: String) { emit("br i1 $c, label %$a, label %$b"); term = true }

    /**
     * The byte of a string at [p] as a Char. A byte above 127 is a part of a character and becomes 0xDC00 + byte, a lone surrogate that the
     * runtime writes back as that byte: text that is taken apart into chars and put together again stays the same.
     */
    internal fun strChar(p: String): String = byteChar(emitT("sext i8 ${emitT("load i8, ptr $p")} to i32"))

    /** [strChar] of a byte that is already loaded and sign extended. */
    private fun byteChar(b: String): String = emitT("and i32 $b, 56575")

    /** `c.code`: the byte itself for a byte of a character ([strChar]). A constant stands for the character that is written. */
    internal fun charCode(c: Val): Val {
        if (c.v.toIntOrNull() != null) return Val(c.v, Ty.I32)
        val byte = emitT("sub i32 ${c.v}, 56320")
        val high = emitT("icmp ult i32 ${emitT("sub i32 $byte, 128")}, 128")
        return Val(emitT("select i1 $high, i32 $byte, i32 ${c.v}"), Ty.I32)
    }

    internal fun cstr(s: String): String = strMap.getOrPut(s) {
        val name = "@.s${strMap.size}"
        val bytes = literalBytes(s)
        val enc = StringBuilder()
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 32..126 && c != '"'.code && c != '\\'.code) enc.append(c.toChar())
            else enc.append('\\').append(c.toString(16).uppercase().padStart(2, '0'))
        }
        // Immortal string object (writable: retain/release touch the count): { refcount = 2^62, never reaches 0; chars }.
        globals.append("$name = private global { i64, [${bytes.size + 1} x i8] } { i64 4611686018427387904, [${bytes.size + 1} x i8] c\"$enc\\00\" }, align 8\n")
        "getelementptr inbounds ({ i64, [${bytes.size + 1} x i8] }, ptr $name, i32 0, i32 1)"
    }

    // ---------------------------------------------------------------- types

    /** [resolve] outside generic-instance bindings (types of non-generic declarations). */
    internal fun resolveGlobal(t: TypeRef): Ty {
        val st = tenv; val sl = instLine; tenv = emptyMap(); instLine = -1
        try { return resolve(t) } finally { tenv = st; instLine = sl }
    }

    internal fun resolve(t: TypeRef): Ty {
        if (t.name.endsWith("?")) return resolve(TypeRef(t.name.dropLast(1), t.args, true))
        // Outside return positions a Unit type holds a value (`fun f(u: Unit)`, `Result<Unit>.value`).
        val r = resolve0(t).let { if ((it == Ty.Unit || it == Ty.UnitV) && !retPos) Ty.UnitV else if (it == Ty.UnitV) Ty.Unit else it }
        // A nullable Unit uses the same pointer representation as a safe call returning Unit.
        if (t.nullable && (r == Ty.Unit || r == Ty.UnitV)) return Ty.NBox(Ty.UnitV)
        // Inside generic instances `T?` stays `T` (substituted nullability is not tracked); AnyBox must exist.
        // A nullable type parameter bound to a primitive (`T?`, T = Int) is a boxed nullable primitive.
        if (t.nullable && t.args.isEmpty() && t.name in tenv && r !is Ty.NBox && r != Ty.Str && boxName(r) != null && "AnyBox${boxName(r)}" in classDecls) return Ty.NBox(r)
        if (!t.nullable || t.name in tenv || boxName(r)?.let { "AnyBox$it" in classDecls } != true) return r
        return if (r != Ty.Str && boxName(r) != null) Ty.NBox(r) else r
    }

    /** Resolving a return type: a type parameter bound to Unit stays Unit (elsewhere it is the `Unit$V` value, I1). */
    internal var retPos = false
    internal fun resolveData(t: TypeRef): Ty { val sv = retPos; retPos = false; try { return resolve(t) } finally { retPos = sv } }
    internal fun resolveRet(t: TypeRef): Ty { val sv = retPos; retPos = true; try { return resolve(t) } finally { retPos = sv } }
    internal fun resolve0(t: TypeRef): Ty = tenv[t.name]?.also { if (t.args.isNotEmpty()) fail("type parameter ${t.name} takes no type arguments") }
        ?: when (t.name) {
        "Int" -> Ty.I32
        "Long" -> Ty.I64
        "UInt" -> Ty.U32
        "ULong" -> Ty.U64
        "Byte" -> Ty.I8
        "UByte", "UShort" -> Ty.U32 // like Short: UInt-backed, toUByte()/toUShort() truncate
        "Short" -> Ty.I32 // Short values live in Int (Kotlin widens Short arithmetic to Int; toShort() truncates)
        "Boolean" -> Ty.I1
        "Double" -> Ty.F64
        "Float" -> Ty.F32
        "Unit" -> Ty.Unit
        "Nothing" -> if (t.nullable) Ty.RawPtr else Ty.Nothing
        "String" -> Ty.Str
        "Number" -> if ("Any" in ifaces && "Number" !in classes) Ty.Iface("Any") else fail("unknown type Number")
        "Char" -> Ty.Char
        "ByteArray" -> Ty.Arr(Ty.I8)
        "IntArray" -> Ty.Arr(Ty.I32)
        "LongArray" -> Ty.Arr(Ty.I64)
        "DoubleArray" -> Ty.Arr(Ty.F64)
        "FloatArray" -> Ty.Arr(Ty.F32)
        "BooleanArray" -> Ty.Arr(Ty.I1)
        "CharArray" -> Ty.Arr(Ty.Char)
        "UIntArray" -> Ty.Arr(Ty.U32)
        "ULongArray" -> Ty.Arr(Ty.U64)
        // Short / UByte / UShort live in Int / UInt (see below), so their arrays are IntArray / UIntArray.
        "ShortArray" -> Ty.Arr(Ty.I32)
        "UByteArray", "UShortArray" -> Ty.Arr(Ty.U32)
        "StringBuilder" -> Ty.SB
        // Properties passed to delegates know their name only, so the type arguments do not matter.
        "KProperty", "KProperty0", "KProperty1", "KMutableProperty", "KMutableProperty0", "KMutableProperty1" -> if ("KProperty" in classes) Ty.Cls("KProperty") else fail("unknown type $t")
        "ArcWeak" -> if (arcMode) Ty.Weak else fail("WeakReference and StableRef need --memory=arc")
        "HashMap", "LinkedHashMap", "MutableMap", "Map" -> mapTy(resolve(t.args[0]), resolve(t.args[1]))
        "ArrayList", "MutableList", "List" -> Ty.ListTy(resolve(t.args.single()).also { if (it == Ty.Unit) fail("lists of Unit are not supported") })
        // A collection of unknown kind is a list: a set given for it is a compile error.
        "Collection", "MutableCollection" -> if (t.name in genericIfaces || t.name in genericClasses) instanceTy(t.name, t.args) else Ty.ListTy(resolve(t.args.single()))
        "\$Fn" -> fnTy(t.args.dropLast(1).map { resolveData(it) }, resolveRet(t.args.last()))
        "\$FnR" -> fnTy(t.args.dropLast(1).map { resolveData(it) }, resolveRet(t.args.last()), receiver = true)
        "\$FnS" -> fnTy(t.args.dropLast(1).map { resolveData(it) }, resolveRet(t.args.last()), susp = true)
        "\$FnRS" -> fnTy(t.args.dropLast(1).map { resolveData(it) }, resolveRet(t.args.last()), receiver = true, susp = true)
        "Array" -> if (t.args.singleOrNull()?.name == "String" && mainParams) Ty.Args else Ty.ListTy(resolve(t.args.single()))
        // `Set<T>` / `MutableSet<T>` / `LinkedHashSet<T>`: the prelude's `HashSet<T>`.
        "Set", "MutableSet", "LinkedHashSet" -> if ("HashSet" in genericClasses && t.args.size == 1) instanceTy("HashSet", t.args) else fail("unknown type $t")
        else -> if (t.name in genericClasses || t.name in genericIfaces) instanceTy(t.name, t.args) else if (t.name in classes) Ty.Cls(t.name) else if (t.name in ifaces) Ty.Iface(t.name) else if (t.name.startsWith("CPointer")) Ty.RawPtr else fail("unknown type $t")
    }

    /** `Array<String>` is the program arguments only in main's parameter list; elsewhere `Array<T>` is a list. */
    internal var mainParams = false

    internal fun mapTy(k: Ty, v: Ty): Ty {
        if ((!(k.isInt || k == Ty.Char || k == Ty.Str) || v is Ty.NBox) && k != Ty.Unit && k != Ty.RawPtr && v != Ty.Unit && v != Ty.RawPtr && OBJ_MAP in genericClasses) {
            if ("Any" !in ifaces) throw NeedAny() // `get` returns `V?`
            return instanceTy(OBJ_MAP, listOf(tyRef(k), tyRef(v)))
        }
        if (!(k.isInt || k == Ty.Char || k == Ty.Str)) fail("HashMap keys of type $k are not supported")
        if (v == Ty.Unit || v is Ty.NBox || v == Ty.RawPtr || (v.llvm == "ptr" && releaseFn(v) == null)) fail("HashMap values of type $v are not supported")
        return Ty.MapTy(k, v)
    }

    /** The key and value types of a map: the runtime's map or the library's [OBJ_MAP]. */
    internal fun mapArgs(t: Ty?): Pair<Ty, Ty>? = when {
        t is Ty.MapTy -> t.k to t.v
        t is Ty.Cls && instOrigin[t.name]?.first == OBJ_MAP -> {
            val saved = tenv; tenv = emptyMap()
            try { instOrigin.getValue(t.name).second.map { resolve(it) }.let { it[0] to it[1] } } finally { tenv = saved }
        }
        else -> null
    }

    internal fun isAny(t: Ty) = t is Ty.Iface && t.name == "Any"

    internal val ANY_MEMBERS = setOf("equals", "hashCode", "toString")
    private val overriddenBelowMemo = HashMap<Pair<String, String>, Boolean>()

    /**
     * Does a value of the interface or class type [t] need its dynamic type for the `Any` member [n]: [t] itself does
     * not declare it, but a class below it does (data classes, value classes, overrides)? Needs the `Any` support.
     */
    internal fun overriddenBelow(t: Ty, n: String): Boolean {
        val tn = when (t) { is Ty.Iface -> t.name; is Ty.Cls -> t.name; else -> return false }
        if ("Any" !in ifaces || tn == "Any" || tn.startsWith("\$Fn") || tn.startsWith("AnyBox")) return false
        return overriddenBelowMemo.getOrPut(tn to n) {
            fun has(c: ClassInfo) = c.methods.containsKey(n) || (n == "equals" && "\$equals" in c.methods) || classDecls[c.name]?.isValue == true
            if (t is Ty.Cls) { if (classDecls[tn]?.enumEntries != null || has(classes.getValue(tn))) return@getOrPut false }
            else if (n != "equals" && ifaces[tn]?.methods?.containsKey(n) == true) return@getOrPut false
            classes.values.any { c -> c.name != tn && has(c) &&
                (tn in c.ancestors || (listOf(c.name) + c.ancestors).any { a -> classes[a]?.supers?.contains(tn) == true }) }
        }
    }
    internal fun boxName(t: Ty): String? = when (t) {
        Ty.I32 -> "Int"; Ty.I64 -> "Long"; Ty.F64 -> "Double"; Ty.F32 -> "Float"; Ty.I1 -> "Boolean"; Ty.Char -> "Char"; Ty.Str -> "String"
        Ty.U32 -> "UInt"; Ty.U64 -> "ULong"; Ty.I8 -> "Byte"
        else -> null
    }

    /** Name of the `AnyBox*` class holding [t] as `Any`: primitives and strings ([boxName]), arrays and lists. */
    internal fun anyBoxName(t: Ty): String? = when (t) {
        is Ty.Arr -> t.toString()
        is Ty.ListTy -> when (val el = t.elem) { is Ty.Cls, is Ty.Iface -> "List"; Ty.Str -> "ListString"; else -> boxName(el)?.let { "List$it" } ?: boxOf(t) }
        is Ty.MapTy -> boxOf(t)
        else -> boxName(t)
    }

    /** The instance of the generic box `AnyBoxOf<T>` for [t] (without the prefix `AnyBox`). */
    private fun boxOf(t: Ty): String? {
        if ("AnyBoxOf" !in genericClasses) return null
        val ref = listOf(tyRef(t))
        instanceTy("AnyBoxOf", ref)
        return mangle("AnyBoxOf", ref).removePrefix("AnyBox")
    }

    /** A value viewed as `Any`: objects as is, primitives and strings boxed into `AnyBox<T>` (owned). */
    internal fun toAny(v: Val, t: Ty): Val {
        // Kotlin compares callable references structurally; ours are distinct closures, so refuse them as Any.
        if (v.v in refVals) fail("callable references as Any are not supported")
        if (v.v == "null" || v.t is Ty.Cls || v.t is Ty.Iface || v.t is Ty.NBox) return Val(v.v, t, v.owned)
        val n = anyBoxName(v.t) ?: fail("${v.t} cannot be used as Any")
        // The list box holds `ArrayList<Any>`: the element type is erased (the list's own release function stays with it).
        val v = if (n == "List") Val(v.v, Ty.ListTy(Ty.Iface("Any")), v.owned) else v
        // Whether a string or a list can be null is not known here: null stays null instead of being put in a box.
        if (v.t.llvm == "ptr" && !v.v.startsWith("getelementptr")) return withTemps(listOf(v)) { (x) ->
            val from = cur; val some = label("any.some"); val end = label("any.end")
            condBr(emitT("icmp eq ptr ${genExpr(x).v}, null"), end, some)
            startBlock(some)
            val b = consume(genAnyBox(n, v.t, x))
            val someEnd = cur
            br(end); startBlock(end)
            Val(emitT("phi ptr [ null, %$from ], [ ${b.v}, %$someEnd ]"), t, true)
        }
        return Val(withTemps(listOf(v)) { (x) -> genAnyBox(n, v.t, x) }.v, t, true)
    }

    /** `AnyBox<n>(x)` for [x] of type [t]. */
    private fun genAnyBox(n: String, t: Ty, x: E): Val =
        if (n.startsWith("Of$")) genExpr(CallE(NameE("AnyBoxOf", line = line), listOf(tyRef(t)), listOf(x), null, line = line))
        else genNamedCall("AnyBox$n", CallE(NameE("AnyBox$n", line = line), emptyList(), listOf(x), null, line = line))

    /** The primitive or string inside an `AnyBox` (borrowed unless [v] is owned, then the box is released). */
    internal fun unbox(v: Val, target: Ty): Val {
        if (target == Ty.UnitV) return Val("false", Ty.UnitV)  // the Unit? sentinel
        val ci = classes["AnyBox${anyBoxName(target)}"] ?: return Val("undef", target)  // requested for the next pass
        val x = Val(emitT("load ${target.llvm}, ptr ${emitT("getelementptr ${ci.llType}, ptr ${v.v}, i32 0, i32 2")}"), target)
        if (!v.owned) return x
        if (target.isRef) retain(x.v, target)
        if (compilationContext.clrObjects) release(Val(v.v, Ty.Iface("Any"), false))
        else emit("call void @rt_release_dyn(ptr ${v.v})")
        return Val(x.v, target, target.isRef)
    }

    internal fun anyCall(fn: String, vs: List<Val>): Val =
        withTemps(vs) { xs -> genNamedCall(fn, CallE(NameE(fn, line = line), emptyList(), xs, null, line = line)) }

    /** May a method with the signature [sub] override [sup]? The result may be a subtype (references are passed alike) or `Nothing`: no result. */
    private fun mayOverride(sub: FunSig, sup: FunSig): Boolean = sub.params == sup.params && (sub.ret == Ty.Nothing || elemUpcast(sub.ret, sup.ret) || boxesResult(sup.ret, sub.ret))

    /** Is a result [t] boxed where [sup] is expected (`Int` for `Int?` and for `Any`)? Such an override needs a bridge. */
    private fun boxesResult(sup: Ty, t: Ty): Boolean = t != Ty.Unit && t != Ty.Nothing && (isAny(sup) || sup is Ty.NBox && sup.inner == t)

    internal fun coerce(v: Val, t: Ty): Val {
        if (v.t == t) return v
        if (isFnTwin(v.t, t)) return Val(v.v, t, v.owned)
        if (isSuspendConversion(v.t, t)) return suspendConvert(v, t as Ty.Iface)
        samConvert(v, t)?.let { return it }
        // Unreachable value (after `throw`): keep the slot well-typed.
        if (v.t == Ty.Nothing) return if (t.llvm == "void") v else Val("undef", t)
        // A Unit value stored as a type argument's `Unit$V` placeholder.
        if (v.t == Ty.Unit && t == Ty.UnitV) return Val("false", Ty.UnitV)
        if (t == Ty.UnitV && v.v == "null") return Val("false", Ty.UnitV)  // `T?` = Unit? holds no null
        if (v.t == Ty.UnitV && t == Ty.Unit) return Val("", Ty.Unit)
        if (v.t == Ty.NBox(Ty.UnitV) && (t == Ty.Unit || t == Ty.UnitV)) return if (t == Ty.Unit) Val("", Ty.Unit) else Val("false", Ty.UnitV)
        if (isAny(t)) return toAny(v, t)
        // Read-only collections are covariant: `List<Circle>` is a `List<Shape>`.
        if (v.t is Ty.ListTy && t is Ty.ListTy && elemUpcast(v.t.elem, t.elem)) return Val(v.v, t, v.owned)
        if (v.t is Ty.MapTy && t is Ty.MapTy && v.t.k == t.k && elemUpcast(v.t.v, t.v)) return Val(v.v, t, v.owned)
        toIterable(v, t)?.let { return it }
        // The keys and entries of a map are lists here: a set gets a copy of them.
        if (v.t is Ty.ListTy && instOrigin[(t as? Ty.Cls)?.name]?.first == "HashSet") {
            val s = method(v, "toSet", CallE(NameE("toSet", line = line), emptyList(), emptyList(), null, line = line))
            if (s.t is Ty.Cls) return coerce(s, t)
        }
        if ((t is Ty.ListTy || t is Ty.MapTy) && jsonElements(v.t) != null) return coerce(jsonCollection(v)!!, t)
        // Into code that drops nullability (generic instances): a checked unbox, like `!!`.
        if (v.t is Ty.NBox && t !is Ty.NBox && t.llvm != "ptr" && t != Ty.Unit) return coerce(genNonNull(v), t)
        if (t == Ty.NBox(Ty.UnitV) && (v.t == Ty.Unit || v.t == Ty.UnitV)) return Val("@rt_unit_sentinel", t)
        if (t is Ty.NBox && v.v != "null") {
            if (v.t is Ty.NBox) fail("type mismatch: expected $t, found ${v.t}")
            val p = coerce(v, t.inner)
            return Val(toAny(p, Ty.Iface("Any")).v, t, true)
        }
        if (v.t.isInt && t.isInt) {
            return when {
                t.llvm == v.t.llvm -> Val(v.v, t)
                t.rank > v.t.rank -> Val(emitT("${if (v.t.isUnsigned) "zext" else "sext"} ${v.t.llvm} ${v.v} to ${t.llvm}"), t)
                else -> Val(emitT("trunc ${v.t.llvm} ${v.v} to ${t.llvm}"), t)
            }
        }
        if (v.t.isInt && t.isFp) return Val(emitT("${if (v.t.isUnsigned) "uitofp" else "sitofp"} ${v.t.llvm} ${v.v} to ${t.llvm}"), t)
        if (v.t == Ty.F32 && t == Ty.F64) return Val(emitT("fpext float ${v.v} to double"), t)
        if (v.t == Ty.RawPtr && t == Ty.Str) return Val(emitT("call ptr @rt_str_from_c(ptr ${v.v})"), Ty.Str, true)
        if ((v.t == Ty.RawPtr || v.t == Ty.Str) && (t == Ty.RawPtr || t == Ty.Str)) return Val(v.v, t, v.owned)
        if (v.v == "null" && t.llvm == "ptr") return Val("null", t)
        if (v.t is Ty.Cls && t is Ty.Iface && t.name in classes.getValue(v.t.name).supers) return Val(v.v, t, v.owned)
        // Interface upcast: dispatch goes through global method slots, so the object is reused as is.
        if (v.t is Ty.Iface && t is Ty.Iface && ifaceDecls[v.t.name]?.supers?.contains(t.name) == true) return Val(v.v, t, v.owned)
        if (v.t is Ty.Cls && t is Ty.Cls && t.name in classes.getValue(v.t.name).ancestors) return Val(v.v, t, v.owned)
        // A function value taking supertypes where subtypes are passed (`Buildee.() -> Unit` as `Anon.() -> Unit`) or giving
        // a subtype: `invoke` dispatches by name and objects upcast as is, so the closure is reused.
        val fs = fnSig(v.t); val ts = fnSig(t)
        // `String::length` as `(String) -> Any`: the reference is an object that implements its function type.
        if (fs == null && ts != null && v.t is Ty.Cls) classes.getValue(v.t.name).supers.firstOrNull { fnSig(Ty.Iface(it)) != null }?.let { return coerce(Val(v.v, Ty.Iface(it), v.owned), t) }
        if (fs != null && ts != null && isRecvFn(v.t) == isRecvFn(t) && isSuspFnName((v.t as Ty.Iface).name) == isSuspFnName((t as Ty.Iface).name) &&
            fs.params.size == ts.params.size) {
            if (elemUpcast(fs.ret, ts.ret) && fs.params.indices.all { elemUpcast(ts.params[it], fs.params[it]) }) return Val(v.v, t, v.owned)
            // `() -> Int` as `() -> Any`: the values are stored differently, so another closure converts them.
            fun converts(a: Ty, b: Ty) = elemUpcast(a, b) || b == Ty.NBox(a) || fits(a, b) && a != Ty.Unit
            if (converts(fs.ret, ts.ret) && fs.params.indices.all { converts(ts.params[it], fs.params[it]) }) return convertFunction(v, t, ts)
        }
        fail("type mismatch: expected $t, found ${v.t}")
    }

    /**
     * SAM conversion of a function value that is not a lambda literal (a reference, a variable, a call result): the
     * parser wraps only literals, so the value is wrapped here in the fun interface's `I$Sam` class (Parser.samLower).
     * A null function value stays null (`(() -> Unit)?` to `KRunnable?`).
     */
    internal fun samConvert(v: Val, t: Ty): Val? {
        // Also a value of an interface extending a function type (`fun interface Foo2<P> : suspend (P) -> Unit`).
        val fnLike = fnSig(v.t) != null || (v.t is Ty.Iface && ifaceDecls[v.t.name]?.supers?.let { ss -> t.toString() !in ss && ss.any { it.startsWith("\$Fn") } } == true)
        if (t !is Ty.Iface || fnSig(t) != null || !fnLike) return null
        val (base, args) = instOrigin[t.name] ?: (t.name to emptyList())
        val sam = "$base\$Sam"
        if (sam !in classes && sam !in genericClasses) return null
        if (v.v == "null") return Val("null", t)
        val ref = v.v in refVals
        return withTemps(listOf(v)) { xs ->
            val x = genExpr(xs[0])
            val ln = label("sam.null"); val lw = label("sam.wrap"); val le = label("sam.end")
            condBr(emitT("icmp eq ptr ${x.v}, null"), ln, lw)
            startBlock(ln); br(le)
            startBlock(lw)
            val r = coerce(genExpr(CallE(NameE(sam, line = line), args, listOf(xs[0]), null, line = line)), t)
            val from = cur; br(le)
            startBlock(le)
            Val(emitT("phi ptr [ null, %$ln ], [ ${r.v}, %$from ]"), t, r.owned)
        }.also { if (ref) refVals.add(it.v) }  // a converted reference compares like the reference: refused as Any
    }

    internal fun toSlot(v: Val): String = when (v.t.llvm) {
        "ptr" -> emitT("ptrtoint ptr ${v.v} to i64")
        "i64" -> v.v
        "double" -> emitT("bitcast double ${v.v} to i64")
        "float" -> emitT("zext i32 ${emitT("bitcast float ${v.v} to i32")} to i64")
        "i1" -> emitT("zext i1 ${v.v} to i64")
        "void" -> "0"  // a Unit element
        else -> emitT("sext ${v.t.llvm} ${v.v} to i64")
    }

    internal fun fromSlot(s: String, t: Ty): String = when (t.llvm) {
        "ptr" -> emitT("inttoptr i64 $s to ptr")
        "i64" -> s
        "double" -> emitT("bitcast i64 $s to double")
        "float" -> emitT("bitcast i32 ${emitT("trunc i64 $s to i32")} to float")
        "void" -> ""
        else -> emitT("trunc i64 $s to ${t.llvm}")
    }

    /** TBAA tags: array length, array elements and object fields never alias each other. */
    internal fun tbLen() = ", !tbaa !21"
    internal fun tbElem(t: String) = TB_TYS.indexOf(t).let { if (it < 0) "" else ", !tbaa !${30 + it}" }
    internal fun tbField(t: String) = TB_TYS.indexOf(t).let { if (it < 0) "" else ", !tbaa !${50 + it}" }

    /** Bounds-checked element pointer of a typed array ({ i64 length; elements }). */
    internal fun elemPtr(r: Val, i: Val): String {
        val et = (r.t as Ty.Arr).elem
        val len = emitT("load i64, ptr ${r.v}${tbLen()}")
        val ok = label("idx.ok"); val bad = label("idx.bad")
        emit("br i1 ${emitT("icmp ult i64 ${i.v}, $len")}, label %$ok, label %$bad, !prof !0"); term = true
        startBlock(bad)
        if (excMode) throwOutOfBounds("ArrayIndexOutOfBoundsException", r, i, len)
        else { emit("call void @rt_oob(i64 ${i.v}, i64 $len)"); emit("unreachable"); term = true }
        startBlock(ok)
        return emitT("getelementptr ${et.llvm}, ptr ${emitT("getelementptr i8, ptr ${r.v}, i64 8")}, i64 ${i.v}")
    }

    /** `args[i]` of `main`: `argv[i + 1]` copied into an owned String (`argv[0]` is the program). */
    internal fun indexArgv(i: Val): Val {
        val len32 = emitT("sub i32 ${emitT("load i32, ptr @rt_argc")}, 1")
        val len = emitT("sext i32 $len32 to i64")
        val ok = label("idx.ok"); val bad = label("idx.bad")
        emit("br i1 ${emitT("icmp ult i64 ${i.v}, $len")}, label %$ok, label %$bad, !prof !0"); term = true
        startBlock(bad)
        if (excMode) throwNew("ArrayIndexOutOfBoundsException", sbMsg("Index ", Val(i.v, Ty.I64), " out of bounds for length ", Val(len, Ty.I64)))
        else { emit("call void @rt_oob(i64 ${i.v}, i64 $len)"); emit("unreachable"); term = true }
        startBlock(ok)
        val argv = emitT("load ptr, ptr @rt_argv")
        val slot = emitT("getelementptr ptr, ptr $argv, i64 ${emitT("add i64 ${i.v}, 1")}")
        val cstr = emitT("load ptr, ptr $slot")
        return Val(emitT("call ptr @rt_str_from_c(ptr $cstr)"), Ty.Str, true)
    }

    internal fun mapKey(k: Val, m: Ty.MapTy): String = toSlot(coerce(k, m.k))

    /** The operand of the `!!` being generated: a map lookup there needs no nullable result. */
    internal var nonNullGet: E? = null
    /** The callee of the call being generated as a statement: its result is not used. */
    internal var unusedCall: E? = null

    // ---------------------------------------------------------------- program

    /**
     * Closure classes and generic instances missing in this pass, by name (see [NeedBatch]); generation goes on with
     * placeholders and the pass's IR is discarded when any are, so one pass collects the whole worklist.
     */
    internal val missing = LinkedHashMap<String, Exception>()
    /** A function of this pass failed on a placeholder and was skipped; closure classes are not recorded after that. */
    internal var degraded = false

    /**
     * Once something is missing this pass only collects the worklist (its IR is discarded): a function that fails on
     * a placeholder is skipped, so the remaining functions still report what they need. Every function starts from
     * a reset emitter state ([genFun]), so nothing of the failed one leaks into the next.
     */
    internal inline fun skipWhileCollecting(gen: () -> Unit) {
        try { gen() } catch (e: Exception) { if (missing.isEmpty() || e is NeedBatch) throw e; degraded = true }
    }

    fun generate(): String {
        val ir = try { generatePass() } catch (e: Exception) {
            // With placeholders in play a later error may be an artifact of them: the next pass decides.
            if (missing.isEmpty() || e is NeedBatch) throw e
            throw NeedBatch(missing.values.toList() + listOfNotNull(e.takeIf { it is NeedClass || it is NeedInstance || it is NeedIface || it is NeedVirtual }))
        }
        if (missing.isNotEmpty()) throw NeedBatch(missing.values.toList())
        return ir
    }

    internal fun generatePass(): String {
        arcVtClasses.clear()  // an earlier pass may have generated lambda classes this one does without
        for (c in prog.classes) classes[c.name] = ClassInfo(c.name, emptyList())
        for (i in prog.ifaces) ifaces[i.name] = IfaceInfo(i.name, emptyMap())
        for (i in prog.ifaces) {
            line = i.line
            ifaces[i.name] = IfaceInfo(i.name, i.methods.filter { it.typeParams.isEmpty() }.associate { m -> m.name to FunSig(m.name, m.params.map { resolve(it.type) }, m.ret?.let { resolveRet(it) } ?: Ty.Unit, (m.name == "invoke" && isSuspFnName(i.name)) || m.isSuspend) })
            for (m in i.methods) if (m.typeParams.isEmpty() && m.name !in slots) slots.add(m.name)
        }
        for (c in classOrder) {
            line = c.line
            val bi = c.superClass?.let { s -> if (s !in classDecls) fail("unknown superclass $s"); classes.getValue(s) }
            val supers = classSupers(c)
            for (sup in supers.drop(if (bi != null) 1 else 0)) if (sup !in ifaces) fail("unknown interface $sup")
            val fields = ArrayList(bi?.fields ?: emptyList())
            for (f in c.fields) {
                if (fields.any { it.first == f.name }) fail("property '${f.name}' of ${c.name} hides an inherited property")
                fields.add(f.name to (f.type?.let { resolve(it) } ?: Ty.Unit))
            }
            val methods = HashMap(bi?.methods ?: emptyMap()); val impl = HashMap(bi?.impl ?: emptyMap())
            for (m in c.methods) { methods[m.name] = m; if (m.body != null || m.exprBody != null) impl[m.name] = c.name else impl.remove(m.name) }
            classes[c.name] = ClassInfo(c.name, fields, withIntersections((supers + (bi?.supers ?: emptyList())).distinct()), methods,
                ((if (bi != null) listOf(bi.name) + bi.ancestors else emptyList()) + nothingInstances[c.name].orEmpty()).distinct(), impl)
        }
        classesKnown = true
        for (c in classes.values) for (a in c.ancestors) poly.add(a)
        // Classes with abstract methods dispatch virtually even before a subclass is known (the subclass of a generic
        // instance, e.g. an anonymous object in a generic function, may only be discovered later).
        for (c in classes.values) if (c.methods.keys.any { it !in c.impl && c.methods.getValue(it).typeParams.isEmpty() }) poly.add(c.name)
        for (c in classes.values) if (c.name in poly || c.ancestors.isNotEmpty()) for ((m, d) in c.methods) if (d.typeParams.isEmpty() && m !in slots) slots.add(m)
        for (c in classOrder) {
            for (m in c.methods) {
                line = m.line
                if (m.typeParams.isNotEmpty()) continue
                // The body of an override of a method returning a primitive can only have that type.
                val inherited = c.superClass?.let { methodSigs["$it.${m.name}"]?.ret }?.takeIf { it.isNum || it == Ty.I1 || it == Ty.Char || it == Ty.Str }
                if (m.ret == null && m.exprBody != null && inherited == null) { inferPending.add(m to c); continue }
                val ret = m.ret?.let { resolveRet(it) } ?: inherited?.takeIf { m.exprBody != null } ?: Ty.Unit
                val sig = FunSig(m.name, m.params.map { resolve(it.type) }, ret, m.isSuspend || (m.name == "invoke" && c.name.startsWith("\$LamS")))
                c.superClass?.let { s -> methodSigs["$s.${m.name}"]?.let { if (!mayOverride(sig, it)) fail("override of '${m.name}' in ${c.name} changes its signature") } }
                methodSigs["${c.name}.${m.name}"] = sig
            }
            val ci = classes.getValue(c.name)
            inheritSigs(c.name)
        }
        for (f in prog.funs) {
            line = f.line
            if (f.typeParams.isNotEmpty()) {
                if (f.name in genericFuns || f.name in sigs) fail("overloads are not supported: ${f.name}")
                // Expression-bodied generic functions without a return type: inferred per instance in genGenericCall.
                genericFuns[f.name] = f; continue
            }
            if (f.name in genericFuns) fail("overloads are not supported: ${f.name}")
            if (f.name in sigs || inferPending.any { it.second == null && it.first.name == f.name }) fail("overloads are not supported: ${f.name}")
            if (f.ret == null && f.body == null) { inferPending.add(f to null); continue }
            val ret = f.ret?.let { resolveRet(it) } ?: Ty.Unit
            mainParams = f.name == "main"
            sigs[f.name] = FunSig(f.name, f.params.map { resolve(it.type) }, ret, f.isSuspend)
            mainParams = false
        }
        // Type inference also generates virtual calls and needs the final class ids.
        if (compilationContext.clrObjects) assignClrIds()
        // Explicitly typed top-level properties (incl. enum entries) are visible to class property inference.
        for (g in prog.globals) if (g.type != null && g.name !in globalVars) { line = g.line; globalVars[g.name] = Local("@g.${g.name}", resolve(g.type), g.isVar) }
        for (c in classOrder) {
            // A field initializer may call a method whose return type is not inferred yet (`by d` calling an untyped
            // `provideDelegate`): the class's fields are retried by inferReturnTypes.
            if (c.superClass != null && fieldsPending.keys.any { it.name == c.superClass }) { fieldsPending[c] = CompileError("line ${c.line}: cannot infer the properties of ${c.name}"); continue }
            try { inferClassFields(c) } catch (e: CompileError) { fieldsPending[c] = e }
        }
        probeGlobals()
        inferReturnTypes()
        probeGlobals()
        computeCyclic()
        computeBridges()
        if (compilationContext.clrExceptions) for (c in prog.classes) if (c.name !in ClrExc.ids && "Throwable" in classes.getValue(c.name).ancestors)
            fail("custom exception class ${c.name} is not supported on the dotnet target")
        for (c in classes.values) genClass(c)
        if (compilationContext.clrObjects) genClrReleases()
        for ((k, sup) in bridged + classBridged) genBridge(k.substringBefore('.'), k.substringAfter('.'), sup)
        val main = sigs["main"] ?: throw CompileError("no main function")
        genGlobals()
        for (f in prog.funs) if (f.typeParams.isEmpty()) genUnlessSettled("k.${f.name}", f) { genFun(f, null) }
        if (excMode && compilationContext.clrExceptions) globals.append(ClrExc.DECLS)
        for (c in prog.classes) for (m in c.methods) if ((m.body != null || m.exprBody != null) && m.typeParams.isEmpty()) genUnlessSettled("m.${c.name}.${m.name}", m) { genFun(m, classes.getValue(c.name)) }
        for (c in prog.classes) if ((c.hasCtorBody || c.name in poly) && !clrPreludeException(c.name)) genInit(c, classes.getValue(c.name))
        for (c in prog.classes) if (c.hasCtorBody && !clrPreludeException(c.name)) genCtor(c, classes.getValue(c.name))
        if (compilationContext.clrExceptions) for (c in prog.classes) if (c.name in ClrExc.ids) genClrExceptionCtor(c, classes.getValue(c.name))
        while (pending.isNotEmpty()) {
            val sym = pending.removeAt(pending.size - 1)
            val (f, env, sig) = instances.getValue(sym)
            tenv = env; instLine = f.line; instFun = f
            genUnlessSettled(sym, f) { genFun(f, instCls[sym], sig, sym) }
            tenv = emptyMap(); instLine = -1; instFun = null
        }
        if (excMode) genUncaught()
        val sb = StringBuilder()
        sb.append("; generated by zkotlinc\n").append(targetPrelude()).append(PRELUDE).append(mathDecls.joinToString("") { "declare $it\n" }).append(if (arcMode) ARC_PRELUDE else "").append(if (arcMode && arcLeakNames) arcLeakTable() else "").append(globals).append('\n').append(funcs)
        if (compilationContext.surrogateEscapes) sb.append(JOIN_SURROGATES)
        sb.append("define i32 @${llvmTarget.entry}(i32 %argc, ptr %argv) {\n  store i32 %argc, ptr @rt_argc\n  store ptr %argv, ptr @rt_argv\n")
        if (arcMode) sb.append("  call void @zk_arc_init()\n")
        if (arcMode && arcLeakNames) sb.append("  call void @zk_arc_leak_classes(ptr @zk.leak.classes, i64 ${arcVtClasses.size})\n")
        if (excMode) sb.append("  call void @k.init.globals()\n  call void @k.uncaught()\n  call void @k.main()\n  call void @k.uncaught()\n")
        else sb.append("  call void @k.init.globals()\n  call void @k.main()\n")
        // Top-level references are only released at exit under --leak-check (otherwise the process just exits).
        sb.append("  %lc = load i32, ptr @rt_leakcheck\n  %lcz = icmp eq i32 %lc, 0\n  br i1 %lcz, label %out, label %fini\nfini:\n")
        sb.append("  call void @k.fini.globals()\n  br label %out\nout:\n  call void @rt_exit_flush()\n  ret i32 0\n}\n")
        if (dbgStarted) sb.append('\n').append(dbgMetadata())
        if (main.ret != Ty.Unit) throw CompileError("main must return Unit")
        return sb.toString()
    }

    /** Classes that can be part of a reference cycle (handled by the cycle collector). */
    internal val cyclic = HashSet<String>()
    /** Region allocator for class [name]: possibly cyclic classes go to the tracing region. */
    internal fun allocFn(name: String) = if (name in cyclic) "@rt_alloc_trace" else "@rt_alloc"

    /**
     * A class is cyclic if it lies on a cycle of class/interface-typed fields that contains at least one
     * mutable link or a back-reference created during construction.
     */
    internal fun computeCyclic() {
        fun targets(t: Ty): List<String> = when (t) {
            is Ty.Cls -> classes.values.filter { it.name == t.name || t.name in it.ancestors }.map { it.name }
            is Ty.Iface -> classes.values.filter { t.name in it.supers }.map { it.name }
            // An ArrayList of objects: its elements are the object's children (tracedList), mutable like a var.
            is Ty.ListTy -> if (tracedList(t)) targets(t.elem) else emptyList()
            is Ty.MapTy -> if (tracedList(t)) targets(t.v) else emptyList()
            else -> emptyList()
        }
        // A val can point back to its owner from the start, including in a base constructor.
        // Only inspect the result of the initializer, not arbitrary reads of this in its condition.
        fun storesSelf(e: E?): Boolean = when (e) {
            is NameE -> e.n == "this"
            is IfE -> storesSelf((e.th.stmts.lastOrNull() as? ExprS)?.e) ||
                storesSelf((e.el?.stmts?.lastOrNull() as? ExprS)?.e)
            is AsE -> storesSelf(e.e)
            else -> false
        }
        val edges = HashMap<String, List<Triple<String, Boolean, String>>>()
        for (c in prog.classes) {
            val ci = classes.getValue(c.name)
            // A closure can capture `this` while the object is being constructed (a val property holding a lambda
            // that captures it), so closure captures count like var edges: such cycles can exist. Likewise an inner
            // class instance made in its outer's constructor (`val x = Inner()`) points back at it through `outer$` (a local class through its captured `this`), and a delegate (`by this`) through its `$dg$` field.
            val closure = c.name.startsWith("\$Lam")
            edges[c.name] = generateSequence(c) { x -> x.superClass?.let { classDecls[it] } }.toList()
                .flatMap { x -> x.fields }.flatMap { f -> val ft = ci.fields[ci.index(f.name)].second; targets(ft).map { Triple(it, f.isVar || (arcMode && it == c.name && storesSelf(f.init)) || closure || f.name == "outer$" || f.name == "\$cap\$$OUTER_SELF" || f.name.startsWith("\$dg\$") || ft is Ty.ListTy || ft is Ty.MapTy, f.name) } }
        }
        fun reach(from: String): Set<String> {
            val seen = HashSet<String>(); val work = ArrayList<String>(); work.add(from)
            while (work.isNotEmpty()) { val x = work.removeAt(work.size - 1); for ((y, _, _) in edges[x].orEmpty()) if (seen.add(y)) work.add(y) }
            return seen
        }
        val r = classes.keys.associateWith { reach(it) }
        for ((a, es) in edges) for ((b, isVar, _) in es) {
            if (!isVar || (a != b && a !in r.getValue(b))) continue
            // var edge a -> b lies on a cycle: every class on a cycle through it is cyclic.
            for (c in classes.keys) if ((c == b || c in r.getValue(b)) && (c == a || a in r.getValue(c))) cyclic.add(c)
        }
        // A subclass carries its superclasses' fields, so it is cyclic whenever one of them is.
        for (c in classes.values) if (c.ancestors.any { it in cyclic }) cyclic.add(c.name)
        // ARC has no collector: the possible cycles are reported, and every class takes the plain counting path.
        if (arcMode) { arcCycles = arcCycleReport(cyclic, edges, r); cyclic.clear() }
    }

    /**
     * Overrides whose value representation differs from an interface method they implement (`override fun f(): Int` for
     * `fun f(): Any`, `String` for `Any`): "C.m" -> the interface signature. Such a class gets a bridge `@br.C.m` (calls the
     * implementation and boxes the result) in the interface slot `m`, and every class keeps its own implementation in the
     * slot `m#narrow`, which all class-typed virtual calls of `m` use once any class bridges `m`.
     */
    internal val bridged = LinkedHashMap<String, FunSig>()

    /**
     * The same for a method of a superclass (`override fun f(): Int` for `open fun f(): Int?`): "C.m#narrow:R" -> the signature
     * with the result R. A virtual call on a class whose `m` returns R uses the slot `m#narrow:R`, where there is one.
     */
    internal val classBridged = LinkedHashMap<String, FunSig>()

    internal fun reprDiffers(sup: Ty, t: Ty) = sup.llvm != t.llvm || sup != t && (isAny(sup) || isAny(t)) && t !is Ty.Cls && t !is Ty.Iface

    internal fun computeBridges() {
        for (c in classes.values) for ((m, impl) in c.impl) {
            val ms = methodSigs["$impl.$m"] ?: continue
            if (ms.ret == Ty.Nothing) continue  // it never returns a value to convert
            val widened = nothingSupers(c)
            for (a in c.ancestors) if (a !in widened) methodSigs["$a.$m"]?.let { sup -> if (reprDiffers(sup.ret, ms.ret)) {
                if (!boxesResult(sup.ret, ms.ret) || sup.params != ms.params || sup.suspend || compilationContext.clrObjects)
                    fail("override ${c.name}.$m returns ${ms.ret} where ${sup.ret} is expected (this bridge between classes is not supported)")
                classBridged["${c.name}.$m$NARROW:${sup.ret}"] = sup
            } }
            val isups = c.supers.filter { it !in widened }.mapNotNull { ifaces[it]?.methods?.get(m) }
            // An inferred base signature may have been missing when we visited the subclass.
            // The CLR dispatch table has one slot per name, even for unrelated pointer types.
            if (compilationContext.clrObjects && (isups.any { it.params != ms.params } ||
                c.ancestors.any { a -> methodSigs["$a.$m"]?.let { it.params != ms.params } == true }))
                fail("overloads are not supported: ${c.name}.$m")
            if (isups.none { reprDiffers(it.ret, ms.ret) }) continue
            // All interfaces share one slot per method name: a bridge only works when they agree on the signature.
            if (isups.any { it.ret != isups[0].ret || it.params != isups[0].params })
                fail("override ${c.name}.$m implements interface methods with different signatures (bridges per interface are not supported)")
            for (sup in isups) {
                if (!reprDiffers(sup.ret, ms.ret)) continue
                val ok = ms.ret != Ty.Unit && sup.ret != Ty.Unit && sup.params.map { it.llvm } == ms.params.map { it.llvm } && (isAny(sup.ret) || sup.ret is Ty.NBox)
                if (!ok) fail("override ${c.name}.$m returns ${ms.ret} where ${sup.ret} is expected (this bridge is not supported)")
                val prev = bridged["${c.name}.$m"]
                if (prev != null && prev.ret != sup.ret) fail("override ${c.name}.$m needs bridges to both ${prev.ret} and ${sup.ret} (not supported)")
                bridged["${c.name}.$m"] = sup
            }
        }
        for (k in bridged.keys) { val m = k.substringAfter('.') + NARROW; if (m !in slots) slots.add(m) }
        for (k in classBridged.keys) { val m = k.substringAfter('.'); if (m !in slots) slots.add(m) }
    }

    /** Bridge `@br.C.m` for the slot [slot] of the method m: calls C's implementation and converts the result to the interface signature's type. */
    internal fun genBridge(cn: String, slot: String, sup: FunSig) {
        val c = classes.getValue(cn)
        val m = slot.substringBefore(NARROW)
        val impl = c.impl.getValue(m)
        val ms = methodSigs.getValue("$impl.$m")
        allocas = StringBuilder(); body = StringBuilder(); tmpN = 0; refVals.clear(); lblN = 0; cur = "entry"; term = false
        scopes.clear(); retTy = sup.ret
        scopes.add(Scope())
        line = classDecls[cn]?.methods?.firstOrNull { it.name == m }?.line ?: 0
        beginFunctionDbg("br.$cn.$m", line, user = false)
        val ps = sup.params.mapIndexed { i, t -> "${t.llvm} %a$i" }
        val r = Val(emitT("call ${ms.ret.llvm} @m.$impl.$m(ptr %this${ps.joinToString("") { ", $it" }})"), ms.ret, ms.ret.isRef)
        emitReturn(r)
        funcs.append("define internal ${sup.ret.llvm} @${bridgeName(cn, slot)}(${(listOf("ptr %this") + ps).joinToString(", ")}) nounwind${dbgSuffix()} {\nentry:\n")
        funcs.append(allocas).append(body).append("}\n\n")
    }

    private fun bridgeName(cn: String, slot: String) =
        if (NARROW !in slot) "br.$cn.$slot" else "br.$cn.${slot.substringBefore(NARROW)}.${slots.indexOf(slot)}"

    /** Prelude exceptions on the dotnet target are [ClrExc] records, not native vtable classes. */
    internal fun clrPreludeException(name: String) = compilationContext.clrExceptions && name in ClrExc.ids

    internal fun genClrExceptionCtor(c: ClassD, ci: ClassInfo) {
        if (ci.name == "KxFlowAbort") {
            // The message is fixed. The tag is the extra word; the runtime retains it.
            funcs.append("define internal ptr @ctor.KxFlowAbort(ptr %a.owner) nounwind {\nentry:\n")
            funcs.append("  %p = call ptr @rt_exc_flow(ptr ${cstr("Flow was aborted")}, ptr %a.owner)\n")
            funcs.append("  ret ptr %p\n}\n\n")
            return
        }
        if (c.ctorParams.none { it.name == "message" }) fail("dotnet exception ${ci.name} is missing its message parameter")
        val id = clrExceptionId(ci.name)
        val ps = c.ctorParams.map { "${resolve(it.type).llvm} %a.${it.name}" }
        val cause = if (c.ctorParams.any { it.name == "cause" }) "%a.cause" else "null"
        funcs.append("define internal ptr @ctor.${ci.name}(${ps.joinToString(", ")}) nounwind {\nentry:\n")
        funcs.append("  %p = call ptr @rt_exc_new(i64 $id, ptr %a.message, ptr $cause)\n")
        funcs.append("  ret ptr %p\n}\n\n")
    }

    /**
     * A dotnet class is `{ refcount, class id, fields... }`. Release decrements the count and, at zero,
     * releases reference fields and returns the record to the logical heap. Cycles are not collected.
     */
    internal fun genClrObject(c: ClassInfo) {
        globals.append("${c.llType} = type { i64, i64${c.fields.joinToString("") { ", " + it.second.llvm }} }\n")
        val size = clrObjectSize(c)
        val f = StringBuilder()
        f.append("define internal void @rel.${c.name}(ptr %p) alwaysinline {\nentry:\n")
        f.append("  %isnull = icmp eq ptr %p, null\n  br i1 %isnull, label %done, label %dec\n")
        f.append("dec:\n  %c = load i64, ptr %p\n  %c1 = sub i64 %c, 1\n  %z = icmp eq i64 %c1, 0\n  br i1 %z, label %zero, label %keep\n")
        f.append("keep:\n  store i64 %c1, ptr %p\n  br label %done\n")
        f.append("zero:\n")
        c.fields.forEachIndexed { i, (_, t) ->
            releaseFn(t)?.let { fn ->
                f.append("  %f$i = getelementptr ${c.llType}, ptr %p, i32 0, i32 ${i + 2}\n  %v$i = load ptr, ptr %f$i\n  call void $fn(ptr %v$i)\n")
            }
        }
        f.append("  call void @rt_free(ptr %p, i64 $size)\n  br label %done\n")
        f.append("done:\n  ret void\n}\n\n")
        funcs.append(f)
    }

    /** Release of a statically unknown class: compare the id and call that class's [genClrObject] release. */
    internal fun genClrDynamicRelease(name: String, targets: List<String>) {
        val f = StringBuilder("define internal void @reld.$name(ptr %p) {\nentry:\n")
        f.append("  %isnull = icmp eq ptr %p, null\n  br i1 %isnull, label %done, label %go\n")
        f.append("go:\n  %idp = getelementptr i8, ptr %p, i64 ${ClrObj.OFF_ID}\n  %id = load i64, ptr %idp\n")
        // A non-null Unit? is immortal. Its native no-op release slot has no
        // managed function pointer. Keep the unknown-class trap for every other id.
        if (name == "Any") {
            f.append("  %unit = icmp eq i64 %id, ${ClrObj.UNIT_ID}\n")
            f.append("  br i1 %unit, label %done, label %classes\nclasses:\n")
        }
        targets.sorted().forEachIndexed { i, cn ->
            f.append("  %c$i = icmp eq i64 %id, ${clrObjectId(cn)}\n  br i1 %c$i, label %is$i, label %not$i\nis$i:\n  call void @rel.$cn(ptr %p)\n  br label %done\nnot$i:\n")
        }
        f.append("  call void @rt_panic(ptr ${cstr(ClrObj.PANIC_RELEASE)})\n  br label %done\n")
        f.append("done:\n  ret void\n}\n\n")
        funcs.append(f)
    }

    internal fun genClrReleases() {
        genClrDynamicRelease("Any", classes.keys.filter { it !in ClrExc.ids })
        for (name in poly) if (name !in ClrExc.ids) genClrDynamicRelease(name, subclassesOf(name))
    }

    internal fun genClass(c: ClassInfo) {
        if (clrPreludeException(c.name)) return
        if (compilationContext.clrObjects) { genClrObject(c); return }
        globals.append("${c.llType} = type { i64, ptr${c.fields.joinToString("") { ", " + it.second.llvm }} }\n")
        // vtable: [release, trace children, release untraced fields, free memory, is-cyclic, interface methods...]
        // --target=js: every collector there (compact, incremental, perceus) traces and relo-releases cyclic objects
        // only (candidates come from rel.C of a cyclic class, children are filtered by is-cyclic), so an acyclic
        // class has no trav/relo hooks: less code for the JS output.
        val hooks = !rc32() || c.name in cyclic
        val vt = listOf("ptr @rel.${c.name}", if (hooks) "ptr @trav.${c.name}" else "ptr null", if (hooks) "ptr @relo.${c.name}" else "ptr null", "ptr @free.${c.name}",
            "ptr ${if (c.name in cyclic) cyclicSlot(c) else "null"}") +
            slots.map { m ->
                val base = m.substringBefore(NARROW)
                when {
                    m.endsWith(NARROW) -> c.impl[base]?.takeIf { "$it.$base" in methodSigs }?.let { "ptr @m.$it.$base" } ?: "ptr null"
                    "${c.name}.$m" in bridged || "${c.name}.$m" in classBridged -> "ptr @${bridgeName(c.name, m)}"
                    // Called where `m` has this result: in the class itself or in one above it.
                    NARROW in m -> c.impl[base]?.takeIf { (c.ancestors + c.name).any { a -> methodSigs["$a.$base"]?.ret?.toString() == m.substringAfter("$NARROW:") } }?.let { "ptr @m.$it.$base" } ?: "ptr null"
                    // A generic method has the name of a method of another interface: only its instances have code.
                    else -> c.impl[m]?.takeIf { c.methods.getValue(m).typeParams.isEmpty() }?.let { "ptr @m.$it.$m" } ?: "ptr null"
                }
            }
        globals.append("@vt.${c.name} = internal constant [${vt.size} x ptr] [${vt.joinToString(", ")}]\n")
        if (arcMode) arcVtClasses.add(c.name)
        val f = StringBuilder()
        val cyc = c.name in cyclic
        // @rel.C is a tiny alwaysinline fast path (null check, decrement, count test; for cyclic classes also
        // purple + buffered test), so every call site inlines it. The rare cases go out of line:
        // count zero -> @relz.C (release fields, free), cyclic count non-zero and not yet buffered ->
        // rt_cc_possible_root. Header word layout: low 32 bits count, bits 32-33 color, bit 34 buffered (runtime.c).
        // js ([rc32]): the same operations on the two 32-bit halves.
        f.append("define internal void @rel.${c.name}(ptr %p) alwaysinline {\nentry:\n")
        f.append("  %isnull = icmp eq ptr %p, null\n  br i1 %isnull, label %done, label %dec\n")
        if (cyc && deferredRc) {
            f.append("dec:\n  call void @rt_gc_log_dec(ptr %p)\n  br label %done\n")
        } else if (cyc && rc32()) {
            // The count is stored first (a zero one is published before the children are released); the flags word
            // gets color 3 (purple) when the object is buffered, else rt_cc_possible_root takes it.
            f.append("dec:\n  %c = load i32, ptr %p\n  %c1 = sub i32 %c, 1\n  store i32 %c1, ptr %p\n  %z = icmp eq i32 %c1, 0\n  br i1 %z, label %zero, label %keep\n")
            f.append("keep:\n  %fp = getelementptr i8, ptr %p, i32 4\n  %fl = load i32, ptr %fp\n  %buf = and i32 %fl, 4\n  %isbuf = icmp ne i32 %buf, 0\n  br i1 %isbuf, label %purple, label %root\n")
            f.append("purple:\n  %fl2 = or i32 %fl, 3\n  store i32 %fl2, ptr %fp\n  br label %done\n")
            f.append("root:\n  call void @rt_cc_possible_root(ptr %p)\n  br label %done\n")
            f.append("zero:\n  call void @relz.${c.name}(ptr %p)\n  br label %done\n")
        } else if (cyc) {
            f.append("dec:\n  %c = load i64, ptr %p\n  %c1 = sub i64 %c, 1\n  %cnt = and i64 %c1, 4294967295\n  %z = icmp eq i64 %cnt, 0\n  br i1 %z, label %zero, label %keep\n")
            f.append("keep:\n  %c2 = or i64 %c1, 12884901888\n  store i64 %c2, ptr %p\n  %buf = and i64 %c1, 17179869184\n  %isbuf = icmp ne i64 %buf, 0\n  br i1 %isbuf, label %done, label %root\n")
            f.append("root:\n  store i64 %c1, ptr %p\n  call void @rt_cc_possible_root(ptr %p)\n  br label %done\n")
            // Publish the zero count before releasing children (a release may run the collector).
            f.append("zero:\n  store i64 %c1, ptr %p\n  call void @relz.${c.name}(ptr %p)\n  br label %done\n")
        } else if (arcMode) {
            f.append(ARC_REL_DEC.replace("%C%", c.name))
        } else {
            f.append("dec:\n  %c = load ${cntTy()}, ptr %p\n  %c1 = sub ${cntTy()} %c, 1\n  %z = icmp eq ${cntTy()} %c1, 0\n  br i1 %z, label %zero, label %keep\n")
            f.append("keep:\n  store ${cntTy()} %c1, ptr %p\n  br label %done\n")
            f.append("zero:\n  call void @relz.${c.name}(ptr %p)\n  br label %done\n")
        }
        f.append("done:\n  ret void\n}\n\n")
        f.append("define internal void @relz.${c.name}(ptr %p) noinline {\nentry:\n")
        // A field can lead back to a @relz, so a chain nests one C frame per node: past the stack limit the object
        // waits on the runtime's pending stack (rt_rel_defer). Comparing the stack pointer costs no store and no
        // saved register, which a depth counter did (+11% on short lists). Leaf classes cannot nest and skip the check.
        if (c.fields.any { (_, t) -> isTraced(t) || t is Ty.ListTy }) f.append("  %sp = call ptr @llvm.stacksave.p0()\n  %lim = load ptr, ptr @rt_rel_limit\n  %deep = icmp ult ptr %sp, %lim\n  br i1 %deep, label %defer, label %body, !prof !1\n" +
            "defer:\n  call void @rt_rel_defer(ptr %p)\n  ret void\n" +
            "body:\n")
        if (arcMode) f.append(ARC_ON_ZERO)
        c.fields.forEachIndexed { i, (_, t) ->
            releaseFn(t)?.let { fn ->
                f.append("  %f$i = getelementptr ${c.llType}, ptr %p, i32 0, i32 ${i + 2}\n  %v$i = load ptr, ptr %f$i\n${disown(c, t, "%v$i")}  call void $fn(ptr %v$i)\n")
            }
        }
        f.append("  %szp = getelementptr ${c.llType}, ptr null, i32 1\n  %sz = ptrtoint ptr %szp to i64\n")
        relfFields(c)
        // Inline rt_cc_dead: a buffered object is colored black and left to the collector; otherwise freed here.
        if (cyc && rc32()) f.append("  %dp = getelementptr i8, ptr %p, i32 4\n  %d = load i32, ptr %dp\n  %dbuf = and i32 %d, 4\n  %dead = icmp ne i32 %dbuf, 0\n  br i1 %dead, label %blk, label %fr\n" +
            "blk:\n  %d2 = and i32 %d, -4\n  store i32 %d2, ptr %dp\n  ret void\n" +
            "fr:\n  call void @rt_free_trace(ptr %p, i64 %sz)\n  ret void\n}\n\n")
        else if (cyc) f.append("  %d = load i64, ptr %p\n  %dbuf = and i64 %d, 17179869184\n  %dead = icmp ne i64 %dbuf, 0\n  br i1 %dead, label %blk, label %fr\n" +
            "blk:\n  %d2 = and i64 %d, -12884901889\n  store i64 %d2, ptr %p\n  ret void\n" +
            "fr:\n  call void @rt_free_trace(ptr %p, i64 %sz)\n  ret void\n}\n\n")
        else f.append("  call void @rt_free(ptr %p, i64 %sz)\n  ret void\n}\n\n")
        // Collector hooks: trace class/interface children; release other reference fields; free memory only.
        if (hooks) {
            f.append("define internal void @trav.${c.name}(ptr %p, ptr %fn) {\nentry:\n")
            c.fields.forEachIndexed { i, (_, t) ->
                if (isTraced(t)) f.append("  %f$i = getelementptr ${c.llType}, ptr %p, i32 0, i32 ${i + 2}\n  %v$i = load ${if (deferredRc && cyc) "atomic ptr, ptr %f$i acquire, align 8" else "ptr, ptr %f$i"}\n  call void %fn(ptr %v$i)\n")
                else if (tracedList(t)) f.append("  %f$i = getelementptr ${c.llType}, ptr %p, i32 0, i32 ${i + 2}\n" + (ownedColl(t)?.let { k ->
                    "  %v$i = load ${if (cyc) "atomic ptr, ptr %f$i acquire, align 8" else "ptr, ptr %f$i"}\n  call void @rt_${k}_trav_owned(ptr %v$i, ptr %p, ptr %fn)\n" }
                    ?: "  %v$i = load ptr, ptr %f$i\n  call void @rt_${if (t is Ty.MapTy) "map" else "list"}_trav(ptr %v$i, ptr %fn)\n"))
            }
            f.append("  ret void\n}\n\ndefine internal void @relo.${c.name}(ptr %p) {\nentry:\n")
            c.fields.forEachIndexed { i, (_, t) ->
                val ok = ownedColl(t)
                if (ok != null) f.append("  %f$i = getelementptr ${c.llType}, ptr %p, i32 0, i32 ${i + 2}\n  %v$i = load ptr, ptr %f$i\n  call void @rt_${ok}_release_owned(ptr %v$i, ptr %p)\n")
                else if (!isTraced(t)) (if (tracedList(t)) (if (t is Ty.MapTy) "@rt_map_release_untraced" else "@rt_list_release_untraced") else releaseFn(t))?.let { fn -> f.append("  %f$i = getelementptr ${c.llType}, ptr %p, i32 0, i32 ${i + 2}\n  %v$i = load ptr, ptr %f$i\n${disown(c, t, "%v$i")}  call void $fn(ptr %v$i)\n") }
            }
            f.append("  ret void\n}\n\n")
        }
        f.append("define internal void @free.${c.name}(ptr %p) {\nentry:\n")
        f.append("  %szp = getelementptr ${c.llType}, ptr null, i32 1\n  %sz = ptrtoint ptr %szp to i64\n  call void ${if (cyc) "@rt_free_trace" else "@rt_free"}(ptr %p, i64 %sz)\n  ret void\n}\n\n")
        funcs.append(f)
    }

    internal fun genFun(f: FunD, cls: ClassInfo?, instSig: FunSig? = null, instSym: String? = null) {
        if (cls == null && instSig == null && f.name in Externs.names) { genExtern(f); return }
        if (cls != null && f.body == null && f.exprBody == null) fail("abstract method ${f.name} in class ${cls.name}")
        val sig = instSig ?: if (cls != null) methodSigs.getValue("${cls.name}.${f.name}") else sigs.getValue(f.name)
        val user = !compilingLibrary && (if (cls != null) cls.name !in compilationContext.libClasses else f.name !in compilationContext.libFuns)
        val savedLibrary = compilingLibrary
        if (!user) compilingLibrary = true
        try { genFunBody(f, cls, sig, instSym, user) } finally { compilingLibrary = savedLibrary }
    }

    private fun genFunBody(f: FunD, cls: ClassInfo?, sig: FunSig, instSym: String?, user: Boolean) {
        owner = cls; tryStack.clear(); finStack.clear()
        allocas = StringBuilder(); body = StringBuilder(); tmpN = 0; refVals.clear(); lblN = 0; cur = "entry"; term = false
        scopes.clear(); retTy = sig.ret; line = f.line; inCoroutine = sig.suspend
        scopes.add(Scope())
        val funName = if (instSym != null) instSym else if (cls != null) "m.${cls.name}.${f.name}" else if (f.name == "main") "k.main" else "k.${f.name}"
        beginFunctionDbg(funName, f.line, user)
        val params = ArrayList<String>()
        if (cls != null) params.add("ptr %this")
        f.params.forEachIndexed { i, p ->
            val t = sig.params[i]
            if (t == Ty.Args) { declare(p.name, t, false, false); return@forEachIndexed }
            if (t == Ty.Unit) fail("parameters of type Unit / Unit? are not supported (${f.name}.${p.name})")
            params.add("${t.llvm} %a.${p.name}")
            val l = declare(p.name, t, false, false)
            emit("store ${t.llvm} %a.${p.name}, ptr ${l.slot}")
            if (p.ctx) scopes.last().vars["\$ctx\$p${tmpN++}"] = l
        }
        suspConvN = 0; curFunKey = "${cls?.name}.${f.name}.${f.line}.${instSym}"
        if (f.exprBody != null) {
            val v = argFor(f.exprBody, retTy)
            if (!term) emitReturn(v)
        } else {
            genBlockBody(f.body!!, false)
            if (!term) {
                if (retTy == Ty.Unit) { releaseAll(); emit("ret void"); term = true } else emit("unreachable")
            }
        }
        val name = funName
        val attrs = if (f.name == "main") "" else " nounwind"
        if (sig.suspend) { genCoroutine(name, params, f.name == "main"); inCoroutine = false; return }
        funcs.append("define internal ${sig.ret.llvm} @$name(${params.joinToString(", ")})$attrs${dbgSuffix()} {\nentry:\n")
        funcs.append(allocas).append(body).append("}\n\n")
    }

    /** C-ABI scalars and CPointer: the types an `external fun` or a `staticCFunction` target passes unchanged. */
    internal val cAbiScalars = setOf<Ty>(Ty.I8, Ty.I32, Ty.I64, Ty.U32, Ty.U64, Ty.I1, Ty.F32, Ty.F64, Ty.RawPtr)

    /** C `bool` is passed zero-extended; Byte is a signed char. */
    internal fun cAbiParam(t: Ty) = when (t) { Ty.I1 -> "i1 zeroext"; Ty.I8 -> "i8 signext"; else -> t.llvm }
    internal fun cAbiRet(t: Ty) = when (t) { Ty.I1 -> "zeroext i1"; Ty.I8 -> "signext i8"; else -> t.llvm }

    /**
     * `external fun`: `declare` the C symbol and a `@k.<name>` thunk that call sites use like any Kotlin function.
     * The thunk is alwaysinline, so after opt the call is a direct C call. C-ABI scalars cross the boundary:
     * Byte/Int/Long/UInt/ULong/Boolean/Float/Double/Unit and CPointer (opaque pointer, never managed by the GC).
     * A `String` parameter is passed as its NUL-terminated UTF-8 bytes (`const char *`), borrowed for the call: C must
     * copy it to keep it. A `String` / `String?` result is a `const char *` copied into a new Kotlin String
     * (`rt_str_from_c`, NULL becomes null); the C memory stays owned by C and is not freed.
     */
    internal fun genExtern(f: FunD) {
        val sig = sigs.getValue(f.name); line = f.line
        beginFunctionDbg("k.${f.name}", f.line)
        sig.params.forEach { if (it !in cAbiScalars && it != Ty.Str) fail("external fun ${f.name}: parameter type $it is not supported (C scalars, CPointer and String only)") }
        if (sig.ret !in cAbiScalars && sig.ret != Ty.Unit && sig.ret != Ty.Str) fail("external fun ${f.name}: return type ${sig.ret} is not supported (C scalars, CPointer, String, Unit)")
        val ps = sig.params.mapIndexed { i, t -> "${t.llvm} %a$i" }
        val cps = sig.params.mapIndexed { i, t -> "${cAbiParam(t)} %a$i" }
        val cret = cAbiRet(sig.ret)
        funcs.append("declare $cret @${f.name}(${sig.params.joinToString(", ") { cAbiParam(it) }})\n\n")
        funcs.append("define internal ${sig.ret.llvm} @k.${f.name}(${ps.joinToString(", ")}) alwaysinline nounwind${dbgSuffix()} {\nentry:\n")
        when (sig.ret) {
            Ty.Unit -> funcs.append("  ").append(withDbg("call void @${f.name}(${cps.joinToString(", ")})")).append("\n  ").append(withDbg("ret void")).append("\n}\n\n")
            Ty.Str -> {
                funcs.append("  ").append(withDbg("%c = call ptr @${f.name}(${cps.joinToString(", ")})")).append("\n  ")
                funcs.append(withDbg("%r = call ptr @rt_str_from_c(ptr %c)")).append("\n  ").append(withDbg("ret ptr %r")).append("\n}\n\n")
            }
            else -> funcs.append("  ").append(withDbg("%r = call $cret @${f.name}(${cps.joinToString(", ")})")).append("\n  ").append(withDbg("ret ${sig.ret.llvm} %r")).append("\n}\n\n")
        }
    }

    /** Top-level functions already given a C-ABI entry point by [genStaticCFunction]. */
    internal val cFunEntries = HashSet<String>()

    /**
     * `staticCFunction(::f)`: the address of a C-ABI entry point `@kx.cfun.f` that calls the top-level function `f`, as
     * a CPointer C can call through a function pointer. `f` takes and returns C-ABI scalars or CPointer only, captures
     * nothing, and must not throw into C (an exception that reaches the entry point ends the program).
     */
    internal fun genStaticCFunction(e: CallE): Val {
        val a = e.args.singleOrNull()
        if (a !is UnE || a.op != UnOp.REF || a.e !is NullL) fail("staticCFunction needs a reference to a top-level function: staticCFunction(::f)")
        val name = a.ref!!
        val fd = funDecls[name] ?: fail("staticCFunction: no top-level function '$name'")
        if (name in Externs.names) fail("staticCFunction: '$name' is already a C function; pass it as CPointer from C")
        if (fd.typeParams.isNotEmpty() || fd.recv != null) fail("staticCFunction: '$name' must have no type parameters or receiver")
        val sig = sigs[name] ?: fail("staticCFunction: '$name' has no signature yet (give it explicit types)")
        sig.params.forEach { if (it !in cAbiScalars) fail("staticCFunction: parameter type $it of '$name' is not a C-ABI scalar or CPointer") }
        if (sig.ret !in cAbiScalars && sig.ret != Ty.Unit) fail("staticCFunction: return type ${sig.ret} of '$name' is not a C-ABI scalar, CPointer or Unit")
        val entry = "@kx.cfun.$name"
        if (cFunEntries.add(name)) {
            val cps = sig.params.mapIndexed { i, t -> "${cAbiParam(t)} %a$i" }
            val kps = sig.params.mapIndexed { i, t -> "${t.llvm} %a$i" }
            val call = "call ${sig.ret.llvm} @k.$name(${kps.joinToString(", ")})"
            val sb = StringBuilder("define internal ${cAbiRet(sig.ret)} $entry(${cps.joinToString(", ")}) {\nentry:\n")
            if (sig.ret == Ty.Unit) sb.append("  $call\n  ret void\n}\n\n") else sb.append("  %r = $call\n  ret ${sig.ret.llvm} %r\n}\n\n")
            funcs.append(sb)
        }
        return Val(entry, Ty.RawPtr)
    }

    internal fun declare(name: String, t: Ty, isVar: Boolean, ownsRef: Boolean): Local {
        val slot = "%l.$name.${tmpN++}"
        val lt = if (t == Ty.Args) "ptr" else t.llvm
        allocas.append("  $slot = alloca $lt\n")
        val l = Local(slot, t, isVar)
        scopes.last().vars[name] = l
        // Every implicit receiver (also shadowed ones) stays reachable for context arguments as `$ctx$N`.
        if (name == "this") scopes.last().vars["\$ctx\$r${tmpN++}"] = l
        if (ownsRef && t.isRef) { allocas.append("  store ptr null, ptr $slot\n"); scopes.last().refs.add(l) }
        return l
    }

    internal fun lookup(n: String): Local? { for (i in scopes.indices.reversed()) scopes[i].vars[n]?.let { return it }
        // A member property shadows a top-level one of the same name inside the class.
        val g = globalVars[n] ?: return null
        val o = owner
        return if (o != null && (o.index(n) >= 0 || "\$get\$$n" in o.methods || "\$set\$$n" in o.methods)) null else g
    }

    /**
     * Types of top-level properties without an explicit type, so functions whose return type is inferred can use them
     * (`val log = StringBuilder(); fun f(x: Int) = x.also { log.append("x") }`). Each initializer is generated and
     * rolled back; one that cannot be typed yet (it calls a function still being inferred) is retried later.
     */
    internal fun probeGlobals() {
        for (g in prog.globals) {
            if (g.type != null || g.name in globalVars) continue
            val savedFuncs = funcs.length; val savedLine = line
            val t = try {
                beginBody(null, Ty.Unit); line = g.line
                genExpr(g.init).t
            } catch (e: CompileError) { null } finally { funcs.setLength(savedFuncs); line = savedLine }
            if (t == null || t == Ty.Nothing || t == Ty.Unit || t == Ty.Args || t == Ty.RawPtr) continue
            globalVars[g.name] = Local("@g.${g.name}", t, g.isVar)
        }
    }

    /** Top-level properties: module globals, initialized in declaration order by @k.init.globals before main. */
    internal val globalVars = HashMap<String, Local>()
    internal val seenGlobals = HashSet<String>()
    private fun statelessClosure(c: ClassInfo) =
        c.fields.isEmpty() && c.name in compilationContext.lambdaBlocks

    internal fun genGlobals() {
        owner = null; tryStack.clear()
        allocas = StringBuilder(); body = StringBuilder(); tmpN = 0; refVals.clear(); lblN = 0; cur = "entry"; term = false
        scopes.clear(); retTy = Ty.Unit
        scopes.add(Scope())
        // One instance per capture-free lambda class, initialized before any user
        // global can take a reference. Capturing closures still allocate per call.
        val singletons = classes.values.filter(::statelessClosure)
        for (c in singletons) {
            globals.append("@closure.${c.name} = internal global ptr null\n")
            val instance = genNamedCall(c.name, CallE(NameE(c.name), emptyList(), emptyList(), null))
            emit("store ptr ${instance.v}, ptr @closure.${c.name}")
        }
        for (g in prog.globals) {
            line = g.line
            if (!seenGlobals.add(g.name)) fail("duplicate top-level property '${g.name}'")
            // The declared type is the expected type (`val f: Any.() -> Unit = {}` types the lambda).
            val v0 = if (g.type != null) argFor(g.init, resolve(g.type), true) else genArg(g.init)
            if (v0.t == Ty.Nothing) fail("top-level property '${g.name}' never completes")
            val t = g.type?.let { resolve(it) } ?: v0.t
            if (t == Ty.Unit || t == Ty.Args) fail("cannot store $t in top-level property '${g.name}'")
            var v = coerce(v0, t)
            // Constants have canonical NaN bits even after negation. Keep the raw
            // bits of ordinary floating point expressions, including signed zero.
            if (t.isFp && g.name in ConstFields.names) {
                val nan = emitT("fcmp uno ${t.llvm} ${v.v}, ${v.v}")
                v = Val(emitT("select i1 $nan, ${t.llvm} 0x7FF8000000000000, ${t.llvm} ${v.v}"), t)
            }
            if (t.isRef) v = consume(v)
            val slot = "@g.${g.name}"
            globals.append("$slot = internal global ${t.llvm} zeroinitializer\n")
            // An earlier initializer (including an enum constructor) may already have assigned this var.
            val previous = if (g.isVar && t.isRef) emitT("load ptr, ptr $slot") else null
            emit("store ${t.llvm} ${v.v}, ptr $slot")
            if (previous != null) release(Val(previous, t))
            globalVars[g.name] = Local(slot, t, g.isVar)
        }
        releaseAll(); emit("ret void")
        funcs.append("define internal void @k.init.globals() {\nentry:\n").append(allocas).append(body).append("}\n\n")
        // At exit, top-level references are released in reverse order (so leak checks see zero live objects).
        funcs.append("define internal void @k.fini.globals() {\nentry:\n")
        var k = 0
        for (g in prog.globals.reversed()) {
            val l = globalVars.getValue(g.name)
            releaseFn(l.t)?.let { fn -> funcs.append("  %g$k = load ptr, ptr ${l.slot}\n  store ptr null, ptr ${l.slot}\n  call void $fn(ptr %g$k)\n"); k++ }
        }
        for (c in singletons) {
            funcs.append("  %g$k = load ptr, ptr @closure.${c.name}\n  call void @rt_release_dyn(ptr %g$k)\n")
            k++
        }
        funcs.append("  ret void\n}\n\n")
    }

    /** Constructor calls that may reuse the memory of a dying local (Perceus FBIP reuse). */
    internal val reuseFor = HashMap<CallE, Local>()
    internal val keepsThis = HashMap<String, Boolean>()
    var stackObjects = 0; var reuseSites = 0

    /** See [nothingInstances]; names of [classes] and [ifaces] are complete before the first use. */
    internal val nothingInstances: Map<String, List<String>> by lazy { nothingInstances() }
    internal val classDecls by lazy { prog.classes.associateBy { it.name } }

    internal fun beginBody(cls: ClassInfo?, ret: Ty) {
        tryStack.clear(); finStack.clear()
        owner = cls
        allocas = StringBuilder(); body = StringBuilder(); tmpN = 0; refVals.clear(); lblN = 0; cur = "entry"; term = false
        scopes.clear(); retTy = ret
        scopes.add(Scope())
        dbgSub = null
        dbgLocs.clear()
    }

    /** Takes the superclass's (inferred) field types, then infers the class's own untyped fields. */
    internal fun inferClassFields(c: ClassD) {
        c.superClass?.let { s -> val fs = classes.getValue(c.name).fields as MutableList<Pair<String, Ty>>; classes.getValue(s).fields.forEachIndexed { i, f -> fs[i] = f } }
        inferFields(c)
    }

    /** Infers the types of body properties without an explicit type by generating (and discarding) their initializers. */
    internal fun inferFields(c: ClassD) {
        if (c.fields.all { it.type != null }) return
        val ci = classes.getValue(c.name)
        val fs = ci.fields as MutableList<Pair<String, Ty>>
        val savedFuncs = funcs.length
        try {
            beginBody(ci, Ty.Unit)
            for (p in c.ctorParams) declare(p.name, resolve(p.type), false, false)
            // A failed field does not stop the later ones: a method the failed one calls may need them (`val x = foo()`,
            // `fun foo() = y`, `val y = 1`); the class is retried until one pass types every field.
            var err: CompileError? = null
            for (f in c.inits) {
                if (f !is FieldD || f.type != null) continue
                line = f.init!!.line.takeIf { it != 0 } ?: c.line
                try {
                    val t = genExpr(f.init).t
                    if (t == Ty.Unit || t == Ty.Nothing || t == Ty.RawPtr || t == Ty.Args) fail("property '${f.name}' of ${c.name} needs an explicit type")
                    fs[ci.index(f.name)] = f.name to t
                } catch (e: CompileError) { if (err == null) err = e }
            }
            err?.let { throw it }
        } finally { funcs.setLength(savedFuncs) }
    }

    /** Classes whose untyped fields could not be inferred before return types (with the error), in class order. */
    internal val fieldsPending = LinkedHashMap<ClassD, CompileError>()

    /** Retries [fieldsPending] and unprobed globals; true when any of them got a type. */
    internal fun retryFieldsAndGlobals(): Boolean {
        var progress = false
        for ((c, _) in LinkedHashMap(fieldsPending)) {
            if (c.superClass != null && fieldsPending.keys.any { it.name == c.superClass }) continue
            val savedLine = line
            try { inferClassFields(c); fieldsPending.remove(c); progress = true } catch (e: CompileError) { fieldsPending[c] = e } finally { line = savedLine }
        }
        val known = globalVars.size
        probeGlobals()
        return progress || globalVars.size != known
    }

    /** Expression-bodied functions/methods without a declared return type, with their class (null for top-level). */
    internal val inferPending = ArrayList<Pair<FunD, ClassD?>>()

    internal fun inheritSigs(cn: String) {
        val ci = classes.getValue(cn)
        for (n in ci.methods.keys) if (ci.methods.getValue(n).typeParams.isEmpty() && "$cn.$n" !in methodSigs)
            methodSigs["${ci.ancestors.firstOrNull() ?: continue}.$n"]?.let { methodSigs["$cn.$n"] = it }
    }

    /**
     * Infers return types of expression-bodied functions without one by generating (and discarding) their bodies.
     * Repeats while progress is made, so such functions may call each other in dependency order.
     */
    internal fun inferReturnTypes() {
        // While some fields are pending their placeholder type is Unit: a Unit result may come from reading one, so it
        // is accepted only when nothing else makes progress.
        var allowUnit = false
        while (inferPending.isNotEmpty() || fieldsPending.isNotEmpty()) {
            var progress = retryFieldsAndGlobals()
            var lastErr: CompileError? = null
            val errs = LinkedHashMap<FunD, CompileError>()
            for (it in ArrayList(inferPending)) {
                val (f, c) = it
                val ci = c?.let { classes.getValue(it.name) }
                val params = try {
                    f.params.map { p -> if (p.type.name != GETTER_TYPE) resolve(p.type) else p.type.args[0].name.let { g -> (if (c != null) methodSigs["${c.name}.$g"] else sigs[g])?.ret }
                        ?: throw CompileError("line ${f.line}: property '${f.name}' needs an explicit type") }
                } catch (e: CompileError) { lastErr = e; errs[f] = e; continue }
                val savedFuncs = funcs.length; val savedLine = line
                val suspends = f.isSuspend || (c != null && f.name == "invoke" && c.name.startsWith("\$LamS"))
                val t = try {
                    beginBody(ci, Ty.Unit); line = f.line; inCoroutine = suspends
                    f.params.forEachIndexed { i, p -> val l = declare(p.name, params[i], false, false); if (p.ctx) scopes.last().vars["\$ctx\$p${tmpN++}"] = l }
                    genExpr(f.exprBody!!).t
                } catch (e: CompileError) { lastErr = e; errs[f] = e; null } finally { funcs.setLength(savedFuncs); line = savedLine; inCoroutine = false }
                if (t == null) continue
                if (t == Ty.Unit && fieldsPending.isNotEmpty() && !allowUnit) continue
                line = f.line
                if (t == Ty.RawPtr || t == Ty.Args) fail("expression-bodied function '${f.name}' needs an explicit return type")
                val sig = FunSig(f.name, params, t, suspends)
                if (c == null) sigs[f.name] = sig
                else {
                    c.superClass?.let { s -> methodSigs["$s.${f.name}"]?.let { if (!mayOverride(sig, it)) fail("override of '${f.name}' in ${c.name} changes its signature") } }
                    methodSigs["${c.name}.${f.name}"] = sig
                    for (d in classOrder) inheritSigs(d.name)
                }
                inferPending.remove(it); progress = true; allowUnit = false
            }
            if (!progress && fieldsPending.isNotEmpty() && !allowUnit) { allowUnit = true; continue }
            if (!progress) {
                fieldsPending.values.firstOrNull()?.let { throw it }
                val (f, c) = inferPending.first(); line = f.line
                if (lastErr != null && inferPending.size == 1) throw lastErr
                errs.values.firstOrNull { e -> inferPending.none { p -> "'${p.first.name}'" in (e.message ?: "") || p.first.name in (e.message ?: "") } }?.let { throw it }
                fail(if (c == null) "expression-bodied function '${f.name}' needs an explicit return type" else "method '${f.name}' needs an explicit return type")
            }
        }
    }

    /** Classes with subclasses: static type may hold a subclass, so release and method calls dispatch through the vtable. */
    internal val poly = HashSet<String>()
    /** Class name to the id stored in the second header word when [CompilationContext.clrObjects] is set. */
    internal val clrIds = HashMap<String, Long>()

    /** Classes with superclasses first. */
    internal val classOrder: List<ClassD> by lazy {
        val out = LinkedHashMap<String, ClassD>()
        fun visit(c: ClassD, path: Set<String>) {
            if (c.name in out) return
            if (c.name in path) fail("cyclic inheritance involving ${c.name}")
            c.superClass?.let { s -> classDecls[s]?.let { visit(it, path + c.name) } }
            out[c.name] = c
        }
        prog.classes.forEach { visit(it, emptySet()) }
        out.values.toList()
    }

    /**
     * `@init.C(this, ctor params)`: runs the superclass initializer with the super-call arguments, stores the own
     * constructor properties, then the body property initializers and init blocks in order.
     */
    internal fun genInit(c: ClassD, ci: ClassInfo) {
        beginBody(ci, Ty.Unit); line = c.line
        beginFunctionDbg("init.${ci.name}", c.line, user = c.name !in compilationContext.libClasses && !compilingLibrary)
        val params = arrayListOf("ptr %this")
        for (p in c.ctorParams) {
            val t = resolve(p.type)
            if (t == Ty.Unit) fail("parameters of type Unit / Unit? are not supported (${c.name}.${p.name})")
            params.add("${t.llvm} %a.${p.name}")
            val l = declare(p.name, t, false, false)
            emit("store ${t.llvm} %a.${p.name}, ptr ${l.slot}")
            if (p.ctx) scopes.last().vars["\$ctx\$p${tmpN++}"] = l
        }
        // The parser prepends a synthetic block of companion triggers. Even legacy
        // Native initializes a derived companion before entering the base constructor.
        val first = c.inits.firstOrNull() as? Block
        val trigger = first?.takeIf { b -> b.stmts.isNotEmpty() && b.stmts.all { stmt ->
            (((stmt as? ExprS)?.e as? CallE)?.callee as? NameE)?.n?.startsWith("\$init\$") == true
        } }
        if (trigger != null) genBlockBody(trigger, false)
        c.superClass?.let { s ->
            val bd = classDecls.getValue(s)
            val given = c.superArgs!!
            // Left as written where complete: an exception's own defaults are filled in by `excArgs`.
            val plain = bd.ctorParams.none { it.vararg } && given.none { it is NamedE } && (s in PRELUDE_EXCEPTIONS || bd.ctorParams.drop(given.size).none { it.default != null })
            val args = excArgs(s, if (!plain) allArgs(normalize(bd.ctorParams, CallE(NameE(s, line = c.line), emptyList(), given, null, line = c.line))) else given)
            if (args.size != bd.ctorParams.size) fail("constructor $s expects ${bd.ctorParams.size} arguments")
            val vals = args.mapIndexed { i, a -> resolve(bd.ctorParams[i].type).let { t -> coerce(argFor(a, t), t) } }
            emit("call void @init.$s(ptr %this${vals.joinToString("") { ", ${it.t.llvm} ${it.v}" }})")
            vals.forEach { releaseIfOwned(it) }
            afterCall()
        }
        fun store(n: String, v0: Val) {
            val idx = ci.index(n); val ft = ci.fields[idx].second
            val v = consume(coerce(v0, ft))
            val fp = emitT("getelementptr ${ci.llType}, ptr %this, i32 0, i32 ${idx + 2}")
            if (ci.name in cyclic) holdCall(ft, v.v, "%this")?.let { emit(it) }
            if (deferredRc && ci.name in cyclic && ft.llvm == "ptr") {
                emit("store atomic ptr ${v.v}, ptr $fp release, align 8")
                emit("call void @rt_gc_write_barrier(ptr %this)")
            } else emit("store ${ft.llvm} ${v.v}, ptr $fp${tbField(ft.llvm)}")
        }
        for (f in c.fields) if (f.init == null) store(f.name, genArg(NameE(f.name, line = c.line)))
        for (x in c.inits) {
            if (x === trigger) continue
            if (x is FieldD) {
                val ft = ci.fields[ci.index(x.name)].second
                // Like Kotlin/JVM and Kotlin/Native: an initializer that sets the default value is dropped (the
                // constructor already zeroed the field), so a value stored by a superclass init survives.
                if (isDefaultInit(x.init!!, ft)) continue
                store(x.name, argFor(x.init, ft, true))
            }
            else {
                genBlockBody(x as Block, false)
                if (term) fail("return is not allowed in an init block of ${c.name}")
            }
        }
        releaseAll()
        emit("ret void")
        funcs.append("define internal void @init.${ci.name}(${params.joinToString(", ")}) nounwind${dbgSuffix()} {\nentry:\n").append(allocas).append(body).append("}\n\n")
    }

    /** `false`, `0`, `0L`, `0.0` (not `-0.0`), `'\\u0000'`, `0.toByte()`... for a non-reference field, or `null`. */
    internal fun isDefaultInit(e: E, ft: Ty): Boolean {
        if (e is NullL) return true
        if (ft.llvm == "ptr") return false
        return when (e) {
            is IntL -> e.v == 0L
            is CharL -> e.v == 0L
            is DblL -> e.v.toRawBits() == 0L
            is BoolL -> !e.v
            is CallE -> e.args.isEmpty() && e.lambda == null && (e.callee as? MemberE)?.let { m ->
                m.n in setOf("toByte", "toShort", "toChar", "toInt", "toLong", "toFloat", "toDouble") && m.recv.let { it is IntL && it.v == 0L } } == true
            else -> false
        }
    }

    /** Constructor function for classes with plain parameters, initializers or a superclass: returns an owned object. */
    internal fun genCtor(c: ClassD, ci: ClassInfo) {
        val ps = c.ctorParams.map { "${resolve(it.type).llvm} %a.${it.name}" }
        val f = StringBuilder("define internal ptr @ctor.${ci.name}(${ps.joinToString(", ")}) nounwind {\nentry:\n")
        if (compilationContext.clrObjects) {
            f.append("  %this = call ptr @rt_alloc(i64 ${clrObjectSize(ci)})\n  store i64 1, ptr %this\n")
            f.append("  %id = getelementptr ${ci.llType}, ptr %this, i32 0, i32 1\n  store i64 ${clrObjectId(ci.name)}, ptr %id\n")
        } else {
            f.append("  %sz = ptrtoint ptr getelementptr (${ci.llType}, ptr null, i32 1) to i64\n")
            f.append("  %this = call ptr ${allocFn(ci.name)}(i64 %sz)\n  store i64 1, ptr %this\n")
            f.append("  %vt = getelementptr ${ci.llType}, ptr %this, i32 0, i32 1\n  store ptr @vt.${ci.name}, ptr %vt\n")
        }
        ci.fields.forEachIndexed { i, (_, t) ->
            val zero = if (t.llvm == "ptr") "null" else if (compilationContext.clrObjects) clrZero(t.llvm) else "zeroinitializer"
            f.append("  %f$i = getelementptr ${ci.llType}, ptr %this, i32 0, i32 ${i + 2}\n  store ${t.llvm} $zero, ptr %f$i\n")
        }
        // A reentrant object getter must see the zero-initialized instance. Borrow the constructor's
        // reference only during init. The caller transfers ownership into the slot on success.
        val objectSlot = globalVars["\$o\$${ci.name}"]?.slot
        if (objectSlot != null) f.append("  store ptr %this, ptr $objectSlot\n")
        f.append("  call void @init.${ci.name}(ptr %this${if (ps.isEmpty()) "" else ", " + ps.joinToString(", ")})\n")
        if (objectSlot != null) f.append("  store ptr null, ptr $objectSlot\n")
        if (excMode) f.append("  %ex = load ptr, ptr @rt_exc\n  %bad = icmp ne ptr %ex, null\n  br i1 %bad, label %drop, label %ok, !prof !1\n" +
            "drop:\n  call void ${releaseFn(Ty.Cls(ci.name))}(ptr %this)\n  ret ptr null\nok:\n")
        f.append("  ret ptr %this\n}\n\n")
        funcs.append(f)
    }

    internal fun ctorClass(e: E?): ClassInfo? {
        if (e !is CallE || e.lambda != null || e.typeArgs.isNotEmpty()) return null
        val n = (e.callee as? NameE)?.n ?: return null
        if (lookup(n) != null) return null
        if (classDecls[n]?.hasCtorBody == true || n in poly) return null
        return classes[n]
    }

    /**
     * Escape analysis: `val x = C(...)` lives on the stack when C has no reference fields and x is only
     * used as the receiver of field reads/writes or of C's methods that keep `this` local, in this block.
     */
    internal fun stackCandidate(s: VarS, stmts: List<S>, i: Int): Boolean {
        if (compilationContext.clrObjects) return false
        if (s.isVar || s.type != null) return false
        val ci = ctorClass(s.init) ?: return false
        if (ci.fields.any { it.second.isRef }) return false
        if (Uses.ofStmt(s).any { it.node.n == s.name }) return false
        val fields = ci.fields.map { it.first }.toSet()
        return Escape.allUses(stmts.subList(i + 1, stmts.size), s.name) { p, g ->
            if (p !is MemberE || p.safe) false
            else if (g is CallE && g.callee === p) g.lambda == null && ci.methods[p.n]?.takeIf { p.n !in compilationContext.methodOverloads }?.let { m ->
                keepsThis.getOrPut("${ci.name}.${p.n}") { Escape.methodKeepsThis(m, fields, ci.methods.values.map { it.sourceName }.toSet() + ci.methods.keys) }
            } == true
            else p.n in fields
        }
    }

    internal fun genStackObj(s: VarS) {
        val ci = ctorClass(s.init)!!
        val e = s.init as CallE
        if (e.args.size != ci.fields.size) fail("constructor ${ci.name} expects ${ci.fields.size} arguments")
        val vals = e.args.mapIndexed { k, a -> coerce(genExpr(a), ci.fields[k].second) }
        val slot = "%so.${tmpN++}"
        allocas.append("  $slot = alloca ${ci.llType}\n")
        initObj(ci, slot, vals)
        val l = declare(s.name, Ty.Cls(ci.name), false, false)
        emit("store ptr $slot, ptr ${l.slot}")
        stackObjects++
    }

    internal fun initObj(ci: ClassInfo, p: String, vals: List<Val>) {
        emit("store i64 1, ptr $p")
        if (compilationContext.clrObjects)
            emit("store i64 ${clrObjectId(ci.name)}, ptr ${emitT("getelementptr ${ci.llType}, ptr $p, i32 0, i32 1")}")
        else
            emit("store ptr @vt.${ci.name}, ptr ${emitT("getelementptr ${ci.llType}, ptr $p, i32 0, i32 1")}")
        vals.forEachIndexed { i, v ->
            if (ci.name in cyclic) holdCall(ci.fields[i].second, v.v, p)?.let { emit(it) }
            emit("store ${v.t.llvm} ${v.v}, ptr ${emitT("getelementptr ${ci.llType}, ptr $p, i32 0, i32 ${i + 2}")}${tbField(v.t.llvm)}")
        }
    }

    /**
     * Locals whose last use is an if/else statement are handed to both branches (Perceus "push the drop
     * into the branches"): each branch owns the reference, so a branch can move it into a field
     * (`n.prev = p`) instead of retaining it there and releasing it after the if.
     */
    internal var inheritFor: IfE? = null
    internal var inheritLocals: List<Pair<String, Local>> = emptyList()
    internal var inheritNext: List<Pair<String, Local>>? = null

    /** NameE nodes that are the last, ownership-taking use of a local: read as a move. */
    internal val moveNodes = HashSet<NameE>()

    /** Generates an expression in an ownership-taking position; a moved local is handed over without retain. */
    internal fun genArg(e: E): Val {
        if (e is NameE && e in moveNodes) {
            moveNodes.remove(e)
            val l = lookup(e.n)
            if (l != null && l.t.isRef) for (sc in scopes.reversed()) if (sc.vars[e.n] === l && sc.refs.remove(l)) {
                if (e.line != 0) line = e.line
                return Val(emitT("load ptr, ptr ${l.slot}"), l.t, true)
            }
        }
        return genExpr(e)
    }

    /** Innermost-last: (continue target, break target, scope depth at loop entry). */
    internal val loops = ArrayList<Triple<String, String, Int>>()
    /** Label of each entry in [loops]; [pendingLabel] is taken by the next loop pushed. */
    internal val loopLabels = ArrayList<String?>()
    internal var pendingLabel: String? = null
    /** Size of [argTemps] at the start of each loop: a jump out of a nested `forEach { }` releases the later ones (its receiver). */
    private val loopTemps = ArrayList<Int>()
    internal fun pushLoop(x: Triple<String, String, Int>) { loops.add(x); loopLabels.add(pendingLabel); loopTemps.add(argTemps.size); pendingLabel = null }
    internal fun popLoop() { loops.removeAt(loops.size - 1); loopLabels.removeAt(loopLabels.size - 1); loopTemps.removeAt(loopTemps.size - 1) }

    internal fun emitReturn(v0: Val) {
        if (retTy == Ty.Unit) { releaseIfOwned(v0); runFinally(0); if (term) return; releaseArgTemps(); releaseAll(); emit("ret void"); term = true; return }
        var v = coerce(v0, retTy)
        if (v.t == Ty.Nothing) return
        if (v.t.isRef) v = consume(v)
        // A finally block that throws drops the pending result: held in a scope local meanwhile, so the unwinding
        // releases it (kt3867); taken back out of the local when the finally blocks complete.
        val held = if (v.t.isRef && finStack.isNotEmpty()) declare("\$retv${tmpN++}", v.t, false, true).also { emit("store ptr ${v.v}, ptr ${it.slot}") } else null
        runFinally(0)
        if (term) return
        if (held != null) { v = Val(emitT("load ptr, ptr ${held.slot}"), v.t); emit("store ptr null, ptr ${held.slot}") }
        releaseArgTemps()
        releaseAll()
        emit("ret ${retTy.llvm} ${v.v}"); term = true
    }

    // ---------------------------------------------------------------- statements

    /** Generates a block in a new scope. With `want`, the last expression statement is the block's value. */
    internal fun genBlockBody(b: Block, want: Boolean): Val {
        scopes.add(Scope())
        val scope = scopes.last()
        inheritNext?.let { for ((n, l) in it) { scope.vars[n] = l; scope.refs.add(l) } }
        inheritNext = null
        var res = Val("", Ty.Unit)
        // Perceus: per statement, the uses of each name; a local of this block is dropped right
        // after its last use, or moved (no retain/release pair) into its last use if that use takes ownership.
        val uses = b.stmts.map { Uses.ofStmt(it) }
        val last = HashMap<String, Int>()
        uses.forEachIndexed { i, us -> for (u in us) last[u.node.n] = i }
        b.stmts.forEachIndexed { i, s ->
            if (term) return@forEachIndexed
            planReuse(s, i, uses, last, scope)
            val erased = (s as? VarS)?.let { erasedLocal(it, b.stmts, i) }
            val onStack = s is VarS && stackCandidate(s, b.stmts, i)
            val mine = ArrayList<NameE>()
            for (u in uses[i]) {
                if (!u.movable || last[u.node.n] != i || uses[i].count { it.node.n == u.node.n } != 1) continue
                val l = scope.vars[u.node.n] ?: continue
                if (l in scope.refs) { moveNodes.add(u.node); mine.add(u.node) }
            }
            if (want && i == b.stmts.lastIndex && s is ExprS) {
                line = s.line
                res = genExpr(s.e)
                if (res.t.isRef) res = consume(res)
            } else if (onStack) { line = s.line; genStackObj(s) }
            else if (s is VarS && borrowableFieldLocal(s, b.stmts, i, last)) { line = s.line; genBorrowedFieldLocal(s) } else {
                val ife = ((s as? ExprS)?.e as? IfE)?.takeIf { it.el != null }
                if (ife != null) {
                    inheritFor = ife
                    inheritLocals = last.filter { it.value == i }.keys.mapNotNull { n -> scope.vars[n]?.takeIf { it in scope.refs }?.let { n to it } }
                }
                genStmt(erased ?: s)
            }
            // `x as T` and `x!!` narrow `x` for the rest of the block, also as the value of a variable.
            if (!term) when (val e = (s as? ExprS)?.e ?: (s as? VarS)?.init) {
                is AsE -> if (!e.safe && erased == null) applyCasts(smartCasts(IsE(e.e, e.type, false).also { it.line = s.line }, true))
                is UnE -> if (e.op == UnOp.NOT_NULL) applyCasts(smartCasts(BinE(BinOp.NE, e.e, NullL()).also { it.line = s.line }, true))
                else -> {}
            }
            // So do `require(x is T)` and `requireNotNull(x)`.
            val chk = ((s as? ExprS)?.e as? CallE)?.takeIf { it.args.size == 1 }
            val chkN = (chk?.callee as? NameE)?.n
            if (!term && chk != null && chkN != null && lookup(chkN) == null && chkN !in funDecls) when (chkN) {
                "check", "require" -> applyCasts(smartCasts(chk.args[0], true))
                "checkNotNull", "requireNotNull" -> applyCasts(smartCasts(BinE(BinOp.NE, chk.args[0], NullL()).also { it.line = line }, true))
            }
            // `if (x !is T) return` narrows x for the rest of the block.
            val ifs = (s as? ExprS)?.e as? IfE
            if (!term && ifs != null && ifs.el == null && ifs.th.stmts.lastOrNull().let { it is RetS || it is JumpS || (it is ExprS && ((it.e as? CallE)?.callee as? NameE)?.n == "\$throw") })
                applyCasts(smartCasts(ifs.cond, false))
            moveNodes.removeAll(mine)
            if (!term) for ((n, li) in last) {
                if (li != i) continue
                val l = scope.vars[n] ?: continue
                if (scope.refs.remove(l)) dropLocal(l)
            }
        }
        if (!term) releaseScope(scopes.last())
        scopes.removeAt(scopes.size - 1)
        return res
    }

    /**
     * A field-read local (`val p = e.f`, or `val h = f` for a field of `this`) is borrowed (no retain and no
     * release) when it provably stays referenced by that field for its whole live range:
     *  - the base `e` is `this` or a parameter: borrowed from the caller, alive for the whole call, never
     *    reassigned, so its count is not ours to drop;
     *  - the field is a plain backing field (no custom getter or setter) of a class;
     *  - from the declaration to the statement holding the local's last use (same block), the code has no
     *    calls, allocations, lambdas, loops, returns or nested declarations: only names, literals, null and
     *    identity comparisons, `!`, `&&`, `||`, `if`, plain field reads and plain field stores (`x.g = v`);
     *  - no store in that range writes a field named `f` (any class, so aliasing of `e` does not matter),
     *    unless the stored value is the local itself: then a store into `e.f` leaves `e.f` unchanged.
     * So `e.f` holds a counted reference to the local's object from the read to the last use, and the object
     * cannot be freed: not by plain RC (its count stays >= 1) and not by the cycle collector (it is reachable
     * from `e`, which the caller holds). Under deferred RC (epoch) an object is only freed after a logged
     * decrement brings it to zero; the only decrements of it in the range would come from overwriting `e.f`,
     * which the rule excludes. See compiler/docs/borrowed-field-locals.md.
     */
    internal fun borrowableFieldLocal(s: VarS, stmts: List<S>, i: Int, last: Map<String, Int>): Boolean {
        if (s.isVar || s.type != null || !borrowFieldLocals) return false
        val (base, f) = when (val ie = s.init) {
            is MemberE -> { if (ie.safe) return false; val r = ie.recv as? NameE ?: return false; r.n to ie.n }
            is NameE -> { if (lookup(ie.n) != null) return false; "this" to ie.n }
            else -> return false
        }
        val c = clsOf(callBaseTy(base)) ?: return false
        if (!plainField(c, f)) return false
        val ft = c.fields[c.index(f)].second
        if (!ft.isRef) return false
        val end = last[s.name] ?: return false
        if (end <= i) return false
        val ctx = BorrowCtx(s.name, ft, f)
        for (k in i + 1..end) if (!ctx.safeS(stmts[k])) return false
        return true
    }
    /** Type of [n] if it is `this` of the method (`%this`) or a parameter: borrowed for the whole call, never reassigned. */
    internal fun callBaseTy(n: String): Ty? {
        val l = lookup(n) ?: return if (n == "this") owner?.let { Ty.Cls(it.name) } else null
        if (l.isVar || l.t !is Ty.Cls) return null
        return l.t.takeIf { scopes.firstOrNull()?.vars?.get(n) === l && scopes.none { l in it.refs } }
    }
    internal fun plainField(c: ClassInfo, f: String) = c.index(f) >= 0 && "\$get\$$f" !in c.methods && "\$prop\$$f" !in c.methods && "\$set\$$f" !in c.methods
    internal fun clsOf(t: Ty?) = (t as? Ty.Cls)?.let { classes[it.name] }
    internal inner class BorrowCtx(val local: String, val localTy: Ty, val f: String) {
        val nested = HashMap<String, Ty>()
        fun exprTy(e: E): Ty? = when (e) {
            is NameE -> tyOf(e.n) ?: clsOf(callBaseTy("this"))?.takeIf { thisField(e.n) }?.let { c -> c.fields[c.index(e.n)].second }
            is MemberE -> (e.recv as? NameE)?.let { clsOf(tyOf(it.n)) }?.takeIf { plainField(it, e.n) }?.let { c -> c.fields[c.index(e.n)].second }
            else -> null
        }
        fun tyOf(n: String): Ty? = if (n == local) localTy else nested[n] ?: lookup(n)?.t ?: if (n == "this") callBaseTy(n) else null
        /** `this.g` written as a bare name: a plain field of `this` (not a local, not a getter). */
        fun thisField(n: String) = lookup(n) == null && n != local && n !in nested && clsOf(callBaseTy("this"))?.let { plainField(it, n) } == true
        fun fieldOf(r: E, n: String): Boolean { val rn = (r as? NameE)?.n ?: return false; return (rn == local || rn in nested || lookup(rn) != null || rn == "this") && clsOf(tyOf(rn))?.let { plainField(it, n) } == true }
        fun keepsF(n: String, v: E) = n != f || (v as? NameE)?.n == local
        fun safeS(st: S): Boolean = when (st) {
            is ExprS -> safeE(st.e)
            // a nested local read from names and fields: its retain/release cannot drop our object, see above
            is VarS -> st.name != local && st.type == null && lookup(st.name) == null && safeE(st.init) &&
                (st.init !is NameE && st.init !is MemberE || exprTy(st.init)?.also { nested[st.name] = it } != null)
            is AssignS -> st.op == "=" && safeE(st.value) && when (val t = st.target) {
                is MemberE -> !t.safe && fieldOf(t.recv, t.n) && keepsF(t.n, st.value)
                is NameE -> thisField(t.n) && keepsF(t.n, st.value)
                else -> false
            }
            else -> false
        }
        fun safeB(b: Block?) = b == null || (b.params.isEmpty() && b.stmts.all { safeS(it) })
        fun safeE(e: E): Boolean = when (e) {
            is IntL, is BoolL, is NullL, is CharL -> true
            is NameE -> e.n == local || e.n in nested || lookup(e.n) != null || e.n == "this" || thisField(e.n)
            is MemberE -> !e.safe && fieldOf(e.recv, e.n)
            is BinE -> (e.op == BinOp.AND || e.op == BinOp.OR || e.op == BinOp.IDENT || e.op == BinOp.NOT_IDENT ||
                ((e.op == BinOp.EQ || e.op == BinOp.NE) && (e.l is NullL || e.r is NullL))) && safeE(e.l) && safeE(e.r)
            is UnE -> (e.op == UnOp.NOT && safeE(e.e)) || (e.op == UnOp.NEG && (e.e is IntL || e.e is DblL))
            is DblL -> true
            is IfE -> safeE(e.cond) && safeB(e.th) && safeB(e.el)
            else -> false
        }
    }
    internal fun genBorrowedFieldLocal(s: VarS) {
        val v = genExpr(s.init)
        if (v.owned) fail("internal: borrowed field local '${s.name}' read an owned value")
        val l = declare(s.name, v.t, false, false)
        emit("store ${v.t.llvm} ${v.v}, ptr ${l.slot}")
    }

    /**
     * `val x = v as T` with an unbounded `T` checks nothing in Kotlin, while an instance here has a concrete `T` and would check it.
     * When every use of `x` needs only the members of `Any`, the declaration to generate instead: `val x = v`. Any other use reads `x` as
     * a `T`, whose representation the checked cast gives.
     */
    private fun erasedLocal(s: VarS, stmts: List<S>, i: Int): VarS? {
        val e = s.init as? AsE ?: return null
        val key = "$instLine:${e.type.name}"
        if (s.type != null || e.type.name !in tenv || key !in TypeParamBounds.unbounded || key in compilationContext.reifiedTypeParams) return null
        if (probeType(e.e)?.let { isAny(it) } != true) return null
        val anyUses = Escape.allUses(stmts.subList(i + 1, stmts.size), s.name) { p, g ->
            p is StrL || p is MemberE && p.n in ANY_MEMBERS && g is CallE && g.callee === p ||
                p is BinE && (p.op == BinOp.EQ || p.op == BinOp.NE)
        }
        return if (anyUses) VarS(s.name, s.isVar, null, e.e, line = s.line) else null
    }

    internal fun genStmt(s: S) {
        line = s.line
        when (s) {
            is VarS -> {
                if (s.name in returnValues) return
                returnTypes[s.name]?.let { t ->
                    emit("store ${t.llvm} zeroinitializer, ptr ${declare(s.name, t, true, true).slot}")
                    return
                }
                val v0 = usedValue(if (s.type != null) argFor(s.init, resolve(s.type), true) else genArg(s.init))
                if (v0.t == Ty.Nothing) return
                // `val r = unitCall()`: a Unit local holds the `Unit$V` value.
                val declared = s.type?.let { resolve(it) } ?: v0.t
                val t = when {
                    declared == Ty.Unit -> Ty.UnitV
                    declared is Ty.ListTy && v0.t is Ty.ListTy && v0.t.unboxReads && v0.t.elem == Ty.NBox(declared.elem) -> v0.t
                    else -> declared
                }
                var v = coerce(v0, t)
                if (t.isRef) v = consume(v)
                val l = declare(s.name, t, s.isVar, true)
                l.viewOf = viewName(s.init)
                emit("store ${t.llvm} ${v.v}, ptr ${l.slot}")
            }
            is AssignS -> {
                (s.target as? NameE)?.let { returnValues[it.n] }?.let { vs -> vs.add(s.value to genArg(s.value).t); return }
                (s.target as? MemberE)?.takeIf { it.safe }?.let { t ->
                    if (t.groupedSafe && s.op != "=") {
                        BinOp.ofOrNull(s.op.dropLast(1))?.let { OP_FUNS[it] }?.let { base ->
                            val name = base + "Assign"
                            nullableOperator(t, name, opCall(name, s.value))?.let { releaseIfOwned(it); return }
                        }
                    }
                    // `a?.b = x`: neither the value nor the assignment happens when `a` is null.
                    safe(t.recv) { r ->
                        withTemps(listOf(r)) { (x) -> genStmt(AssignS(MemberE(x, t.n, false, line = t.line), s.op, s.value, line = s.line)); Val("", Ty.Unit) }
                    }
                    return
                }
                // `list += x` on a `val` calls add (or addAll for a collection): plusAssign. On a `var` it is `list = list + x`.
                if ((s.op == "+=" || s.op == "-=") && s.target !is IndexE) {
                    val lt = probeType(s.target)
                    val isVar = (s.target is NameE || s.target is MemberE) && assignable(s.target)
                    if ((lt is Ty.ListTy || isLibCollection(lt)) && !isVar) {
                        addAssign(s, lt is Ty.ListTy)
                        return
                    }
                }
                val tg = s.target
                // `a += b` on a class with `plusAssign` (member or extension) and no `plus`: `a.plusAssign(b)`.
                BinOp.ofOrNull(s.op.dropLast(1))?.let { OP_FUNS[it] }?.takeIf { s.op != "=" }?.let { base ->
                    val tt = probeType(tg)
                    fun has(n: String) = tt != null && (hasMethod(tt, n) || hasMext(n, tt) || extFuns[n]?.any { extMatches(tt, it.params[0].type, it.typeParams) } == true)
                    if ((tt is Ty.Cls || tt is Ty.Iface) && mapArgs(tt) == null && has(base + "Assign") && !has(base) || mapArgs(tt) != null && has(base + "Assign") && !assignable(tg)) {
                        releaseIfOwned(genExpr(CallE(MemberE(tg, base + "Assign", false, line = s.line), emptyList(), listOf(s.value), null, line = s.line)))
                        return
                    }
                }
                fun pure(x: E) = (x is NameE && lookup(x.n) != null) || x is IntL || (x is NameE && x.n == "this")
                if (s.op != "=" && tg is IndexE && !(pure(tg.recv) && pure(tg.idx))) {
                    // `a()[i()] += v`: receiver and index are evaluated once.
                    withTemps(listOf(genExpr(tg.recv), genExpr(tg.idx))) { (r, i) ->
                        val t2 = IndexE(r, i, line = s.line)
                        assign(t2, BinE(BinOp.of(s.op.dropLast(1)), t2, s.value, line = s.line)); Val("", Ty.Unit)
                    }
                    return
                }
                if (s.op != "=" && tg is MemberE && !pure(tg.recv) && !tg.safe) {
                    // Compound assignment evaluates the receiver once.
                    withTemps(listOf(genExpr(tg.recv))) { (x) ->
                        val t2 = MemberE(x, tg.n, false, line = s.line)
                        assign(t2, BinE(BinOp.of(s.op.dropLast(1)), t2, s.value, line = s.line)); Val("", Ty.Unit)
                    }
                    return
                }
                val value = if (s.op == "=") s.value else BinE(BinOp.of(s.op.dropLast(1)), s.target, s.value, line = s.line)
                assign(s.target, value)
            }
            is IncS -> releaseIfOwned(genExpr(PostIncE(s.target, s.op, line = s.line)))
            is WhileS -> if (s.isDo) {
                pendingLabel = s.label ?: pendingLabel
                val lc = label("do.cond"); val lb = label("do.body"); val le = label("do.end")
                startBlock(lb)
                pushLoop(Triple(lc, le, scopes.size))
                genBlockBody(s.body, false)
                startBlock(lc)
                // A do-while condition is inside the loop: `break` / `continue` in it target this loop (not so for `while`).
                val c = coerce(genExpr(s.cond), Ty.I1)
                popLoop()
                condBr(c.v, lb, le)
                startBlock(le)
            } else {
                val lc = label("while.cond"); val lb = label("while.body"); val le = label("while.end")
                val wl = s.label
                startBlock(lc)
                val c = coerce(genExpr(s.cond), Ty.I1)
                condBr(c.v, lb, le)
                startBlock(lb)
                pendingLabel = wl ?: pendingLabel
                pushLoop(Triple(lc, le, scopes.size))
                genBlockBody(s.body, false)
                popLoop()
                if (!term) br(lc)
                startBlock(le)
            }
            is ForS -> { pendingLabel = s.label; genFor(s); pendingLabel = null }
            is RetS -> {
                if (s.e == null) { if (retTy != Ty.Unit) fail("missing return value"); runFinally(0); if (!term) { releaseArgTemps(); releaseAll(); emit("ret void"); term = true } }
                else emitReturn(argFor(s.e, retTy, true))
            }
            is ExprS -> if (s.e is CallE && scopeFn(s.e, true) != null) genBlockBody(scopeFn(s.e, true)!!, false).let { }
            else if (s.e is TryE) { if (s.e.line != 0) line = s.e.line; genTry(s.e, false) } else { unusedCall = (s.e as? CallE)?.callee; releaseIfOwned(genExpr(s.e)) }
            is LocalDeclS -> fail("local declarations are only supported in function bodies")
            is JumpS -> {
                val li = if (s.label == null) loops.size - 1 else loopLabels.lastIndexOf(s.label).also { if (it < 0) fail("unknown loop label '${s.label}'") }
                val (lc, le, depth) = loops.getOrNull(li) ?: fail("'${if (s.isBreak) "break" else "continue"}' outside a loop")
                runFinally(depth)
                if (term) return
                releaseArgTemps(loopTemps[li])
                for (k in scopes.size - 1 downTo depth) releaseScope(scopes[k])
                br(if (s.isBreak) le else lc)
            }
        }
    }

    /** `collection += x` and `collection -= x` that change the list or set in place; `x` is an element or a collection. */
    private fun addAssign(s: AssignS, list: Boolean) {
        val vt = probeType(s.value)
        val add = s.op == "+="
        val elem = probeType(s.target).let { if (it is Ty.ListTy) it.elem else copiedElem(it!!) }
        // A list added to a `MutableList<List<Int>>` is an element of it.
        val element = elem != null && vt != null && (elem is Ty.ListTy || isLibCollection(elem)) && elemUpcast(vt, elem)
        val all = !element && (vt is Ty.ListTy || vt is Ty.Arr || copiesToList(vt) || isIterable(vt))
        releaseIfOwned(withTemps(listOf(genExpr(s.target))) { (target) ->
            fun change(x: E) = CallE(MemberE(target, if (add) "add" else "remove", false, line = s.line), emptyList(), listOf(x), null, line = s.line)
            if (!all) return@withTemps genExpr(change(s.value))
            val x = "\$pa${tmpN++}"
            // A copy, since the collection may be the target itself.
            val from = if (vt is Ty.ListTy && "kxListCopy" in extFuns || isIterable(vt)) CallE(MemberE(s.value, if (vt is Ty.ListTy) "kxListCopy" else "toList", false, line = s.line), emptyList(), emptyList(), null, line = s.line) else s.value
            val step = change(NameE(x, line = s.line))
            // `list -= elements` removes every occurrence.
            genStmt(ForS(x, from, Block(listOf(if (add || !list) ExprS(step, line = s.line) else WhileS(step, Block(emptyList()), line = s.line))), line = s.line))
            Val("", Ty.Unit)
        })
    }

    /** Is [target] a `var` (a local, a top-level or a member property)? */
    internal fun assignable(target: E): Boolean = when (target) {
        is NameE -> lookup(target.n)?.isVar ?: owner?.let { fieldIsVar(Ty.Cls(it.name), target.n) } ?: false
        is MemberE -> probeType(target.recv)?.let { fieldIsVar(it, target.n) } == true
        else -> true
    }

    /** Runs [f] with [target], its receiver evaluated once into a temporary when that has side effects. */
    internal fun onceRecv(target: E, f: (E) -> Val): Val =
        if (target is MemberE && (target.recv !is NameE || isTopGetter(target.recv)) && !target.safe)
            withTemps(listOf(genExpr(target.recv))) { (x) -> f(MemberE(x, target.n, false, line = target.line)) }
        // `a[i, j]++`: the receiver and every index are evaluated once, then read by `get` and written by `set`.
        else if (multiIndexGet(target)) {
            val g = target as CallE
            withTemps(listOf(genExpr((g.callee as MemberE).recv)) + g.args.map { genExpr(it) }) { xs ->
                f(CallE(MemberE(xs[0], "get", false, line = g.line), emptyList(), xs.drop(1), null, line = g.line))
            }
        } else f(target)

    /** A multi-argument index read `a.get(i, j)` (the parser's form of `a[i, j]`), assignable through `set`. */
    internal fun multiIndexGet(e: E) = e is CallE && e.args.size > 1 && e.lambda == null && (e.callee as? MemberE)?.let { it.n == "get" && !it.safe } == true

    /** A name read through a top-level property getter (may have side effects, so it is evaluated once). */
    internal fun isTopGetter(n: NameE) = lookup(n.n) == null && "\$get\$${n.n}" in funDecls &&
        !(owner != null && (owner!!.index(n.n) >= 0 || "\$prop\$${n.n}" in owner!!.methods))

    internal fun assign(target: E, value: E) {
        if (multiIndexGet(target)) {
            val g = target as CallE
            releaseIfOwned(genExpr(CallE(MemberE((g.callee as MemberE).recv, "set", false, line = g.line), emptyList(), g.args + value, null, line = g.line)))
            return
        }
        when (target) {
            is NameE -> {
                val l = lookup(target.n)
                // Inside a receiver lambda: a property of its receiver (field or setter) wins over the enclosing class's.
                if (l == null && (lookup("this")?.t as? Ty.Cls)?.let { classes[it.name] }?.let { it !== owner && (it.index(target.n) >= 0 || "\$set\$${target.n}" in it.methods) } == true)
                    return assign(MemberE(NameE("this", line = target.line), target.n, false, line = target.line), value)
                if (l == null && owner != null && (owner!!.index(target.n) >= 0 || "\$set\$${target.n}" in owner!!.methods)) return assign(MemberE(NameE("this"), target.n, false), value)
                // Inside a member extension: a property of the extension receiver (its field or setter).
                if (l == null && (lookup("\$this_ext")?.t as? Ty.Cls)?.let { classes[it.name] }?.let { it.index(target.n) >= 0 || "\$set\$${target.n}" in it.methods } == true)
                    return assign(MemberE(NameE("\$this_ext", line = target.line), target.n, false, line = target.line), value)
                if (l == null && "\$tset\$${target.n}" in funDecls) { releaseIfOwned(genNamedCall("\$tset\$${target.n}", CallE(NameE("\$tset\$${target.n}"), emptyList(), listOf(value), null, line = line))); return }
                if (l == null) fail("unknown variable '${target.n}'")
                if (!l.isVar) fail("val '${target.n}' cannot be reassigned")
                var v = coerce(argFor(value, l.t, true), l.t)
                if (l.t.isRef) {
                    v = consume(v)
                    val old = emitT("load ptr, ptr ${l.slot}")
                    emit("store ptr ${v.v}, ptr ${l.slot}")
                    release(Val(old, l.t))
                } else emit("store ${l.t.llvm} ${v.v}, ptr ${l.slot}")
            }
            is MemberE -> {
                val r = genExpr(target.recv)
                // Extension property setters: member extension `$set$x` of a receiver in scope, or top-level `ext$R$$set$x`.
                val esm = "\$set\$${target.n}"
                if (!hasMember(r.t, target.n)) {
                    if (hasMext(esm, r.t)) { releaseIfOwned(method(r, esm, CallE(NameE(esm), emptyList(), listOf(value), null, line = line))); return }
                    extFuns[esm]?.firstOrNull { extMatches(r.t, it.params[0].type, it.typeParams) }?.let { f ->
                        releaseIfOwned(withTemps(listOf(r)) { (x) -> genNamedCall(f.name, CallE(NameE(f.name), emptyList(), listOf(x, value), null, line = line)) }); return
                    }
                }
                // Interface `var` property: the abstract setter `$set$x(v)`, dispatched through the interface.
                if (r.t is Ty.Iface && ifaceDecls[(r.t).name]?.methods?.any { it.name == esm } == true) {
                    releaseIfOwned(method(r, esm, CallE(NameE(esm), emptyList(), listOf(value), null, line = line))); return
                }
                val ct = r.t as? Ty.Cls ?: fail("cannot assign to ${r.t}.${target.n}")
                val ci = classes.getValue(ct.name)
                val sm = "\$set\$${target.n}"
                if (sm in ci.methods && accessorWins(ci, sm, target.n)) {
                    releaseIfOwned(callMethod(r, ci, sm, CallE(NameE(sm), emptyList(), listOf(value), null, line = line))); releaseIfOwned(r); return
                }
                val idx = ci.index(target.n).takeIf { it >= 0 } ?: fail("no field ${target.n} in ${ct.name}")
                val ft = ci.fields[idx].second
                var v = coerce(argFor(value, ft, true), ft)
                val ptr = emitT("getelementptr ${ci.llType}, ptr ${r.v}, i32 0, i32 ${idx + 2}")
                if (ft.isRef) {
                    v = consume(v)
                    val old = emitT("load ptr, ptr $ptr${tbField("ptr")}")
                    // The CLR list and map release their elements themselves. There is no cycle collector on this target.
                    val hc = if (ci.name in cyclic && !compilationContext.clrObjects) heldColl(ft) else null
                    hc?.let { emit(holdCall(ft, v.v, r.v)!!) }
                    if (deferredRc && ci.name in cyclic && !compilationContext.clrObjects) {
                        emit("store atomic ptr ${v.v}, ptr $ptr release, align 8")
                        emit("call void @rt_gc_write_barrier(ptr ${r.v})")
                    } else emit("store ptr ${v.v}, ptr $ptr${tbField("ptr")}")
                    // before the release, so a count left at 1 makes the remaining holder a possible root
                    hc?.let { emit("call void @rt_${it}_disown(ptr $old, ptr ${r.v})") }
                    release(Val(old, ft))
                } else emit("store ${ft.llvm} ${v.v}, ptr $ptr${tbField(ft.llvm)}")
                releaseIfOwned(r)
            }
            is IndexE -> {
                // `x[i] = v` on a type without built-in indexing: an `operator fun T.set` extension call.
                if (target.recv.groupedSafe) {
                    val call = CallE(NameE("set"), emptyList(), listOf(target.idx, value), null, line = target.line)
                    nullableOperator(target.recv, "set", call)?.let { releaseIfOwned(it); return }
                }
                if (!builtinIndexable(target.recv, true)) {
                    releaseIfOwned(genExpr(CallE(MemberE(target.recv, "set", false, line = target.line), emptyList(), listOf(target.idx, value), null, line = target.line)))
                    return
                }
                val r = genExpr(target.recv)
                if (r.t is Ty.Cls || r.t is Ty.Iface) {
                    releaseIfOwned(method(r, "set", CallE(MemberE(target.recv, "set", false), emptyList(), listOf(target.idx, value), null)))
                    return
                }
                if (r.t is Ty.ListTy) {
                    val elem = r.t.elem
                    withPendingTemp(r) {
                        val i = coerce(genExpr(target.idx), Ty.I64)
                        val v = consume(coerce(withExpected(value, elem) { genArg(value) }, elem))
                        withPendingTemp(v) { listIdx(Val(r.v, r.t), i) }
                        val old = emitT("call i64 @rt_list_set(ptr ${r.v}, i64 ${i.v}, i64 ${toSlot(v)})")
                        if (elem.isRef) release(Val(fromSlot(old, elem), elem))
                    }
                    releaseIfOwned(r)
                    return
                }
                val i0 = genExpr(target.idx)
                val i = if (r.t is Ty.MapTy) i0 else coerce(i0, Ty.I64)
                when (val rt = r.t) {
                    is Ty.Arr -> {
                        val q = elemPtr(r, i)
                        val v = coerce(withExpected(value, rt.elem) { genExpr(value) }, rt.elem)
                        emit("store ${rt.elem.llvm} ${v.v}, ptr $q${tbElem(rt.elem.llvm)}")
                    }
                    is Ty.MapTy -> {
                        val v = withExpected(value, rt.v) { if (rt.v.isRef) consume(coerce(genArg(value), rt.v)) else coerce(genExpr(value), rt.v) }
                        emit("call void @rt_map_put(ptr ${r.v}, i64 ${mapKey(i0, rt)}, i64 ${toSlot(v)})")
                        releaseIfOwned(i0)
                    }
                    else -> fail("cannot index ${r.t}")
                }
                releaseIfOwned(r)
            }
            else -> fail("invalid assignment target")
        }
    }

    internal fun genFor(s: ForS) {
        val it0 = s.iter
        // The eager withIndex helper would snapshot a mutable builder. Construct the
        // IndexedValue at the start of each iteration, including on paths to continue.
        val indexed = (it0 as? CallE)?.callee as? MemberE
        if (it0 is CallE && indexed?.n == "withIndex" && !indexed.safe && it0.args.isEmpty() && it0.lambda == null &&
            probeType(indexed.recv) == Ty.SB) {
            val l = s.line
            val idx = "\$index${tmpN++}"
            val ch = "\$char${tmpN++}"
            val init = VarS(idx, true, null, IntL(0, false, line = l), line = l)
            val args = listOf(PostIncE(NameE(idx, line = l), "++", line = l), NameE(ch, line = l))
            val entry = VarS(s.name, false, null, CallE(NameE("IndexedValue", line = l), emptyList(), args, null, line = l), line = l)
            val loop = ForS(ch, indexed.recv, Block(listOf(entry) + s.body.stmts), l).also { it.label = s.label }
            genBlockBody(Block(listOf(init, loop)), false)
            return
        }
        // `for (x in C(0)..C(2))` with a user `rangeTo`: iterate over the object it returns.
        val it = if (it0 is BinE && it0.op == BinOp.RANGE && probeType(it0.l).let { t -> (t is Ty.Cls || t is Ty.Iface) && progKind(t) == null })
            CallE(MemberE(it0.l, "rangeTo", false, line = it0.line), emptyList(), listOf(it0.r), null, line = it0.line)
        else it0
        // `for (x in c)` over a class or interface with `operator fun iterator()` (hasNext/next): a while loop over the iterator.
        if (!(it is BinE && it.op in setOf(BinOp.RANGE, BinOp.UNTIL, BinOp.DOWN_TO, BinOp.STEP))) {
            val pt = probeType(it)
            jsonElements(pt)?.let { p -> return genFor(ForS(s.name, MemberE(it, p, false, line = s.line), s.body, s.line).also { f -> f.label = s.label }) }
            if (pt is Ty.MapTy && "kxEntries" in extFuns && compilationContext.mapLoops.getOrPut(s.body) { mapLoop(s) }.entryUsed)
                return genFor(ForS(s.name, CallE(MemberE(it, "kxEntries", false, line = s.line), emptyList(), emptyList(), null, line = s.line), s.body, s.line).also { f -> f.label = s.label })
            val methods = when (pt) { is Ty.Cls -> classes[pt.name]?.methods; is Ty.Iface -> ifaces[pt.name]?.methods; else -> null }
            // An `Iterator<T>` is its own iterator.
            if (methods != null && ("iterator" in methods || "hasNext" in methods && "next" in methods && "KxFunSeq" in compilationContext.libClasses)) {
                val l = s.line
                fun <X : E> mk(x: X): X = x.also { e -> e.line = l }
                fun call(r: E, n: String) = mk(CallE(mk(MemberE(r, n, false)), emptyList(), emptyList(), null))
                val tmp = "\$iter${tmpN++}"
                val next = VarS(s.name, false, null, call(mk(NameE(tmp)), "next"), line = l)
                val loop = WhileS(call(mk(NameE(tmp)), "hasNext"), Block(listOf(next) + s.body.stmts, s.body.params, s.body.paramTypes), false).also { w -> w.line = l; w.label = s.label }
                val iter = VarS(tmp, false, null, if ("iterator" in methods) call(it, "iterator") else it, line = l)
                // A generator below the sequence ends with the loop, however the loop is left.
                val rest = if (ABANDONED !in classes || !isSequence(pt) && !isIterable(pt)) loop
                    else ExprS(TryE(Block(listOf(loop)), emptyList(), Block(listOf(ExprS(mk(CallE(mk(NameE("kxCloseIter")), emptyList(), listOf(mk(NameE(tmp))), null)), line = l))), l, cleanup = true), line = l)
                genBlockBody(Block(listOf(iter, rest)), false)
                return
            }
        }
        val lc = label("for.cond"); val lb = label("for.body"); val ls = label("for.step"); val le = label("for.end")
        scopes.add(Scope())
        val rng = (if (it is BinE && it.op == BinOp.STEP) it.l else it) as? BinE
        if (rng != null && rng.op in setOf(BinOp.RANGE, BinOp.UNTIL, BinOp.DOWN_TO)) {
            // Progression: lo..hi, lo until hi, hi downTo lo, each optionally `step n` (n > 0).
            val down = rng.op == BinOp.DOWN_TO
            val lo0 = genExpr(rng.l); val hi0 = genExpr(rng.r)
            val uns = lo0.t.isUnsigned || hi0.t.isUnsigned
            val wide = lo0.t == Ty.I64 || hi0.t == Ty.I64 || lo0.t == Ty.U64 || hi0.t == Ty.U64
            val t = if (lo0.t == Ty.Char && hi0.t == Ty.Char) Ty.Char else if (uns) (if (wide) Ty.U64 else Ty.U32) else if (wide) Ty.I64 else Ty.I32
            val at = if (t == Ty.Char) Ty.I32 else t
            val lo = if (t == Ty.Char) lo0 else coerce(lo0, t); val hi = if (t == Ty.Char) hi0 else coerce(hi0, t)
            val stepV = if (it !== rng) {
                val sv = coerce(genExpr((it as BinE).r), at)
                val bad = label("step.bad"); val ok = label("step.ok")
                condBr(emitT("icmp sle ${at.llvm} ${sv.v}, 0"), bad, ok)
                startBlock(bad)
                if (excMode) throwNew("IllegalArgumentException", sbMsg("Step must be positive, was: ", coerce(sv, Ty.I64), "."))
                else { emit("call void @rt_bad_step(i64 ${coerce(sv, Ty.I64).v})"); emit("unreachable"); term = true }
                startBlock(ok)
                sv.v
            } else "1"
            val idx = declare(s.name, t, false, false)
            emit("store ${t.llvm} ${lo.v}, ptr ${idx.slot}")
            val cmp = (if (uns) "u" else "s") + when (rng.op) { BinOp.RANGE -> "le"; BinOp.UNTIL -> "lt"; else -> "ge" }
            val topTested = stepV == "1" && rng.op == BinOp.UNTIL
            if (topTested) {
                // `lo until hi`: classic top-tested counted loop (what LLVM's loop passes and vectorizer expect).
                startBlock(lc)
                condBr(emitT("icmp $cmp ${t.llvm} ${emitT("load ${t.llvm}, ptr ${idx.slot}")}, ${hi.v}"), lb, le)
            } else condBr(emitT("icmp $cmp ${t.llvm} ${lo.v}, ${hi.v}"), lb, le)
            // Inclusive last bound (lo < hi holds for `until` here, so hi - 1 cannot overflow).
            startBlock(lb)
            pushLoop(Triple(ls, le, scopes.size))
            genBlockBody(s.body, false)
            popLoop()
            startBlock(ls)
            if (stepV == "1") {
                // Unit step: canonical counted loop. The index stays within [lo, hi] before the step, so the
                // increment cannot overflow (nsw), which lets LLVM widen the index and vectorize.
                val i2 = emitT("load ${t.llvm}, ptr ${idx.slot}")
                val inc = label("for.inc")
                if (topTested) {
                    emit("store ${t.llvm} ${emitT("add ${if (uns) "nuw" else "nsw"} ${t.llvm} $i2, 1")}, ptr ${idx.slot}")
                    br(lc)
                    startBlock(le)
                } else {
                    condBr(emitT("icmp eq ${t.llvm} $i2, ${hi.v}"), le, inc)
                    startBlock(inc); emit("store ${t.llvm} ${emitT("${if (down) "sub" else "add"} ${if (uns) "nuw" else "nsw"} ${t.llvm} $i2, 1")}, ptr ${idx.slot}")
                    br(lb)
                    startBlock(le)
                }
            } else {
            val last = if (rng.op == BinOp.UNTIL) emitT("sub ${t.llvm} ${hi.v}, 1") else hi.v
            val i2 = emitT("load ${t.llvm}, ptr ${idx.slot}")
            // Remaining distance to the bound (unsigned: never overflows); stop if the next step passes it.
            val rem = if (down) emitT("sub ${t.llvm} $i2, $last") else emitT("sub ${t.llvm} $last, $i2")
            val done = if (stepV == "1") emitT("icmp eq ${t.llvm} $rem, 0") else emitT("icmp ult ${t.llvm} $rem, $stepV")
            val inc = label("for.inc")
            condBr(done, le, inc)
            startBlock(inc)
            emit("store ${t.llvm} ${emitT("${if (down) "sub" else "add"} ${t.llvm} $i2, $stepV")}, ptr ${idx.slot}")
            br(lb)
            startBlock(le)
            }
        } else {
            // Keep the original builder alive across mutations and reassignment in the body.
            val coll = genExpr(it).let { c -> if (c.t == Ty.SB) consume(c) else c }
            if (progKind(coll.t) != null) { iterProg(coll, s); scopes.removeAt(scopes.size - 1); return }
            if (coll.t is Ty.MapTy) { mapFor(coll, coll.t, s, lc, lb, ls, le); scopes.removeAt(scopes.size - 1); return }
            val view = (coll.t as? Ty.ListTy)?.takeIf { it.unboxReads }?.elem as? Ty.NBox
            val elemT = when (val ct = coll.t) { is Ty.Arr -> ct.elem; Ty.Str, Ty.SB -> Ty.Char; is Ty.ListTy -> view?.inner ?: ct.elem; else -> fail("cannot iterate over ${coll.t}") }
            val arr = coll.t as? Ty.Arr
            // An owned collection (`for (x in listOf(1))`) is also held by the loop's scope: a return or throw out
            // of the body releases it (kt66017); the normal exit releases it below.
            if (coll.owned && coll.t.isRef) declare("\$coll${tmpN++}", coll.t, false, true).let { emit("store ptr ${coll.v}, ptr ${it.slot}") }
            val idx = "%l.idx.${tmpN++}"
            allocas.append("  $idx = alloca i64\n")
            emit("store i64 0, ptr $idx")
            val v = declare(s.name, elemT, false, false)
            val data = if (arr != null) emitT("getelementptr i8, ptr ${coll.v}, i64 8") else ""
            val len = if (arr != null) emitT("load i64, ptr ${coll.v}${tbLen()}") else if (coll.t == Ty.Str) libcCall("strlen", listOf(coll.v)) else ""
            val initialSize = if (coll.t is Ty.ListTy) emitT("call i64 @rt_list_size(ptr ${coll.v})") else null
            startBlock(lc)
            val i = emitT("load i64, ptr $idx")
            val n = when {
                len != "" -> len
                coll.t == Ty.SB -> emitT("call i64 @rt_sb_len(ptr ${coll.v})")
                else -> emitT("call i64 @rt_list_size(ptr ${coll.v})")
            }
            condBr(emitT("icmp slt i64 $i, $n"), lb, le)
            startBlock(lb)
            // Check for a structural size change when next() would be called. Merely
            // replacing an element does not invalidate a list iterator.
            if (initialSize != null) {
                val next = label("for.next")
                val changed = label("for.modified")
                condBr(emitT("icmp ne i64 $n, $initialSize"), changed, next)
                startBlock(changed)
                if (excMode) throwNew("ConcurrentModificationException", Val("null", Ty.Str))
                else {
                    emit("call void @rt_panic(ptr ${cstr("ConcurrentModificationException")})")
                    emit("unreachable")
                    term = true
                }
                startBlock(next)
            }
            val e = if (arr != null) emitT("load ${elemT.llvm}, ptr ${emitT("getelementptr ${elemT.llvm}, ptr $data, i64 $i")}${tbElem(elemT.llvm)}")
            else if (coll.t == Ty.SB) byteChar(emitT("call i32 @rt_sb_byte(ptr ${coll.v}, i64 $i)"))
            else if (coll.t == Ty.Str) strChar(emitT("getelementptr i8, ptr ${coll.v}, i64 $i"))
            else {
                val slot = emitT("call i64 @rt_list_get(ptr ${coll.v}, i64 $i)")
                if (view == null) fromSlot(slot, elemT) else genNonNull(Val(fromSlot(slot, view), view)).v
            }
            emit("store ${elemT.llvm} $e, ptr ${v.slot}")
            pushLoop(Triple(ls, le, scopes.size))
            genBlockBody(s.body, false)
            popLoop()
            startBlock(ls)
            emit("store i64 ${emitT("add i64 ${emitT("load i64, ptr $idx")}, 1")}, ptr $idx")
            br(lc)
            startBlock(le)
            releaseIfOwned(coll)
        }
        scopes.removeAt(scopes.size - 1)
    }

    /**
     * `for (x in p)` over a progression value: `var n = p.first; var go = !p.isEmpty()
     * while (go) { val x = n; if (x == p.last) go = false else n = x + p.step; body }` (never steps past `last`).
     */
    internal fun iterProg(v: Val, s: ForS) {
        val ln = s.line
        fun <T : E> T.l(): T = also { x -> x.line = ln }
        fun <T : S> T.l(): T = also { x -> x.line = ln }
        withTemps(listOf(v)) { (p) ->
            val n = "\$n${tmpN++}"; val go = "\$go${tmpN++}"
            val mem = { f: String -> MemberE(p, f, false).l() }
            genStmt(VarS(n, true, null, mem("first")).l())
            genStmt(VarS(go, true, null, UnE(UnOp.NOT, CallE(mem("isEmpty"), emptyList(), emptyList(), null).l()).l()).l())
            val adv = ExprS(IfE(BinE(BinOp.EQ, NameE(s.name).l(), mem("last")).l(),
                Block(listOf(AssignS(NameE(go).l(), "=", BoolL(false).l()).l())),
                Block(listOf(AssignS(NameE(n).l(), "=", BinE(BinOp.PLUS, NameE(s.name).l(), mem("step")).l()).l()))).l()).l()
            genStmt(WhileS(NameE(go).l(), Block(listOf(VarS(s.name, false, null, NameE(n).l()).l(), adv) + s.body.stmts)).l())
            Val("", Ty.Unit)
        }
    }

    // ---------------------------------------------------------------- expressions

    internal fun flatten(e: E): String? = when (e) {
        is NameE -> if (lookup(e.n) == null) e.n else null
        is MemberE -> flatten(e.recv)?.let { "$it.${e.n}" }
        else -> null
    }

    internal fun genExpr(e: E): Val {
        if (e.line != 0) line = e.line
        return when (e) {
            is IntL -> expectedTails.lastOrNull { it.first === e }?.second.takeIf { !e.unsigned && (it == Ty.I64 || it == Ty.I8) }?.let { Val("${e.v}", it) } ?: when {
                e.unsigned -> if (e.long || e.v !in 0L..0xFFFF_FFFFL) Val("${e.v}", Ty.U64) else Val("${e.v.toInt()}", Ty.U32)
                e.long || e.v !in Int.MIN_VALUE..Int.MAX_VALUE -> Val("${e.v}", Ty.I64)
                else -> Val("${e.v}", Ty.I32)
            }
            is PostIncE -> {
                (e.target as? MemberE)?.takeIf { it.safe }?.let { t ->
                    return safe(t.recv) { r -> withTemps(listOf(r)) { (x) -> genExpr(PostIncE(MemberE(x, t.n, false, line = t.line), e.op, line = e.line)) } }
                }
                val pre = e.op.startsWith("pre")
                val w16 = e.op.endsWith("s16") // Short variable: the new value wraps at 16 bits
                val op = e.op.removePrefix("pre").removeSuffix("s16")
                val mname = if (op == "++") "inc" else "dec"
                val indexed = e.target as? IndexE
                val operand = if (indexed != null && indexed.groupedSafe && indexed.recv is MemberE)
                    IndexE(MemberE(indexed.recv.recv, indexed.recv.n, indexed.recv.safe, line = indexed.recv.line).also {
                        it.groupedSafe = true
                    }, indexed.idx, line = indexed.line)
                else e.target
                onceRecv(operand) { tg ->
                    // A reference read is borrowed from the variable/property; `assign` below releases that slot's
                    // value, which freed the old object while `x++` still returned it (use-after-free: `val old = c++`
                    // printed a reused object, and --leak-check aborted with "freed into the wrong region").
                    // Own it for the temp so the postfix result outlives the reassignment.
                    val old = genExpr(tg).let { v -> if (v.t.isRef && !v.owned) { retain(v.v, v.t); Val(v.v, v.t, true) } else v }
                    // `operator fun inc()/dec()` (member, or an extension on the operand type).
                    val custom = (old.t as? Ty.Cls)?.let { hasMethod(it, mname) } == true ||
                        extFuns[mname]?.any { extMatches(old.t, it.params[0].type, it.typeParams) } == true
                    if (!custom && old.t.llvm == "ptr" && old.t !is Ty.NBox) fail("$op on ${old.t}")
                    // The getter runs once for the old value; prefix forms read the property again for the result.
                    withTemps(listOf(old)) { (x) ->
                        x.groupedSafe = e.target.groupedSafe
                        val savedIv = incViaExt; incViaExt = custom
                        val nv = (if (custom) CallE(MemberE(x, mname, false, line = e.line), emptyList(), emptyList(), null)
                            else BinE(if (op == "++") BinOp.PLUS else BinOp.MINUS, x, IntL(1, false), line = e.line).let { b -> if (w16) CallE(MemberE(b, "toShort", false, line = e.line), emptyList(), emptyList(), null) else b }).also { it.line = e.line }
                        // onceRecv has already saved the receiver and indices. A prefix expression
                        // reads back the stored value even if the setter transformed it.
                        try { assign(tg, nv) } finally { incViaExt = savedIv }
                        genExpr(if (pre) tg else x)
                    }
                }
            }
            is DblL -> Val("0x" + e.v.toRawBits().toULong().toString(16).uppercase().padStart(16, '0'), if (e.f32) Ty.F32 else Ty.F64)
            is BoolL -> Val(if (e.v) "true" else "false", Ty.I1)
            is CharL -> Val("${e.v}", Ty.Char)
            is NullL -> Val("null", Ty.RawPtr)
            is StrL -> genTemplate(e)
            is NameE -> {
                val l = lookup(e.n)
                when {
                    l != null && l.t == Ty.Args -> Val("null", Ty.Args)
                    l != null -> Val(emitT("load ${l.t.llvm}, ptr ${l.slot}"), l.t)
                    e.n == "this" && owner != null -> Val("%this", Ty.Cls(owner!!.name))
                    // The enclosing class instance even where a receiver lambda's `this` parameter shadows it.
                    e.n == "\$self" && owner != null -> Val("%this", Ty.Cls(owner!!.name))
                    // In a member extension the extension receiver's members win over the dispatch receiver's.
                    extRecvHas(e.n, false) -> property(genExpr(NameE("\$this_ext", line = e.line)), e.n)
                    owner != null && (owner!!.index(e.n) >= 0 || "\$prop\$${e.n}" in owner!!.methods) -> narrowed(e, e.n, property(Val("%this", Ty.Cls(owner!!.name)), e.n))
                    e.n in CONSTS -> Val("${CONSTS.getValue(e.n)}", Ty.I32)
                    // The `Unit` object as a value (`return Unit`, `else -> Unit`).
                    e.n == "Unit" && "Unit" !in classes -> Val("", Ty.Unit)
                    "\$get\$${e.n}" in sigs -> genNamedCall("\$get\$${e.n}", CallE(NameE("\$get\$${e.n}"), emptyList(), emptyList(), null, line = e.line))
                    // A class name as a value is its companion object (`val r: Random = Random`).
                    prog.companions[e.n] != null -> genExpr(NameE(prog.companions.getValue(e.n).first, line = e.line))
                    // Implicit receiver of a top-level extension function.
                    else -> ofReceiver { MemberE(it, e.n, false, line = e.line) } ?: if (lookup("this") != null) narrowed(e, e.n, property(genExpr(NameE("this", line = e.line)), e.n)) else fail("unknown name '${e.n}'")
                }
            }
            // `if (c) emptySet() else map.keys` of type `Set`: the keys are a list here.
            is MemberE -> genMember(e).let { if (e.safe) it else narrowed(e, e.n, it) }.let { v -> if (v.t is Ty.ListTy) expectedTails.lastOrNull { it.first === e }?.let { coerce(v, it.second) } ?: v else v }
            is LambdaE -> expectedLambdas.lastOrNull { it.first === e }?.let { argFor(e, it.second) } ?: genLambda(e, null, null)
            is NamedE -> fail("named arguments are not supported")
            is IsE -> { val v = genExpr(e.e); val r = isCheck(v, e.type); releaseIfOwned(v); Val(if (e.neg) emitT("xor i1 $r, true") else r, Ty.I1) }
            is AsE -> genAs(e)
            is CallE -> genCall(e)
            is IndexE -> {
                nullableOperator(e.recv, "get", opCall("get", e.idx))?.let { return it }
                if (!builtinIndexable(e.recv, false)) return genExpr(CallE(MemberE(e.recv, "get", false, line = e.line), emptyList(), listOf(e.idx), null, line = e.line))
                val r = genExpr(e.recv)
                if (r.t is Ty.Cls || r.t is Ty.Iface) return method(r, "get", opCall("get", e.idx))
                val i0 = withPendingTemp(r) { genExpr(e.idx) }
                val i = if (r.t is Ty.MapTy) i0 else coerce(i0, Ty.I64)
                val res = when (val rt = r.t) {
                    is Ty.Arr -> Val(emitT("load ${rt.elem.llvm}, ptr ${elemPtr(r, i)}${tbElem(rt.elem.llvm)}"), rt.elem)
                    is Ty.MapTy -> mapGet(r, rt, mapKey(i0, rt), e === nonNullGet).also { releaseIfOwned(i0) }
                    Ty.Str -> { strIndex(r, i); Val(strChar(emitT("getelementptr i8, ptr ${r.v}, i64 ${i.v}")), Ty.Char) }
                    is Ty.ListTy -> {
                        listIdx(r, i)
                        val item = Val(fromSlot(emitT("call i64 @rt_list_get(ptr ${r.v}, i64 ${i.v})"), rt.elem), rt.elem)
                        if (rt.unboxReads) withPendingTemp(r) { genNonNull(item) } else item
                    }
                    Ty.Args -> indexArgv(i)
                    else -> fail("cannot index ${r.t}")
                }
                if (r.owned) { val o = consume(res); releaseIfOwned(r); o } else res
            }
            is BinE -> genBin(e)
            is UnE -> {
                if (e.op == UnOp.CLASS_LIT) return classLiteral(e.e)
                if (e.op == UnOp.REF) return genRef(e, if (e.e is NullL) null else e.e, e.ref!!)
                if (e.op == UnOp.NOT_NULL) nonNullGet = e.e
                val v = genExpr(e.e)
                if (e.op == UnOp.NOT_NULL) return genNonNull(v)
                if (v.t is Ty.Cls || v.t is Ty.Iface) return method(v, when (e.op) { UnOp.NEG -> "unaryMinus"; UnOp.PLUS -> "unaryPlus"; else -> "not" }, opCall("", null))
                when (e.op) {
                    UnOp.NOT -> if (v.t == Ty.Str || v.t is Ty.ListTy || v.t is Ty.MapTy) method(v, "not", opCall("", null)) else Val(emitT("xor i1 ${coerce(v, Ty.I1).v}, true"), Ty.I1)
                    UnOp.PLUS -> if (v.t.isNum) coerce(v, if (v.t == Ty.I8) Ty.I32 else v.t) else method(v, "unaryPlus", opCall("", null))
                    UnOp.NEG -> when {
                        v.t.isFp -> Val(emitT("fneg ${v.t.llvm} ${v.v}"), v.t)
                        v.t.isInt -> { val w = coerce(v, if (v.t == Ty.I8) Ty.I32 else v.t); Val(emitT("sub ${w.t.llvm} 0, ${w.v}"), w.t) }
                        else -> method(v, "unaryMinus", opCall("", null))
                    }
                    else -> fail("unknown unary ${e.op}")
                }
            }
            is IfE -> commonType(listOfNotNull(e.th, e.el).takeIf { e.el != null && expected.none { x -> x.first === tailOf(e.th) } } ?: emptyList()) { smartCasts(e.cond, it == 0) }
                ?.let { t -> withExpected(e, t) { genIf(e) } } ?: genIf(e)
            is WhenE -> if (returnLocal(e).let { it != null && it !in returnTypes }) genByReturnLocal(e) else commonType(e.branches.map { it.body }.takeIf { l -> l.none { x -> expected.any { it.first === tailOf(x) } } } ?: emptyList()) { branchCasts(e, it) }
                ?.let { t -> withExpected(e, t) { genWhen(e) } } ?: genWhen(e)
            is TryE -> genTry(e, true)
        }
    }

    internal fun genIf(e: IfE): Val {
        run {
                val inh = if (e === inheritFor) inheritLocals else emptyList()
                if (e === inheritFor) { inheritFor = null; inheritLocals = emptyList() }
                val c = coerce(genExpr(e.cond), Ty.I1)
                if (inh.isNotEmpty()) for (sc in scopes.reversed()) for ((_, l) in inh) sc.refs.remove(l)
                val lt = label("if.then"); val lf = label("if.else"); val le = label("if.end")
                condBr(c.v, lt, lf)
                val res = ArrayList<Pair<Val, String>>()
                startBlock(lt)
                if (inh.isNotEmpty()) inheritNext = inh
                scopes.add(Scope()); applyCasts(smartCasts(e.cond, true))
                val a = try { genBlockBody(e.th, e.el != null) } finally { scopes.removeAt(scopes.size - 1) }
                if (!term) { res.add(a to cur); br(le) }
                startBlock(lf)
                if (inh.isNotEmpty()) inheritNext = inh
                scopes.add(Scope()); applyCasts(smartCasts(e.cond, false))
                val b = try { if (e.el != null) genBlockBody(e.el, true) else Val("", Ty.Unit) } finally { scopes.removeAt(scopes.size - 1) }
                if (!term) { res.add(b to cur); br(le) }
                startBlock(le)
                return merge(res, e.el != null)
            }
    }

    // ---------------------------------------------------------------- exceptions
    //
    // With the prelude's exception classes present (a program using `try`), exceptions are objects: `throw` stores
    // the exception in @rt_exc and unwinds; every call that may throw is followed by a check of @rt_exc. Unwinding
    // releases the scopes' references up to the innermost `try` (then dispatches to its catch clauses) or the whole
    // function (then returns a dummy value to the caller, which unwinds in turn). Uncaught exceptions are reported
    // by main. Without `try`, `throw` terminates the program directly (no checks).

    internal val excMode by lazy { "Throwable" in classDecls }
    /** Innermost-last: (catch dispatch label, scope depth at `try` entry). */
    internal val tryStack = ArrayList<Pair<String, Int>>()
    /** Innermost-last: `finally` blocks of the enclosing `try`s with the scope depth at their `try`. */
    internal val finStack = ArrayList<Pair<Block, Int>>()

    /** Runs the `finally` blocks of the `try`s entered at scope depth >= [depth] (a jump or return leaving them). */
    internal fun runFinally(depth: Int) {
        val saved = ArrayList(finStack); val savedTry = ArrayList(tryStack)
        try {
            while (finStack.isNotEmpty() && finStack.last().second >= depth && !term) {
                val (f, d) = finStack.removeAt(finStack.size - 1)
                // An exception thrown by the finally block leaves its try (no catch clause or finally of it applies).
                while (tryStack.isNotEmpty() && tryStack.last().second >= d) tryStack.removeAt(tryStack.size - 1)
                genBlockBody(f, false)
            }
        } finally { finStack.clear(); finStack.addAll(saved); tryStack.clear(); tryStack.addAll(savedTry) }
    }

    /** Exception constructors may omit the message (passed as null). */
    /** Arguments of the constructor of a library exception, the missing ones added; `Exception(cause)` has the text of its cause as message. */
    internal fun excArgs(cls: String, args: List<E>): List<E> {
        if (cls !in PRELUDE_EXCEPTIONS) return args
        val n = classDecls[cls]?.ctorParams?.size ?: 1
        val cause = args.singleOrNull()?.takeIf { n == 2 && it is NameE && "Throwable" in ((probeType(it) as? Ty.Cls)?.let { t -> classes.getValue(t.name).ancestors + t.name }.orEmpty()) }
        if (cause != null) return listOf(CallE(MemberE(cause, "toString", false, line = cause.line), emptyList(), emptyList(), null, line = cause.line), cause)
        return args + List(maxOf(n - args.size, 0)) { NullL() }
    }

    internal fun emitDefaultRet() {
        emit(when (retTy.llvm) { "void" -> "ret void"; "ptr" -> "ret ptr null"; "double" -> "ret double 0.0"; "float" -> "ret float 0.0"; "i1" -> "ret i1 false"; else -> "ret ${retTy.llvm} 0" })
        term = true
    }

    /** Leaves the current code position with the pending exception: to the innermost catch dispatch or the caller. */
    internal fun unwind() {
        // Owned arguments already evaluated for a call whose later argument throws (pushed outside the target try).
        // Only temps of the function being emitted (lambdas and instances may be generated while arguments are evaluated).
        for (k in argTemps.size - 1 downTo 0) argTemps[k].let { (v, d, b) -> if (b === body && d >= tryStack.size) releaseIfOwned(v) }
        val t = tryStack.lastOrNull()
        if (t != null) {
            for (k in scopes.size - 1 downTo t.second) releaseScope(scopes[k])
            br(t.first)
        } else { releaseAll(); emitDefaultRet() }
    }

    /** Evaluated call arguments not yet passed, with the try depth at evaluation; see [unwind]. */
    internal val argTemps = ArrayList<Triple<Val, Int, StringBuilder>>()

    /** Keep an owned temporary live until its normal transfer or release, including on abrupt exits. */
    internal inline fun <T> withPendingTemp(v: Val, block: () -> T): T {
        if (!v.owned || !v.t.isRef) return block()
        argTemps.add(Triple(v, tryStack.size, body))
        try { return block() } finally { argTemps.removeAt(argTemps.lastIndex) }
    }

    /** Evaluates [n] call arguments left to right; a throwing argument releases the owned ones before it. */
    internal fun evalArgs(n: Int, f: (Int) -> Val): List<Val> {
        val base = argTemps.size; val out = ArrayList<Val>()
        try {
            for (i in 0 until n) { val v = f(i); out.add(v); argTemps.add(Triple(v, tryStack.size, body)) }
        } finally { while (argTemps.size > base) argTemps.removeAt(argTemps.size - 1) }
        return out
    }

    /** After a call that may throw: unwinds if an exception is pending. */
    /** [inFlight]: owned temporaries the caller releases after the call (e.g. a receiver); released here when unwinding. */
    internal fun afterCall(inFlight: List<Val> = emptyList()) {
        if (!excMode || term) return
        val e = emitT("load ptr, ptr @rt_exc")
        val lu = label("exc.unwind"); val lc = label("exc.cont")
        emit("br i1 ${emitT("icmp ne ptr $e, null")}, label %$lu, label %$lc, !prof !1"); term = true
        startBlock(lu)
        inFlight.forEach { releaseIfOwned(it) }
        unwind()
        startBlock(lc)
    }

    internal fun throwValue(v0: Val) {
        val t = v0.t as? Ty.Cls
        if (t == null || "Throwable" !in subclassesOf("Throwable").let { _ -> classes.getValue(t.name).ancestors + t.name }) fail("can only throw Throwable objects, found ${v0.t}")
        val v = consume(v0)
        emit("store ptr ${v.v}, ptr @rt_exc")
        unwind()
    }

    /** `throw Cls(msg)` for a computed message value. */
    internal fun throwNew(cls: String, msg: Val) {
        withTemps(listOf(msg)) { (m) -> throwValue(genNamedCall(cls, CallE(NameE(cls), emptyList(), listOf(m), null))); Val("undef", Ty.Nothing) }
        neverReturns()  // releasing an owned message started a block after the throw
    }

    /** Throws for index [i] of [r], which has [len] elements. A temporary `r` has no owner that unwinding would release. */
    private fun throwOutOfBounds(cls: String, r: Val, i: Val, len: String) {
        val msg = sbMsg("Index ", Val(i.v, Ty.I64), " out of bounds for length ", Val(len, Ty.I64))
        withPendingTemp(r) { throwNew(cls, msg) }
    }

    /** A string built from literal parts and values (for runtime error messages). */
    internal fun sbMsg(vararg parts: Any): Val {
        val sb = emitT("call ptr @rt_sb_new()")
        for (x in parts) if (x is String) emit("call void @rt_sb_str(ptr $sb, ptr ${cstr(x)})") else appendVal("rt_sb_", "ptr $sb, ", x as Val)
        return Val(emitT("call ptr @rt_sb_done(ptr $sb)"), Ty.Str, true)
    }

    /**
     * `s[i]` on a String. Storage is UTF-8 bytes, so the length is `strlen` (not UTF-16 code units).
     * An index outside `0 until strlen` is undefined in LLVM: throw IndexOutOfBoundsException when the
     * program has exceptions, otherwise call `rt_oob`, the same as an array index.
     */
    internal fun strIndex(r: Val, i: Val) {
        val len = libcCall("strlen", listOf(r.v))
        val ok = label("sidx.ok"); val bad = label("sidx.bad")
        emit("br i1 ${emitT("icmp ult i64 ${i.v}, $len")}, label %$ok, label %$bad, !prof !0"); term = true
        startBlock(bad)
        if (excMode) throwOutOfBounds("IndexOutOfBoundsException", r, i, len)
        else { emit("call void @rt_oob(i64 ${i.v}, i64 $len)"); emit("unreachable"); term = true }
        startBlock(ok)
    }

    /** With catchable exceptions, list indexing checks bounds here (IndexOutOfBoundsException) instead of in the runtime. */
    internal fun listIdx(r: Val, i: Val) {
        if (!excMode) return
        val n = emitT("call i64 @rt_list_size(ptr ${r.v})")
        val bad = label("lidx.bad"); val ok = label("lidx.ok")
        emit("br i1 ${emitT("icmp ult i64 ${i.v}, $n")}, label %$ok, label %$bad, !prof !0"); term = true
        startBlock(bad)
        throwOutOfBounds("IndexOutOfBoundsException", r, i, n)
        startBlock(ok)
    }

    internal fun genTry(e: TryE, want: Boolean): Val {
        val handler = label("try.catch"); val le = label("try.end")
        val finLabel = if (e.fin != null) label("try.fin") else null
        val depth = scopes.size
        val res = ArrayList<Pair<Val, String>>()
        tryStack.add(handler to depth)
        e.fin?.let { finStack.add(it to depth) }
        val v = genBlockBody(e.body, want)
        tryStack.removeAt(tryStack.size - 1)
        if (e.fin != null) finStack.removeAt(finStack.size - 1)
        if (!term) {
            e.fin?.let { genBlockBody(it, false) }
            if (!term) { res.add(v to cur); br(le) }
        }
        startBlock(handler)
        for (c in e.catches) {
            val ct = resolve(c.type) as? Ty.Cls ?: fail("catch needs an exception class, found ${c.type}")
            if ("Throwable" !in classes.getValue(ct.name).ancestors + ct.name) fail("catch needs a Throwable subclass, found ${ct.name}")
            val exc = emitT("load ptr, ptr @rt_exc")
            val lm = label("catch.match"); val ln = label("catch.next")
            var hit = isInstance(exc, ct.name)
            // `catch (e: Throwable)` does not stop a non-local return or the end of an abandoned generator.
            if (ct.name == "Throwable") for (x in listOf(NON_LOCAL, ABANDONED)) if (x in classes)
                hit = emitT("and i1 $hit, ${emitT("xor i1 ${isInstance(exc, x)}, true")}")
            condBr(hit, lm, ln)
            startBlock(lm)
            emit("store ptr null, ptr @rt_exc")
            e.fin?.let { finStack.add(it to depth) }
            finLabel?.let { tryStack.add(it to depth) }
            scopes.add(Scope())
            val l = declare(c.name, ct, false, true)
            emit("store ptr $exc, ptr ${l.slot}")
            val cv = genBlockBody(c.body, want)
            if (!term) releaseScope(scopes.last())
            scopes.removeAt(scopes.size - 1)
            if (e.fin != null) { finStack.removeAt(finStack.size - 1); tryStack.removeAt(tryStack.size - 1) }
            if (!term) {
                e.fin?.let { genBlockBody(it, false) }
                if (!term) { res.add(cv to cur); br(le) }
            }
            startBlock(ln)
        }
        // No clause matched (or a catch clause threw): run `finally` with the exception set aside, then keep unwinding.
        e.fin?.let { f ->
            startBlock(finLabel!!)
            // Kotlin does not run the `finally` blocks of a generator that is never resumed again.
            if (inCoroutine && !e.cleanup && ABANDONED in classes) {
                val skip = label("fin.skip"); val run = label("fin.run")
                condBr(isInstance(emitT("load ptr, ptr @rt_exc"), ABANDONED), skip, run)
                startBlock(skip); unwind()
                startBlock(run)
            }
            // Held in a scope local: a finally block that returns, jumps or throws drops the exception (finally7).
            val held = declare("\$fexc${tmpN++}", Ty.Cls("Throwable"), false, true)
            emit("store ptr ${emitT("load ptr, ptr @rt_exc")}, ptr ${held.slot}")
            emit("store ptr null, ptr @rt_exc")
            genBlockBody(f, false)
            if (!term) { emit("store ptr ${emitT("load ptr, ptr ${held.slot}")}, ptr @rt_exc"); emit("store ptr null, ptr ${held.slot}") }
        }
        if (!term) unwind()
        startBlock(le)
        if (!want) return Val("", Ty.Unit)
        return merge(res, true)
    }

    /** @k.uncaught: reports a pending exception like the JVM ("Exception in thread "main" <class>: <message>") and exits. */
    internal fun genUncaught() {
        if (compilationContext.clrExceptions) {
            // Drop the pending root before the real CLR throw so logical cleanup does not
            // observe it, then let the runtime copy message/cause and release the record.
            funcs.append("define internal void @k.uncaught() {\nentry:\n  %e = load ptr, ptr @rt_exc\n  %z = icmp eq ptr %e, null\n  br i1 %z, label %none, label %some\n")
            funcs.append("none:\n  ret void\nsome:\n  store ptr null, ptr @rt_exc\n  call void @rt_exc_throw(ptr %e)\n  unreachable\n}\n\n")
            return
        }
        val f = StringBuilder("define internal void @k.uncaught() {\nentry:\n  %e = load ptr, ptr @rt_exc\n  %z = icmp eq ptr %e, null\n  br i1 %z, label %none, label %some\n")
        f.append("none:\n  ret void\nsome:\n  %vt = getelementptr i8, ptr %e, i64 8\n  %v = load ptr, ptr %vt\n")
        val getter = slots.indexOf("\$prop\$message")
        // An overridden `message` is computed: its getter runs like any other code, with no exception pending.
        if (getter >= 0) f.append("  store ptr null, ptr @rt_exc\n  %gp = getelementptr ptr, ptr %v, i64 ${getter + VT_HEADER}\n  %g = load ptr, ptr %gp\n  %m = call ptr %g(ptr %e)\n")
        else f.append("  %mp = getelementptr i8, ptr %e, i64 ${8 + llvmTarget.ptrBytes}\n  %m = load ptr, ptr %mp\n")
        val subs = subclassesOf("Throwable")
        subs.forEachIndexed { i, x ->
            val qn = exceptionName(x)
            f.append("  %c$i = icmp eq ptr %v, @vt.$x\n  br i1 %c$i, label %is$i, label %not$i\nis$i:\n  call void @rt_throw(ptr ${cstr(qn)}, ptr %m)\n  unreachable\nnot$i:\n")
        }
        f.append("  call void @rt_throw(ptr ${cstr("kotlin.Throwable")}, ptr %m)\n  unreachable\n}\n\n")
        funcs.append(f)
    }

    /** Joins branch results with a phi when every live branch produced a value of the same type. */
    internal fun merge(res: List<Pair<Val, String>>, exhaustive: Boolean): Val {
        if (res.isEmpty()) { emit("unreachable"); term = true; return Val("undef", Ty.Nothing) }
        // A `null` branch takes the type of the other (reference) branches.
        val typed = res.filter { it.first.v != "null" }.ifEmpty { res }
        var t = typed[0].first.t
        if (exhaustive && typed.size < res.size && typed.all { it.first.t == t }) {
            // `if (c) f() else null` with a Unit `f`: a `Unit?`, as for a safe call.
            if (t == Ty.Unit || t == Ty.UnitV)
                return Val(emitT("phi ptr " + res.joinToString(", ") { "[ ${if (it.first.v == "null") "null" else "@rt_unit_sentinel"}, %${it.second} ]" }), Ty.NBox(Ty.UnitV))
            // Boxing a primitive needs the `Any` support.
            if ("Any" !in ifaces && t != Ty.Str && boxName(t) != null) throw NeedAny()
        }
        // `if (c) 5 else null`: a primitive and a null branch make an `Int?` (boxed after the join).
        if (exhaustive && res.size > 1 && res.any { it.first.v == "null" } && typed.all { it.first.t == t && it.first.v != "null" } && canBox(t)) {
            val isNull = emitT("phi i1 " + res.joinToString(", ") { "[ ${it.first.v == "null"}, %${it.second} ]" })
            val raw = emitT("phi ${t.llvm} " + res.joinToString(", ") { "[ ${if (it.first.v == "null") "undef" else it.first.v}, %${it.second} ]" })
            val from = cur; val lb = label("nbox.box"); val lj = label("nbox.join")
            condBr(isNull, lj, lb)
            startBlock(lb)
            val bx = coerce(Val(raw, t), Ty.NBox(t)); val bEnd = cur
            br(lj)
            startBlock(lj)
            return Val(emitT("phi ptr [ null, %$from ], [ ${bx.v}, %$bEnd ]"), Ty.NBox(t), true)
        }
        // `if (c) x else 5` with `x: Int?`: an `Int?`.
        (typed.firstOrNull { it.first.t is Ty.NBox }?.first?.t as? Ty.NBox)?.let { nb ->
            if (exhaustive && canBox(nb.inner) && typed.any { it.first.t != nb } && typed.all { it.first.t == nb || it.first.t == nb.inner })
                return mergeAs(res.map { (v, l) -> (if (v.v == "null") Val("null", nb) else v) to l }, nb) { coerce(it, nb) }
        }
        if (exhaustive && typed.any { it.first.t != t }) commonIface(typed.map { it.first.t })?.let { t = it }
        if (exhaustive && res.size > 1 && res.none { it.first.v == "null" } && res.any { it.first.t != t } && "Any" in ifaces &&
            res.all { (v, _) -> v.t is Ty.Cls || v.t is Ty.Iface || (v.t !is Ty.NBox && anyBoxName(v.t) != null) } &&
            !res.all { (v, _) -> (t is Ty.Iface || t is Ty.Cls) && fits(v.t, t) }) return mergeAsAny(res)
        val mixed = exhaustive && "Any" !in ifaces && typed.none { it.first.t.llvm == "void" || it.first.t == Ty.UnitV } && typed.any { it.first.t != t }
        if (!exhaustive || t == Ty.Unit || res.any { it.first.t != t && !(it.first.v == "null" && t.llvm == "ptr") && !((t is Ty.Iface || t is Ty.Cls) && (it.first.t is Ty.Cls || it.first.t is Ty.Iface) && fits(it.first.t, t)) }) {
            val owned = res.filter { (v, _) -> v.t.isRef && v.owned }
            if (owned.isNotEmpty()) {
                // The value is discarded: each owned branch result is released in the join block (null from the other branches).
                val phis = owned.map { (v, l) -> Val(emitT("phi ptr " + res.joinToString(", ") { (_, l2) -> "[ ${if (l2 == l) v.v else "null"}, %$l2 ]" }), v.t) }
                for (pv in phis) {
                    val rel = label("mrel"); val skip = label("mskip")
                    condBr(emitT("icmp ne ptr ${pv.v}, null"), rel, skip)
                    startBlock(rel); release(pv); br(skip)
                    startBlock(skip)
                }
            }
            return Val("", Ty.Unit).also { if (mixed) mixedJoin = it }
        }
        if (res.size == 1) return res[0].first
        val phi = emitT("phi ${t.llvm} " + res.joinToString(", ") { "[ ${it.first.v}, %${it.second} ]" })
        return Val(phi, t, t.isRef)
    }

    /** The last `if`/`when` whose branches have different types in a program without `Any`: an error only if the value is used. */
    internal var mixedJoin: Val? = null
    internal fun usedValue(v: Val): Val { if (v === mixedJoin) throw NeedAny(); return v }

    /** Branches of different types (e.g. `String` and `Long`) joined as `Any`. */
    internal fun mergeAsAny(res: List<Pair<Val, String>>): Val = Ty.Iface("Any").let { any -> mergeAs(res, any) { toAny(it, any) } }

    /**
     * Branches of different types joined as [target]: one phi per branch type (undef from the other branches) and a phi
     * of the branch index; the index selects the block that converts its value with [convert].
     */
    internal fun mergeAs(res: List<Pair<Val, String>>, target: Ty, convert: (Val) -> Val): Val {
        val types = res.map { it.first.t }.distinct()
        val idx = emitT("phi i32 " + res.joinToString(", ") { "[ ${types.indexOf(it.first.t)}, %${it.second} ]" })
        val raws = types.map { ty -> emitT("phi ${ty.llvm} " + res.joinToString(", ") { "[ ${if (it.first.t == ty) it.first.v else "undef"}, %${it.second} ]" }) }
        val join = label("mix.join")
        val ins = ArrayList<Pair<String, String>>()
        for ((k, ty) in types.withIndex()) {
            val next = if (k < types.size - 1) label("mix.next") else null
            val lb = label("mix.ty")
            if (next != null) condBr(emitT("icmp eq i32 $idx, $k"), lb, next) else br(lb)
            startBlock(lb)
            // Branch results are owned (as for a same-typed join); the conversion keeps or boxes them.
            val a = consume(convert(Val(raws[k], ty, ty.isRef)))
            ins.add(a.v to cur)
            br(join)
            if (next != null) startBlock(next)
        }
        startBlock(join)
        return Val(emitT("phi ptr " + ins.joinToString(", ") { "[ ${it.first}, %${it.second} ]" }), target, true)
    }

    /**
     * The nearest type that every branch type (a class or an interface) is or extends, if there is only one: the most
     * derived common superclass first, else the single common interface that no other common one extends.
     */
    internal fun commonIface(ts: List<Ty>): Ty? {
        if (ts.any { it !is Ty.Cls && it !is Ty.Iface }) return null
        val sets = ts.map { t -> when (t) {
            is Ty.Cls -> classes.getValue(t.name).let { it.supers.toSet() + it.ancestors + it.name }
            else -> (t as Ty.Iface).name.let { setOf(it) + ifaceDecls[it]?.supers.orEmpty() }
        } }
        val common = sets.reduce { a, b -> a intersect b } - "Any"
        common.filter { it in classes }.maxByOrNull { classes.getValue(it).ancestors.size }?.let { return Ty.Cls(it) }
        return nearestIface(common)
    }

    /** The type of values that have all interfaces [common], or null for function types and if there are none. */
    private fun nearestIface(common: Set<String>): Ty? {
        val tops = common.filter { i -> common.none { it != i && ifaceDecls[it]?.supers.orEmpty().contains(i) } }
        if (tops.isEmpty() || tops.any { fnSig(Ty.Iface(it)) != null }) return null
        return Ty.Iface(tops.singleOrNull() ?: intersection(tops.sorted()))
    }

    /** The interface that stands for the type `A & B`: every class with all of [parts] implements it ([withIntersections]). */
    private fun intersection(parts: List<String>): String {
        val name = INTERSECTION + parts.joinToString("\$with\$") // LLVM takes no `&` in a name
        if (name in ifaces) return name
        val decls = parts.map { ifaceDecls.getValue(it) }
        val methods = decls.flatMap { it.methods }.distinctBy { it.name }.map { FunD(it.name, it.params, it.ret, null, null, it.line, it.typeParams, it.recv, isSuspend = it.isSuspend) }
        throw NeedIface(InterfaceD(name, methods, line, supers = (parts + decls.flatMap { it.supers }).distinct()))
    }

    private fun withIntersections(supers: List<String>): List<String> =
        supers + prog.ifaces.filter { i -> i.name.startsWith(INTERSECTION) && supers.containsAll(i.supers) }.map { it.name }

    /** What the condition of the branch [i] of [e] says about the subject, if that is a variable, and about others. */
    private fun branchCasts(e: WhenE, i: Int): List<Pair<String, TypeRef>> {
        val c = e.branches[i].conds?.singleOrNull()?.let(::unguarded) ?: return emptyList()
        if (e.subj == null) return smartCasts(c, true)
        return if ((e.subj is NameE || e.subj is MemberE) && c is IsE && isSubjCond(c)) smartCasts(IsE(e.subj, c.type, c.neg), true) else emptyList()
    }

    internal fun genWhen(e: WhenE): Val {
        val subj = e.subj?.let { genExpr(it) }
        scopes.add(Scope())
        if (subj != null && subj.t != Ty.Unit) {
            val l = declare("\$subj", subj.t, false, false); emit("store ${subj.t.llvm} ${subj.v}, ptr ${l.slot}")
            // An owned subject (`when (s?.foo())`, a fresh box) is released with the enclosing scope, on every exit.
            if (subj.owned && subj.t.isRef) { allocas.append("  store ptr null, ptr ${l.slot}\n"); scopes[scopes.size - 2].refs.add(l) }
        }
        try { return genWhenBody(e, subj) } finally { scopes.removeAt(scopes.size - 1) }
    }

    /**
     * `when (s) { is A -> ...; is B -> ... }` over a class or interface without `else`: exhaustive when every class of
     * the (closed) program below the subject's type is covered by an `is` branch or, for an object, by its name (sealed
     * hierarchies; Kotlin rejects the `when` otherwise).
     */
    internal fun sealedExhaustive(e: WhenE, subj: Val?): Boolean {
        val tn = when (val t = subj?.t) { is Ty.Cls -> t.name; is Ty.Iface -> t.name; else -> return false }
        if (e.branches.any { it.conds == null } || classDecls[tn]?.enumEntries?.isNotEmpty() == true) return false
        val conds = e.branches.flatMap { it.conds!! }.filter { guardOf(it) == null && it !is NullL }
        val covered = conds.map { when {
            it is IsE && !it.neg && isSubjCond(it) -> inferTypeArgs(it.type, subj.t).let { t -> if (t.args.isEmpty()) t.name else (resolveOrNull(t) as? Ty.Cls)?.name ?: (resolveOrNull(t) as? Ty.Iface)?.name ?: return false }
            it is NameE && it.n in classes && isTopGetter(it) -> it.n
            else -> return false
        } }
        fun sub(c: ClassInfo, t: String): Boolean = c.name == t || t in c.ancestors ||
            (listOf(c.name) + c.ancestors).any { a -> classes[a]?.supers?.contains(t) == true }
        val below = classes.values.filter { it.name != tn && sub(it, tn) && !it.name.startsWith("\$") }
        return below.isNotEmpty() && below.filter { b -> classes.values.none { it.name != b.name && sub(it, b.name) } }
            .all { b -> covered.any { sub(b, it) } }
    }

    internal fun isSubjCond(c: E) = (c is IsE && (c.e as? NameE)?.n == "\$subj") || (c is BinE && (c.op == BinOp.IN || c.op == BinOp.NOT_IN) && (c.l as? NameE)?.n == "\$subj")

    internal fun genWhenBody(e: WhenE, subj: Val?): Val {
        val le = label("when.end")
        val casted = e.subj?.takeIf { it is NameE || it is MemberE }
        val res = ArrayList<Pair<Val, String>>()
        var hasElse = false
        // A subject of enum type whose branches name every entry is exhaustive: the last branch acts as `else`.
        val entries = (subj?.t as? Ty.Cls)?.let { t -> classDecls[t.name]?.enumEntries?.map { "${t.name}$${it.first}" } }
        val covered = e.branches.none { it.conds == null } && (entries != null && e.branches.flatMap { b -> b.conds!!.map { (it as? NameE)?.n } }.containsAll(entries) ||
            (subj?.t == Ty.I1 || subj?.t == Ty.NBox(Ty.I1) && e.branches.any { b -> b.conds!!.any { it is NullL } }) && e.branches.flatMap { b -> b.conds!!.map { (it as? BoolL)?.v } }.containsAll(listOf(true, false)))
        val exhaustive = covered && guardOf(e.branches.last().conds?.singleOrNull()) == null
        // Sealed hierarchies keep every `is` test (for the smart casts); falling through all of them cannot happen.
        val sealedEx = !exhaustive && (covered || sealedExhaustive(e, subj))
        for ((bi, br0) in e.branches.withIndex()) {
            val (conds0, blk) = br0
            val conds = if (exhaustive && bi == e.branches.size - 1) null else conds0
            if (conds == null) {
                hasElse = true
                val v = genBlockBody(blk, true)
                if (!term) { res.add(v to cur); br(le) }
                break
            }
            val lt = label("when.then"); val ln = label("when.next")
            var c: String? = null
            val guard = guardOf(conds.singleOrNull())
            for (ce0 in conds) {
                val ce = unguarded(ce0)
                // After `!is Float ->` / `!is Double ->`, an `Any` subject is smart-cast: compare a literal with IEEE `==`.
                // The preceding test determines the representation to unbox. The literal
                // can have a different width, in which case compare promotes the operands.
                val fpCast = if (subj != null && isAny(subj.t) && ce is DblL) e.branches.take(bi).firstNotNullOfOrNull { b ->
                    val test = b.conds?.singleOrNull() as? IsE
                    if (test == null || !test.neg || !isSubjCond(test) || test.type.nullable) null
                    else when (test.type.name) { "Float" -> Ty.F32; "Double" -> Ty.F64; else -> null }
                } else null
                val x = if (fpCast != null) compare(BinOp.EQ, unbox(Val(subj!!.v, subj.t, false), fpCast), genExpr(ce)).v
                else if (ce !== ce0 && ce is BoolL) "true"
                else if (subj != null && !isSubjCond(ce)) compare(BinOp.EQ, Val(subj.v, subj.t, false), genExpr(ce)).v else coerce(genExpr(ce), Ty.I1).v
                c = if (c == null) x else emitT("or i1 $c, $x")
            }
            condBr(c!!, lt, ln)
            startBlock(lt)
            val casts = conds.singleOrNull()?.let(::unguarded)?.let { ce ->
                if (subj != null && ce is IsE && isSubjCond(ce)) listOfNotNull(casted?.let { IsE(it, ce.type, ce.neg) }, IsE(NameE("\$subj"), ce.type, ce.neg)).flatMap { smartCasts(it, true) }
                else if (subj == null) smartCasts(ce, true) else emptyList()
            } ?: emptyList()
            scopes.add(Scope()); applyCasts(casts)
            val v = try {
                // The guard runs after the condition holds and sees the subject cast.
                if (guard != null) {
                    val lg = label("when.guard")
                    condBr(coerce(genExpr(guard), Ty.I1).v, lg, ln)
                    startBlock(lg); applyCasts(smartCasts(guard, true))
                }
                genBlockBody(blk, true)
            } finally { scopes.removeAt(scopes.size - 1) }
            if (!term) { res.add(v to cur); br(le) }
            startBlock(ln)
            // The branches below run only if this one's conditions are false: after `!is Int ->` the subject is an Int.
            if (guard == null) for (ce in conds) applyCasts(when {
                subj == null -> smartCasts(ce, false)
                ce is IsE && isSubjCond(ce) -> listOfNotNull(casted, NameE("\$subj")).flatMap { smartCasts(IsE(it, ce.type, ce.neg), false) }
                ce is NullL -> listOfNotNull(casted, NameE("\$subj")).flatMap { smartCasts(BinE(BinOp.EQ, it, ce), false) }
                else -> emptyList()
            })
        }
        if (!hasElse && sealedEx && res.isNotEmpty()) { if (!term) { emit("unreachable"); term = true }; startBlock(le); return merge(res, true) }
        if (!hasElse) { res.add(Val("", Ty.Unit) to cur) }
        if (!term) br(le)
        startBlock(le)
        return merge(res, hasElse)
    }

    internal fun finishText(sb: String): Val {
        val name = if (compilationContext.surrogateEscapes) "k.string.finishText" else "rt_sb_done"
        return Val(emitT("call ptr @$name(ptr $sb)"), Ty.Str, true)
    }

    internal fun genTemplate(e: StrL): Val {
        if (e.isConstant) return Val(cstr(e.text), Ty.Str)
        val sb = emitT("call ptr @rt_sb_new()")
        // A part that throws leaves the template: an owned variable gets the unfinished string freed on the way out.
        val holder = if (excMode && !isQuiet(e)) { scopes.add(Scope()); declare("\$tmp${tmpN++}", Ty.SB, false, true) } else null
        if (holder != null) emit("store ptr $sb, ptr ${holder.slot}")
        for (p in e.parts) {
            when (p) {
                is StrText -> if (p.s.isNotEmpty()) emit("call void @rt_sb_str(ptr $sb, ptr ${cstr(p.s)})")
                is E -> appendVal("rt_sb_", "ptr $sb, ", genExpr(p))
            }
        }
        if (holder != null) { emit("store ptr null, ptr ${holder.slot}"); releaseScope(scopes.last()); scopes.removeAt(scopes.size - 1) }
        return finishText(sb)
    }

    /** Calls `<prefix>{str,i64,f64,bool}(<lead> value)` for printing / string building. */
    internal fun appendVal(prefix: String, lead: String, v: Val, checked: Boolean = false) {
        if (!checked && v.v != "null" && (v.t is Ty.Cls || v.t is Ty.ListTy || v.t is Ty.MapTy || v.t is Ty.Arr || v.t is Ty.NBox || (v.t is Ty.Iface && !isAny(v.t)))) {
            // A nullable object prints as "null".
            val ln = label("ts.null"); val lv = label("ts.val"); val le = label("ts.end")
            condBr(emitT("icmp eq ptr ${v.v}, null"), ln, lv)
            startBlock(ln); emit("call void @${prefix}str($lead ptr ${cstr("null")})"); br(le)
            startBlock(lv); appendVal(prefix, lead, v, true); if (!term) br(le)
            startBlock(le)
            return
        }
        // An owned box (e.g. a call result in a template) is released once its value is appended.
        if (v.t is Ty.NBox) { appendVal(prefix, lead, unbox(Val(v.v, v.t, false), v.t.inner)); releaseIfOwned(v); return }
        when {
            v.t == Ty.SB -> appendVal(prefix, lead, sbText(v))
            v.t == Ty.Str || v.t == Ty.RawPtr -> emit("call void @${prefix}str($lead ptr ${v.v})")
            v.t == Ty.Char -> emit("call void @${prefix}char($lead i32 ${v.v})")
            v.t.isUnsigned -> emit("call void @${prefix}u64($lead i64 ${coerce(v, Ty.U64).v})")
            v.t.isInt -> emit("call void @${prefix}i64($lead i64 ${coerce(v, Ty.I64).v})")
            v.t == Ty.F64 -> emit("call void @${prefix}f64($lead double ${v.v})")
            v.t == Ty.F32 -> emit("call void @${prefix}f32($lead float ${v.v})")
            v.t == Ty.I1 -> emit("call void @${prefix}bool($lead i1 ${v.v})")
            isAny(v.t) -> appendVal(prefix, lead, anyCall("anyToString__", listOf(Val(v.v, v.t, false))))
            v.t is Ty.Cls && classes.getValue(v.t.name).methods["toString"]?.params?.isEmpty() == true -> {
                val sv = callMethod(Val(v.v, v.t), classes.getValue(v.t.name), "toString", CallE(NameE("toString"), emptyList(), emptyList(), null))
                appendVal(prefix, lead, coerce(sv, Ty.Str))
            }
            // An interface that declares `toString()` (e.g. `JsonElement`) dispatches to the implementation.
            v.t is Ty.Iface && ifaces[v.t.name]?.methods?.get("toString")?.params?.isEmpty() == true -> {
                val sv = callIface(Val(v.v, v.t), ifaces.getValue(v.t.name), "toString", CallE(NameE("toString"), emptyList(), emptyList(), null))
                appendVal(prefix, lead, coerce(sv, Ty.Str))
            }
            // "[a, b, c]"; primitive arrays print their contents too, like `Array<T>` (a list here) does.
            v.t is Ty.ListTy || v.t is Ty.Arr -> {
                emit("call void @${prefix}str($lead ptr ${cstr("[")})")
                val idx = "%l.ts.${tmpN++}"
                allocas.append("  $idx = alloca i64\n")
                emit("store i64 0, ptr $idx")
                val lc = label("lts.cond"); val lb = label("lts.body"); val ls = label("lts.sep"); val lv = label("lts.val"); val le = label("lts.end")
                startBlock(lc)
                val i = emitT("load i64, ptr $idx")
                val n = if (v.t is Ty.Arr) emitT("load i64, ptr ${v.v}") else emitT("call i64 @rt_list_size(ptr ${v.v})")
                condBr(emitT("icmp slt i64 $i, $n"), lb, le)
                startBlock(lb)
                condBr(emitT("icmp eq i64 $i, 0"), lv, ls)
                startBlock(ls)
                emit("call void @${prefix}str($lead ptr ${cstr(", ")})")
                br(lv)
                startBlock(lv)
                if (v.t is Ty.Arr) {
                    val et = v.t.elem
                    val ep = emitT("getelementptr ${et.llvm}, ptr ${emitT("getelementptr i8, ptr ${v.v}, i64 8")}, i64 $i")
                    appendVal(prefix, lead, Val(emitT("load ${et.llvm}, ptr $ep"), et))
                } else {
                    val et = (v.t as Ty.ListTy).elem
                    appendVal(prefix, lead, Val(fromSlot(emitT("call i64 @rt_list_get(ptr ${v.v}, i64 $i)"), et), et))
                }
                emit("store i64 ${emitT("add i64 $i, 1")}, ptr $idx")
                br(lc)
                startBlock(le)
                emit("call void @${prefix}str($lead ptr ${cstr("]")})")
            }
            // "{k=v, k2=v2}"
            v.t is Ty.MapTy -> {
                emit("call void @${prefix}str($lead ptr ${cstr("{")})")
                val first = "%l.ts.${tmpN++}"
                allocas.append("  $first = alloca i1\n")
                emit("store i1 true, ptr $first")
                mapEach(v, v.t) { k, x ->
                    val ls = label("mts.sep"); val lv = label("mts.val")
                    condBr(emitT("load i1, ptr $first"), lv, ls)
                    startBlock(ls); emit("call void @${prefix}str($lead ptr ${cstr(", ")})"); br(lv)
                    startBlock(lv)
                    emit("store i1 false, ptr $first")
                    appendVal(prefix, lead, k)
                    emit("call void @${prefix}str($lead ptr ${cstr("=")})")
                    appendVal(prefix, lead, x)
                }
                emit("call void @${prefix}str($lead ptr ${cstr("}")})")
            }
            // Any other interface: the object's own `toString()`, dispatched over the classes.
            (v.t is Ty.Iface && "Any" in ifaces) || overriddenBelow(v.t, "toString") -> appendVal(prefix, lead, toAny(Val(v.v, v.t, false), Ty.Iface("Any")))
            v.t is Ty.Cls && classDecls[v.t.name]?.enumEntries != null -> {
                val ci = classes.getValue(v.t.name)
                val np = emitT("load ptr, ptr ${emitT("getelementptr ${ci.llType}, ptr ${v.v}, i32 0, i32 2")}")
                emit("call void @${prefix}str($lead ptr $np)")
            }
            v.t is Ty.Cls && classDecls[v.t.name]?.isValue == true -> {
                val ci = classes.getValue(v.t.name); val (fname, ft) = ci.fields[0]
                emit("call void @${prefix}str($lead ptr ${cstr(v.t.name.substringBefore('$') + "(" + fname + "=")})")
                appendVal(prefix, lead, Val(emitT("load ${ft.llvm}, ptr ${emitT("getelementptr ${ci.llType}, ptr ${v.v}, i32 0, i32 2")}"), ft))
                emit("call void @${prefix}str($lead ptr ${cstr(")")})")
            }
            v.t is Ty.Cls -> emit("call void @${prefix}str($lead ptr ${cstr(v.t.name + "@obj")})")
            v.t == Ty.Unit || v.t == Ty.UnitV -> { usedValue(v); emit("call void @${prefix}str($lead ptr ${cstr("kotlin.Unit")})") }
            // An interface value calls its class's `toString` through `Any`.
            v.t is Ty.Iface && fnSig(v.t) == null -> throw NeedAny()
            else -> fail("cannot convert ${v.t} to string")
        }
        releaseIfOwned(v)
    }

    internal fun genMember(e: MemberE): Val {
        flatten(e)?.let { LIMITS[it]?.let { (v, t) -> return Val(v, t) } }
        if (e.safe) return safe(e.recv) { r -> property(r, e.n) }
        if (e.recv is NameE && e.recv.n == "super") {
            // `super.x`: the superclass getter if it has one, else the (inherited) field.
            val pm = "\$prop\$${e.n}"
            if (superOf().index(e.n) < 0 && pm in superOf().methods) return superCall(pm, CallE(NameE(pm), emptyList(), emptyList(), null, line = line))
            return property(Val("%this", Ty.Cls(owner!!.name)), e.n)
        }
        return property(genExpr(e.recv), e.n)
    }

    internal val LIMITS = mapOf("Char.MIN_VALUE" to ("0" to Ty.Char), "Char.MAX_VALUE" to ("65535" to Ty.Char),
        "Long.MAX_VALUE" to ("9223372036854775807" to Ty.I64), "Long.MIN_VALUE" to ("-9223372036854775808" to Ty.I64),
        "Int.MAX_VALUE" to ("2147483647" to Ty.I32), "Int.MIN_VALUE" to ("-2147483648" to Ty.I32),
        "Short.MAX_VALUE" to ("32767" to Ty.I32), "Short.MIN_VALUE" to ("-32768" to Ty.I32),
        "UByte.MAX_VALUE" to ("255" to Ty.U32), "UByte.MIN_VALUE" to ("0" to Ty.U32), "UShort.MAX_VALUE" to ("65535" to Ty.U32), "UShort.MIN_VALUE" to ("0" to Ty.U32),
        "UInt.MAX_VALUE" to ("4294967295" to Ty.U32), "UInt.MIN_VALUE" to ("0" to Ty.U32), "ULong.MAX_VALUE" to ("-1" to Ty.U64), "ULong.MIN_VALUE" to ("0" to Ty.U64),
        "Int.SIZE_BITS" to ("32" to Ty.I32), "Int.SIZE_BYTES" to ("4" to Ty.I32), "Long.SIZE_BITS" to ("64" to Ty.I32), "Long.SIZE_BYTES" to ("8" to Ty.I32),
        "Short.SIZE_BITS" to ("16" to Ty.I32), "Byte.SIZE_BITS" to ("8" to Ty.I32), "Double.SIZE_BITS" to ("64" to Ty.I32), "Float.SIZE_BITS" to ("32" to Ty.I32),
        "Byte.MAX_VALUE" to ("127" to Ty.I8), "Byte.MIN_VALUE" to ("-128" to Ty.I8),
        // Double constants as LLVM hex bit patterns.
        "Double.NaN" to ("0x7FF8000000000000" to Ty.F64), "Double.POSITIVE_INFINITY" to ("0x7FF0000000000000" to Ty.F64),
        "Double.NEGATIVE_INFINITY" to ("0xFFF0000000000000" to Ty.F64), "Double.MAX_VALUE" to ("0x7FEFFFFFFFFFFFFF" to Ty.F64),
        "Double.MIN_VALUE" to ("0x0000000000000001" to Ty.F64),
        // Float constants: LLVM wants the double bit pattern of the (exactly representable) float value.
        "Float.NaN" to ("0x7FF8000000000000" to Ty.F32), "Float.POSITIVE_INFINITY" to ("0x7FF0000000000000" to Ty.F32),
        "Float.NEGATIVE_INFINITY" to ("0xFFF0000000000000" to Ty.F32), "Float.MAX_VALUE" to ("0x47EFFFFFE0000000" to Ty.F32),
        "Float.MIN_VALUE" to ("0x36A0000000000000" to Ty.F32))

    /** The `lateinit` property that [isInitialized] reads: no error where it is not assigned. */
    private var uncheckedLate: String? = null

    /** `p.isInitialized` of a `lateinit` property; [p] reads it (see Parser.initializedCheck). */
    private fun isInitialized(p: E): Val {
        val n = (p as? NameE)?.n ?: (p as MemberE).n
        val top = "\$tbf\$$n"
        val v = if (p is NameE && lookup(n) == null && top in globalVars) genExpr(NameE(top, line = line))
            else { uncheckedLate = n; try { genExpr(p) } finally { uncheckedLate = null } }
        if (v.t.llvm != "ptr") fail("isInitialized needs a lateinit property")
        val r = emitT("icmp ne ptr ${v.v}, null")
        releaseIfOwned(v)
        return Val(r, Ty.I1)
    }

    internal val lateinitFields by lazy { prog.classes.flatMap { c -> c.fields.filter { it.lateinit }.map { "${c.name}.${it.name}" } }.toSet() }

    /**
     * Accessor [m] of class [ci] is used for property [n] instead of the field: when there is no field, or when the
     * accessor is implemented below the class that declares the field (`class E : B(), I by d` where `I.x` forwards
     * to `d` and hides B's stored `x`). Inside that accessor itself the field is read (generated `get() = x`).
     */
    internal fun accessorWins(ci: ClassInfo, m: String, n: String): Boolean {
        if (ci.index(n) < 0) return true
        val o = ci.impl[m] ?: return false
        if (curFunKey.startsWith("$o.$m.")) return false
        return classDecls[o]?.superClass?.let { classes[it]?.index(n) } ?: -1 >= 0
    }

    internal fun property(r: Val, n: String): Val {
        // Property getters (`val x: T get() = ...`) of classes and extension properties: `$prop$x` functions.
        val pm = "\$prop\$$n"
        (r.t as? Ty.Cls)?.let { t -> val ci = classes.getValue(t.name)
            if (pm in ci.methods && accessorWins(ci, pm, n)) { val v = callMethod(r, ci, pm, CallE(NameE(pm), emptyList(), emptyList(), null)); releaseIfOwned(r); return v }
        }
        (r.t as? Ty.Iface)?.let { t -> ifaces[t.name]?.takeIf { pm in it.methods }?.let { ii -> val v = callIface(r, ii, pm, CallE(NameE(pm), emptyList(), emptyList(), null, line = line)); releaseIfOwned(r); return v } }
        if (!hasMember(r.t, n) && hasMext(pm, r.t)) return method(r, pm, CallE(NameE(pm), emptyList(), emptyList(), null, line = line))
        if (!hasMember(r.t, n)) extFuns[pm]?.firstOrNull { extMatches(r.t, it.params[0].type, it.typeParams) }?.let { f ->
            return withTemps(listOf(r)) { (x) -> genNamedCall(f.name, CallE(NameE(f.name), emptyList(), listOf(x), null, line = line)) }
        }
        val res = when (val t = r.t) {
            is Ty.Cls -> {
                val ci = classes.getValue(t.name)
                if (clrPreludeException(t.name) && (n == "message" || n == "cause" || n == "owner")) {
                    val off = when (n) {
                        "message" -> ClrExc.OFF_MESSAGE
                        "cause" -> ClrExc.OFF_CAUSE
                        else -> ClrExc.OFF_OWNER
                    }
                    val ft = ci.fields[ci.index(n).takeIf { it >= 0 } ?: fail("no field $n in ${t.name}")].second
                    Val(emitT("load ${ft.llvm}, ptr ${emitT("getelementptr i8, ptr ${r.v}, i64 $off")}"), ft)
                } else {
                val idx = ci.index(n).takeIf { it >= 0 } ?: fail("no field $n in ${t.name}")
                val ft = ci.fields[idx].second
                val fv = Val(emitT("load ${ft.llvm}, ptr ${emitT("getelementptr ${ci.llType}, ptr ${r.v}, i32 0, i32 ${idx + 2}")}${tbField(ft.llvm)}"), ft)
                // Reading an unassigned `lateinit` reference property throws.
                if (uncheckedLate == n) uncheckedLate = null
                else if (ft.llvm == "ptr" && (listOf(t.name) + ci.ancestors).any { "$it.$n" in lateinitFields }) {
                    val ok = label("li.ok"); val bad = label("li.unset")
                    condBr(emitT("icmp ne ptr ${fv.v}, null"), ok, bad)
                    startBlock(bad)
                    // An owned receiver (e.g. `A().x`) is released by the caller on the normal path only.
                    if (excMode) releaseIfOwned(r)
                    val msg = "lateinit property $n has not been initialized"
                    if (excMode) throwNew("UninitializedPropertyAccessException", sbMsg(msg))
                    else { emit("call void @rt_panic(ptr ${cstr("UninitializedPropertyAccessException: $msg")})"); emit("unreachable"); term = true }
                    startBlock(ok)
                }
                fv
                }
            }
            is Ty.ListTy -> if (n == "size") Val(emitT("trunc i64 ${emitT("call i64 @rt_list_size(ptr ${r.v})")} to i32"), Ty.I32) else fail("unknown property $n")
            is Ty.Arr -> if (n == "size") Val(emitT("trunc i64 ${emitT("load i64, ptr ${r.v}${tbLen()}")} to i32"), Ty.I32) else fail("unknown property $n")
            is Ty.MapTy -> when (n) {
                "size" -> Val(emitT("trunc i64 ${emitT("call i64 @rt_map_size(ptr ${r.v})")} to i32"), Ty.I32)
                "keys", "values" -> return mapToList(r, r.t, n == "keys")
                "entries" -> return method(r, "kxEntries", CallE(MemberE(NullL(), "kxEntries", false), emptyList(), emptyList(), null))
                else -> fail("unknown property $n")
            }
            Ty.SB -> if (n == "length") Val(emitT("trunc i64 ${emitT("call i64 @rt_sb_len(ptr ${r.v})")} to i32"), Ty.I32) else property(sbText(r), n)
            Ty.Char -> if (n == "code") charCode(r) else fail("unknown property $n")
            Ty.Args -> if (n == "size") Val(emitT("sub i32 ${emitT("load i32, ptr @rt_argc")}, 1"), Ty.I32) else fail("unknown property $n")
            Ty.Str -> if (n == "length") Val(emitT("trunc i64 ${libcCall("strlen", listOf(r.v))} to i32"), Ty.I32) else fail("unknown property $n")
            else -> fail("unknown property ${r.t}.$n")
        }
        if (r.owned) { val o = consume(res); releaseIfOwned(r); return o }
        return res
    }

    internal fun isSafeCall(e: E): Boolean = (e is MemberE && e.safe) || (e is CallE && e.callee is MemberE && (e.callee).safe)

    /** Kotlin/Native: a negative array size throws IllegalArgumentException (catchable when exceptions are used). */
    internal fun checkArrSize(sz: Val): Val {
        if (!excMode || sz.v.toLongOrNull()?.let { it >= 0 } == true) return sz
        val bad = label("arr.neg"); val ok = label("arr.ok")
        emit("br i1 ${emitT("icmp slt i64 ${sz.v}, 0")}, label %$bad, label %$ok, !prof !1"); term = true
        startBlock(bad)
        throwNew("IllegalArgumentException", Val(cstr("Negative array size"), Ty.Str))
        startBlock(ok)
        return sz
    }

    internal fun canBox(t: Ty) = t != Ty.Str && boxName(t)?.let { "AnyBox$it" in classDecls } == true

    /** `v!!`: NullPointerException on null; a nullable primitive is unboxed. */
    internal fun genNonNull(v: Val, raise: () -> Unit = {
        if (excMode) throwNew("NullPointerException", Val("null", Ty.Str))
        else { emit("call void @rt_panic(ptr ${cstr("NullPointerException")})"); emit("unreachable"); term = true }
    }): Val {
        if (v.t.llvm != "ptr") return v
        // `null!!` (an untyped null literal) always throws: its type is Nothing.
        if (v.v == "null" && v.t == Ty.RawPtr) { raise(); return Val("undef", Ty.Nothing) }
        val ok = label("nn.ok"); val bad = label("nn.null")
        condBr(emitT("icmp ne ptr ${v.v}, null"), ok, bad)
        startBlock(bad); raise()
        startBlock(ok)
        // The value of `(null as Int?)!!` is never used: the check above always fails.
        return if (v.v == "null") if (v.t is Ty.NBox) Val("undef", v.t.inner) else Val("null", v.t) else if (v.t is Ty.NBox) unbox(v, v.t.inner) else v
    }

    /** `a ?: b` with a nullable primitive `a` and a non-null primitive (or jumping) `b`: the unboxed value. */
    internal fun elvisBox(a: Val, r: E): Val? {
        val inner = (a.t as Ty.NBox).inner
        if (r is NullL) return null
        val lr = label("elvis.rhs"); val ln = label("elvis.lhs"); val le = label("elvis.end")
        condBr(emitT("icmp ne ptr ${a.v}, null"), ln, lr)
        startBlock(lr)
        val b0 = genExpr(r)
        if (!term && (b0.t is Ty.NBox || b0.v == "null")) fail("nullable right side of ?: on ${a.t} is not supported")
        // `n ?: "none"` with `n: Int?`: the sides have different types, the result has a common supertype.
        if (!term && b0.t != inner && (try { probe { coerce(b0, inner).t } } catch (_: CompileError) { null }) == null) {
            val rv = consume(b0); val rEnd = cur
            br(le); startBlock(ln)
            val lv = unbox(Val(a.v, a.t, false), inner)
            releaseIfOwned(a)
            val lEnd = cur
            br(le); startBlock(le)
            return merge(listOf(lv to lEnd, rv to rEnd), true)
        }
        val b = if (term) null else coerce(b0, inner)
        val rhsEnd = cur
        if (b != null) br(le)
        startBlock(ln)
        val x = unbox(Val(a.v, a.t, false), inner)
        releaseIfOwned(a)
        val lhsEnd = cur
        br(le)
        startBlock(le)
        return if (b == null) x else Val(emitT("phi ${inner.llvm} [ ${x.v}, %$lhsEnd ], [ ${b.v}, %$rhsEnd ]"), inner)
    }

    /** `==` / `!=` with a nullable primitive side: null-aware, IEEE/numeric comparison of the values. */
    internal fun nboxEq(op: BinOp, a: Val, b: Val, boxedFp: Boolean = false): Val {
        val from = cur
        val lc = label("neq.chk"); val lv = label("neq.val"); val le = label("neq.end")
        val an = if (a.t is Ty.NBox) emitT("icmp eq ptr ${a.v}, null") else "false"
        val bn = if (b.t is Ty.NBox) emitT("icmp eq ptr ${b.v}, null") else "false"
        val anyNull = emitT("or i1 $an, $bn")
        val bothNull = emitT("and i1 $an, $bn")
        condBr(anyNull, le, lv)
        startBlock(lv)
        val x = if (a.t is Ty.NBox) unbox(Val(a.v, a.t, false), a.t.inner) else a
        val y = if (b.t is Ty.NBox) unbox(Val(b.v, b.t, false), b.t.inner) else b
        val c = if (boxedFp) emitT("icmp eq i64 ${doubleBits(x)}, ${doubleBits(y)}")
            else coerce(compare(BinOp.EQ, Val(x.v, x.t, false), Val(y.v, y.t, false)), Ty.I1).v
        val vEnd = cur
        br(le)
        startBlock(le)
        val eq = emitT("phi i1 [ $bothNull, %$from ], [ $c, %$vEnd ]")
        releaseIfOwned(a); releaseIfOwned(b)
        return Val(if (op == BinOp.EQ) eq else emitT("xor i1 $eq, true"), Ty.I1)
    }

    /** `recv?.x`: evaluates `f` only when recv is non-null; the result must be a pointer type. */
    internal fun safe(recvE: E, f: (Val) -> Val): Val {
        val r = genExpr(recvE)
        if (r.t.llvm != "ptr") return f(r)
        val from = cur
        val lc = label("safe.call"); val le = label("safe.end")
        condBr(emitT("icmp eq ptr ${r.v}, null"), le, lc)
        startBlock(lc)
        // Unboxing consumes an owned temporary. A local or field receiver remains borrowed.
        val v0 = f(if (r.t is Ty.NBox) unbox(r, r.t.inner) else r)
        // A primitive result is boxed: `a?.x` has type `Int?`.
        // A Unit result (`c?.method()`, type `Unit?`): a non-null static sentinel, never released.
        val unitR = v0.t == Ty.Unit || v0.t == Ty.UnitV
        val v = if (unitR) Val("@rt_unit_sentinel", Ty.NBox(Ty.UnitV)) else if (v0.t.llvm != "ptr" && canBox(v0.t)) coerce(v0, Ty.NBox(v0.t)) else v0
        if (v.t.llvm != "ptr") fail("safe call result must be a reference")
        val vFrom = cur
        br(le)
        startBlock(le)
        // An owned call result (`f()?.g()`, or a field retained from a temporary receiver) stays owned, as does the box of
        // a primitive; the box in a field (`a?.x` with `x: Int?`) belongs to the object.
        return Val(emitT("phi ptr [ null, %$from ], [ ${v.v}, %$vFrom ]"), v.t, !unitR && v.owned)
    }

    /**
     * Stdlib scope functions with a lambda literal (`let`, `also`, `takeIf`, `takeUnless`, `run`, `repeat`), lowered
     * to plain blocks. [stmt]: the value is not used.
     */
    internal fun scopeFn(e: CallE, stmt: Boolean = false): Block? {
        val body = e.lambda ?: return null
        val c = e.callee
        fun <T : E> T.l(): T = also { it.line = e.line }
        fun <T : S> T.l(): T = also { it.line = e.line }
        if (c is NameE && e.typeArgs.isEmpty() && lookup(c.n) == null && !funDecls.containsKey(c.n) && c.n !in Overloads.map) {
            if (c.n == "run" && e.args.isEmpty() && body.params.isEmpty()) return body
            if (c.n == "repeat" && e.args.size == 1 && body.params.size <= 1) {
                val p = body.params.firstOrNull() ?: "it"
                val n = "\$rep${scopeN++}"
                return Block(listOf(VarS(n, false, null, e.args[0]).l(),
                    ForS(p, BinE(BinOp.RANGE, IntL(0, false).l(), BinE(BinOp.MINUS, NameE(n).l(), IntL(1, false).l()).l()).l(), body).l()))
            }
            return null
        }
        // `forEach` of a map, a string, a primitive array or a range is a `for` loop over its entries, chars or numbers.
        val each = c is MemberE && c.n == "forEach" && probeType(c.recv).let { t -> (if (t is Ty.NBox) t.inner else t).let { it != null && eachLoop(it) } }
        if (c !is MemberE || !each && c.n !in setOf("let", "also", "takeIf", "takeUnless") || e.args.isNotEmpty() || e.typeArgs.isNotEmpty() ||
            extFuns[c.n].orEmpty().any { it.name !in compilationContext.libFuns }) return null
        if (body.params.size > 1) return null
        val p = body.params.firstOrNull() ?: "it"
        val pt = body.paramTypes.firstOrNull()
        fun inner(recv: E): Block {
            if (each) return Block(listOf(ForS(p, recv, body).l()))
            if (c.n.startsWith("take")) {
                val n = "\$sf${scopeN++}"
                val test = CallE(NameE("run").l(), emptyList(), emptyList(), Block(listOf(VarS(p, false, pt, NameE(n).l()).l()) + body.stmts), line = e.line)
                val keep = Block(listOf(ExprS(NameE(n).l()).l())); val drop = Block(listOf(ExprS(NullL().l()).l()))
                return Block(listOf(VarS(n, false, null, recv).l(),
                    ExprS(IfE(test, if (c.n == "takeIf") keep else drop, if (c.n == "takeIf") drop else keep).l()).l()))
            }
            val ss = ArrayList<S>(); ss.add(VarS(p, false, pt, recv).l()); ss.addAll(body.stmts)
            if (c.n == "also") ss.add(ExprS(NameE(p).l()).l())
            return Block(ss)
        }
        if (!c.safe) return inner(c.recv)
        val tn = "\$sf${scopeN++}"
        return Block(listOf(VarS(tn, false, null, c.recv).l(),
            ExprS(IfE(BinE(BinOp.NE, NameE(tn).l(), NullL().l()).l(), inner(NameE(tn).l()), if (stmt) null else Block(listOf(ExprS(NullL().l()).l()))).l()).l()))
    }
    internal var scopeN = 0
    /** Types whose `forEach` is a plain `for` loop (lists have their own code, see listLambda). */
    internal fun eachLoop(t: Ty): Boolean = t is Ty.MapTy || t == Ty.Str || t is Ty.Arr || progKind(t) != null

    /** Superclass of the class being compiled (for `super.f()`), or a compile error. */
    internal fun superOf(): ClassInfo {
        val o = owner ?: fail("'super' outside a class")
        val sc = classDecls[o.name]?.superClass ?: fail("super calls to interface members are not supported (no superclass in ${o.name})")
        return classes[sc] ?: fail("unknown superclass $sc")
    }

    /** `super.f(args)`: direct (non-virtual) call of the superclass implementation on `this`. */
    internal fun superCall(n0: String, e: CallE): Val {
        val sci = superOf()
        val n = methodName(Ty.Cls(sci.name), n0, e)
        val impl = sci.impl[n] ?: fail("abstract method ${sci.name}.$n() cannot be called via super")
        sci.methods[n]?.takeIf { it.typeParams.isNotEmpty() }?.let { return genGenericCall(it, e, classes.getValue(impl), genExpr(NameE("this", line = line))) }
        val sig = methodSigs["${sci.name}.$n"] ?: fail("unknown method ${sci.name}.$n()")
        val ps = methodParams(sci, n)
        val e2 = if (ps != null && (e.args.any { it is NamedE } || allArgs(e).size < ps.size || ps.any { it.vararg })) normalize(ps, e, NameE("this", line = line), sci) else e
        val args = methodArgs(sig, e2)
        return finishCall("call ${sig.ret.llvm} @m.$impl.$n(ptr %this${args.joinToString("") { ", ${it.t.llvm} ${it.v}" }})", sig.ret, args, susp = sig.suspend)
    }

    /** Whether values of type [t] have a member function or property [n] (classes and interfaces only; builtins: assumed none). */
    internal fun hasMemberNamed(t: Ty, n: String): Boolean = when (t) {
        is Ty.Cls -> hasMethod(t, n) || "${t.name}.$n" in methodSigs || classes[t.name]?.let { it.index(n) >= 0 || n in it.methods || "\$prop\$$n" in it.methods || n in it.impl } ?: false
        is Ty.Iface -> hasMethod(t, n)
        else -> false
    }

    /** The declared name of the overload of top-level [n] that [e] calls. */
    internal fun pickOverload(n: String, e: CallE): String =
        chooseOverload(Overloads.map.getValue(n), e)?.name ?: fail("no overload of $n matches the arguments")

    /** The completed safe expression is nullable even when its member has a non-null type. */
    private fun nullableOperator(recv: E, name: String, call: CallE): Val? {
        if (!recv.groupedSafe) {
            // A nullable get extension keeps the outer operator nullable too.
            if (recv !is IndexE || !recv.recv.groupedSafe) return null
            val base = probeType(recv.recv) ?: return null
            val gets = extFuns["get"].orEmpty().filter {
                it.params[0].type.nullable && extMatches(base, it.params[0].type, it.typeParams)
            }
            if (gets.isEmpty()) return null
            val get = CallE(NameE("get"), emptyList(), listOf(recv.recv, recv.idx), null, line = recv.line)
            if (chooseExtension(gets, get).ret?.nullable != true) return null
        }
        val t = probeType(recv) ?: return null
        val candidates = extFuns[name]?.filter {
            it.params[0].type.nullable && extMatches(t, it.params[0].type, it.typeParams)
        } ?: return null
        if (candidates.isEmpty()) return null
        return extensionCall(genExpr(recv), name, candidates, call)
    }

    internal fun genCall(e: CallE): Val {
        nullableOperator(e.callee, "invoke", e)?.let { return it }
        val m = e.callee as? MemberE
        if (m != null && !m.safe) nullableOperator(m.recv, m.n, e)?.let { return it }
        resultCall(e)?.let { return genBlockBody(it, true) }
        nonLocalCall(e)?.let { return genExpr(it) }
        val callee = e.callee
        val cast = (if (callee is MemberE) callee.recv else callee) as? AsE
        if (cast != null && !cast.safe && cast.e is NameE && e.args.isNotEmpty()) {
            // Evaluate the receiver before resolving argument overloads. The cast
            // narrows stable references in the arguments, never the reverse.
            return withTemps(listOf(genExpr(cast))) { (r) ->
                applyCasts(smartCasts(IsE(cast.e, cast.type, false, line = cast.line), true))
                val target = if (callee is MemberE) MemberE(r, callee.n, callee.safe, line = callee.line) else r
                genCall(CallE(target, e.typeArgs, e.args, e.lambda, line = e.line).also { it.infix = e.infix })
            }
        }
        if (callee is MemberE && !callee.safe && callee.recv is NameE && (callee.recv).n == "super") return superCall(callee.n, e)
        val qn = flatten(callee)
        // `String.format(f, args)` is `f.format(args)`.
        if (qn == "String.format" && e.args.isNotEmpty())
            return genCall(CallE(MemberE(e.args[0], "format", false, line = callee.line), emptyList(), e.args.drop(1), null, line = e.line))
        if ((qn == "Double.fromBits" || qn == "Float.fromBits") && e.args.size == 1) {
            val t = if (qn == "Double.fromBits") Ty.F64 else Ty.F32; val i = if (t == Ty.F64) Ty.I64 else Ty.I32
            return Val(emitT("bitcast ${i.llvm} ${coerce(genExpr(e.args[0]), i).v} to ${t.llvm}"), t)
        }
        if (callee is NameE && callee.n in ENUM_FUNS && e.typeArgs.size == 1 && callee.n !in funDecls && lookup(callee.n) == null) return genEnumFun(callee.n, e)
        serializationCall(e)?.let { return it }
        expectedPair(e)?.let { return it }
        (viewCall(e) ?: collectToNew(e))?.let { return genCall(it) }
        if (qn != null && qn in NANOS) return Val(emitT("call i64 @rt_nanos()"), Ty.I64)
        if (callee is NameE && callee.n == "staticCFunction" && lookup(callee.n) == null && callee.n !in funDecls) return genStaticCFunction(e)
        if (qn != null && (qn == "kotlin.math.sqrt" || qn == "kotlin.math.abs")) return genNamedCall(qn, e)
        scopeFn(e)?.let { return genBlockBody(it, true) }
        if (callee is NameE && (callee.n == "\$typeHint" || callee.n == "\$classHint")) return Val("", Ty.Unit)
        if (callee is NameE && callee.n in Overloads.map && lookup(callee.n) == null) {
            val pick = pickOverload(callee.n, e)
            // The parser's SAM wrapping skips overloaded names: wrap lambdas passed to fun-interface parameters here.
            val fps = Overloads.map.getValue(callee.n).first { it.name == pick }.params
            val all = allArgs(e).mapIndexed { i, a ->
                val pt = fps.getOrNull(i)?.type
                if (a is LambdaE && pt != null && pt.args.isEmpty() && "${pt.name}\$Sam" in classes) CallE(NameE("${pt.name}\$Sam", line = e.line), emptyList(), listOf(a), null, line = e.line) else a
            }
            val wrapped = e.lambda != null && all.last() !is LambdaE
            return genCall(CallE(NameE(pick, line = callee.line), e.typeArgs, if (e.lambda == null || wrapped) all else e.args, if (wrapped) null else e.lambda).also { it.line = e.line; it.infix = e.infix })
        }  // builder-inference hint (Parser.typeHint)
        // `recv.e(args)` with a local `e: R.(A) -> X` (no member `e` on recv): `e(recv, args)`.
        if (callee is MemberE && !callee.safe && (callee.recv as? NameE)?.n != "super") {
            val m = callee
            val l = lookup(m.n)
            // (also a plain function type: an anonymous `fun R.(...)` is typed without its receiver here)
            if (l != null && fnSig(l.t)?.params?.size == allArgs(e).size + 1 && probeType(m.recv)?.let { rt -> !hasMemberNamed(rt, m.n) } == true) {
                refuseValueVsExt(m.n, probeType(m.recv))
                return invokeFn(genExpr(NameE(m.n, line = m.line)), CallE(NameE(m.n, line = m.line), e.typeArgs, listOf(m.recv) + e.args, e.lambda, line = e.line))
            }
        }
        // A function that takes these arguments wins over a top-level property of function type with the same name
        // (`fun b(a: String)` next to `val b: (String) -> String`); context parameters are not passed explicitly.
        val funShadows = callee is NameE && lookup(callee.n).let { it != null && it === globalVars[callee.n] } &&
            funDecls[callee.n]?.takesArgs(allArgs(e).size) == true
        // A value captured by a lambda is a field of its closure (capturedFnType); a method of that name wins over it.
        val calleeFt = (callee as? NameE)?.takeIf { !funShadows }?.let { c -> lookup(c.n)?.t ?: capturedFnType(c.n)?.takeIf { methodName(Ty.Cls(owner!!.name), c.n, e) !in owner!!.methods } }
        if (callee is NameE && calleeFt != null && fnSig(calleeFt) != null) {
            val ft = calleeFt
            // `fn()` for `fn: R.() -> X` (or `context(C) R.() -> X`, whose context invokeFn fills) inside a scope with an
            // implicit receiver: `this` is the first argument.
            val k = recvCtxCount(ft)
            if ((isRecvFn(ft) || k > 0) && fnSig(ft)!!.params.size == allArgs(e).size + k + 1 && (lookup("this") != null || owner != null)) {
                refuseValueVsExt(callee.n, lookup("this")?.t ?: Ty.Cls(owner!!.name))
                return invokeFn(genExpr(callee), CallE(callee, e.typeArgs, listOf(receiverOf(fnSig(ft)!!.params[k]) ?: NameE("this", line = line)) + e.args, e.lambda, line = e.line))
            }
            return invokeFn(genExpr(callee), e)
        }
        // The same with a `var fn` that closures share through a cell: the call is `fn.v()`.
        if (callee is MemberE && callee.n == "v") {
            val ft = (probeType(callee.recv) as? Ty.Cls)?.takeIf { it.name.startsWith("\$Ref\$") }?.let { classes[it.name]?.fields?.firstOrNull()?.second }
            if (ft != null && isRecvFn(ft) && fnSig(ft)!!.params.size == allArgs(e).size + 1 && (lookup("this") != null || owner != null))
                return invokeFn(genExpr(callee), CallE(callee, e.typeArgs, listOf(receiverOf(fnSig(ft)!!.params[0]) ?: NameE("this", line = line)) + e.args, e.lambda, line = e.line))
        }
        // `x.fn(args)` / `x?.fn(args)` for a local `fn: R.(A) -> X` or `fn: context(C) R.(A) -> X`: invoke with `x` as the receiver argument.
        // In a lambda `fn` can also be a property of the object around it. (One `is` check for all of this: with a nullable
        // `callee as? MemberE` next to it Kotlin/Native 2.4.21 takes the later `callee is MemberE` for true.)
        if (callee is MemberE) {
            val held = lookup(callee.n)?.t ?: capturedFnType(callee.n)
                // `x.fn()` for a property `fn: R.() -> X` of the object itself.
                ?: owner?.let { o -> o.fields.firstOrNull { it.first == callee.n }?.second }?.takeIf(::isRecvFn)
            val ft = held ?: (capturedFnType("\$outer") as? Ty.Cls)?.let { o -> classes[o.name]?.fields?.firstOrNull { it.first == callee.n }?.second }
            // The receiver may have that property too: with one argument missing it is not the one called.
            val missing = held != null && isRecvFn(ft!!) && lookup(callee.n) == null && fnSig(ft)!!.params.size == allArgs(e).size + 1
            if (ft != null && (isRecvFn(ft) || recvCtxCount(ft) > 0) && (missing || probeType(callee.recv)?.let { hasMemberNamed(it, callee.n) } != true)) {
                refuseValueVsExt(callee.n, probeType(callee.recv))
                val fn = if (held != null) NameE(callee.n, line = line) else MemberE(NameE("\$outer", line = line), callee.n, false, line = line)
                fun call(recv: E) = invokeFn(genExpr(fn), CallE(NameE(callee.n), e.typeArgs, listOf(recv) + e.args, e.lambda, line = e.line))
                return if (!callee.safe) call(callee.recv) else safe(callee.recv) { r -> withTemps(listOf(r)) { (x) -> call(x) } }
            }
        }
        // `fn(args)` in a lambda for such a property of the object around it: the receiver is implicit too.
        if (callee is MemberE && callee.implicit) {
            val ft = clsOf(probeType(callee.recv))?.fields?.firstOrNull { it.first == callee.n }?.second
            if (ft != null && isRecvFn(ft) && fnSig(ft)!!.params.size == allArgs(e).size + 1) receiverOf(fnSig(ft)!!.params[0])?.let { r ->
                return invokeFn(genExpr(callee), CallE(NameE(callee.n), e.typeArgs, listOf(r) + e.args, e.lambda, line = e.line))
            }
        }
        // A local variable that cannot be called does not hide a function (`fun f(random: Random) = random(random)`), nor
        // does one that only an extension `invoke` makes callable.
        if (callee is NameE && (funShadows || lookup(callee.n)?.let { callableItself(it.t) || callee.n !in funDecls && invokedByExt(it.t) } != true || (callee.n in classes && scopes.none { callee.n in it.vars }))) return genNamedCall(callee.n, e)
        if (callee is MemberE) {
            if (callee.safe) return safe(callee.recv) { r -> method(r, callee.n, e) }
            // `x!!.f()`: a member of the non-null type wins over an extension on the nullable type (`fun Long?.inv()`).
            if (callee.recv is UnE && callee.recv.op == UnOp.NOT_NULL) {
                val r = genExpr(callee.recv)
                nonNullRecv = true
                try { return method(r, callee.n, e) } finally { nonNullRecv = false }
            }
            return method(genExpr(callee.recv), callee.n, e)
        }
        return invokeValue(genExpr(callee), e) ?: fail("unsupported call")
    }

    /** The function type that a class implements (`class F : (Int) -> Int`). */
    private fun fnSuper(t: Ty): Ty? = (t as? Ty.Cls)?.let { classes[it.name] }?.supers?.map { Ty.Iface(it) }?.firstOrNull { fnSig(it) != null }

    /** Can a value of type [t] be called: a function, or an object with `operator fun invoke` (its own or of a function type)? */
    internal fun callable(t: Ty): Boolean = callableItself(t) || invokedByExt(t)
    private fun callableItself(t: Ty): Boolean = fnSig(t) != null || hasMemberNamed(t, "invoke") || fnSuper(t) != null
    /** `operator fun String.invoke(n: Int)` makes the strings callable. */
    private fun invokedByExt(t: Ty): Boolean = t !is Ty.NBox && (extFuns["invoke"]?.any { extMatches(t, it.params[0].type, it.typeParams) } == true || hasMext("invoke", t))

    /** `f(args)` for a value [f]; null if it is not [callable]. */
    internal fun invokeValue(f: Val, e: CallE): Val? = when {
        fnSig(f.t) != null -> invokeFn(f, e)
        hasMemberNamed(f.t, "invoke") || invokedByExt(f.t) -> method(f, "invoke", e)
        else -> fnSuper(f.t)?.let { invokeFn(Val(f.v, it, f.owned), e) }
    }

    internal val funDecls by lazy { prog.funs.associateBy { it.name } }
    internal val ifaceDecls by lazy { prog.ifaces.associate { i -> i.name to (nothingInstances[i.name]?.let { InterfaceD(i.name, i.methods, i.line, i.typeParams, (i.supers + it).distinct()) } ?: i) } }

    /** Simple argument expressions that can be duplicated into default arguments. */
    private val SIZES = setOf("size", "length", "lastIndex")

    internal fun simpleArg(a: E) = a is NameE || a is IntL || a is BoolL || a is CharL || a is DblL || a is NullL || (a is StrL && a.isConstant)

    /**
     * Positional arguments for a call of a function with [params]: named arguments are put in place (evaluated in
     * parameter order) and missing ones filled from defaults. A default may refer to earlier parameters (their
     * arguments are substituted when simple) and, for methods, to members of [cls] through [recv].
     */
    internal val normalized = HashMap<CallE, CallE>()

    private fun mentionsTypeParam(t: TypeRef, tps: List<String>): Boolean = t.name in tps || t.args.any { mentionsTypeParam(it, tps) }

    /** The arguments of [e] with the types of the parameters [ps] they are for; a spread argument is left out. Null: they do not fit. */
    private fun givenArgs(ps: List<Param>, e: CallE): List<Pair<TypeRef, E>>? {
        val vi = ps.indexOfFirst { it.vararg }
        var at = 0
        val given = e.args.map { a ->
            if (a is NamedE) (ps.firstOrNull { it.name == a.name }?.takeIf { !it.vararg } to a.e).let { (p, x) -> p?.type to x }
            else if (vi in 0..at) (if (isSpread(a)) null else ps[vi].type.args.single()) to a
            else (ps.getOrNull(at++) ?: return null).type to a
        } + listOfNotNull(e.lambda?.let { ps.lastOrNull()?.type to LambdaE(it, line = line) })
        return given.mapNotNull { (t, a) -> t?.let { it to a } }
    }

    /** Packs the positional arguments of a `vararg` parameter into a list (`*xs` passes a list through). */
    internal fun packVararg(params: List<Param>, e: CallE, typeParams: List<String> = emptyList()): CallE {
        val vi = params.indexOfFirst { it.vararg }
        if (vi < 0) return e
        val elemT = params[vi].type.args.single()
        val named = e.args.filterIsInstance<NamedE>()
        val pos = e.args.filter { it !is NamedE }
        // `vararg xs: T?` holds `Int?` for `T = Int`.
        fun item(t: TypeRef) = if (elemT.nullable) TypeRef(t.name, t.args, true) else t
        fun pack(items: List<E>): E {
            if (items.size == 1 && items[0] is UnE && (items[0] as UnE).op == UnOp.SPREAD) {
                // `*intArrayOf(...)` into a vararg (a list here): copied into a list, as Kotlin copies spread arrays.
                val x = (items[0] as UnE).e
                return if (probeType(x) is Ty.Arr) CallE(MemberE(x, "toList", false, line = line), emptyList(), emptyList(), null, line = line) else x
            }
            // A generic element type (`vararg xs: T`) is inferred from the items.
            // The callee's `T` is not the caller's `T` and not a class of the program with that name.
            val open = (items.isNotEmpty() || e.typeArgs.isNotEmpty()) && mentionsTypeParam(elemT, typeParams)
            val known = !open && try { resolve(elemT); true } catch (x: CompileError) { false }
            if (items.any(::isSpread)) return spreadBlock(items, if (known) listOf(elemT) else emptyList(), line) { NameE(it, line = line) }
            // `f<String>()` with `vararg xs: T`: the element type is the explicit type argument.
            if (!known && items.isEmpty()) {
                val ti = typeParams.indexOf(elemT.name)
                if (elemT.args.isEmpty() && ti >= 0 && e.typeArgs.size == typeParams.size)
                    return CallE(NameE("arrayListOf", line = line), listOf(item(e.typeArgs[ti])), emptyList(), null, line = line)
                // `val s: Set<Int> = setOf()`: the expected type names the element.
                val f = (e.callee as? NameE)?.n?.let { genericFuns[it] }
                if (f != null && elemT.args.isEmpty() && ti >= 0) LinkedHashMap<String, Ty>().also { bindExpectedRet(f, e, it) }[elemT.name]?.let {
                    return CallE(NameE("arrayListOf", line = line), listOf(item(tyRef(it))), emptyList(), null, line = line)
                }
                // `Tagged("a")` of `class Tagged<T>(tag: T, vararg more: T)`: the other arguments name the element.
                if (elemT.args.isEmpty() && ti >= 0) LinkedHashMap<String, Ty>().also { env ->
                    params.forEachIndexed { i, p ->
                        if (i != vi) (named.firstOrNull { it.name == p.name }?.e ?: pos.getOrNull(i))?.takeIf { it !is LambdaE }?.let { a -> probeType(a)?.let { unify(p.type, it, typeParams, env) } }
                    }
                }[elemT.name]?.let { return CallE(NameE("arrayListOf", line = line), listOf(item(tyRef(it))), emptyList(), null, line = line) }
                fail("empty generic vararg is not supported")
            }
            // None of the items may be null.
            if (!known && elemT.nullable && elemT.args.isEmpty() && elemT.name in typeParams)
                (probeType(CallE(NameE("arrayListOf", line = line), emptyList(), items, null, line = line)) as? Ty.ListTy)?.let { l ->
                    return CallE(NameE("arrayListOf", line = line), listOf(item(tyRef(l.elem))), items, null, line = line)
                }
            return CallE(NameE("arrayListOf", line = line), if (known) listOf(elemT) else emptyList(), items, null, line = line)
        }
        val nv = named.firstOrNull { it.name == params[vi].name }
        // `operator fun set(vararg i: K, value: V)` from `a[i, j] = v`: the value is the last positional argument.
        val n = (e.callee as? MemberE)?.n ?: (e.callee as? NameE)?.n
        val tail = if (n == "set" && nv == null && vi == params.size - 2 && named.none { it.name == params.last().name } && pos.size > vi) pos.takeLast(1) else emptyList()
        val pos0 = pos.dropLast(tail.size)
        val newPos = (if (nv != null) pos0 else if (pos0.size <= vi) (if (params[vi].default != null) pos0 else pos0 + pack(emptyList()).let { if (pos0.size < vi) NamedE(params[vi].name, it, line = line) else it }) else pos0.take(vi) + pack(pos0.drop(vi))) + tail
        val newNamed = named.map { if (it === nv) NamedE(it.name, pack(listOf(if (isSpread(it.e)) it.e else UnE(UnOp.SPREAD, it.e, line = line))), line = it.line) else it }
        return CallE(e.callee, e.typeArgs, newPos + newNamed, e.lambda, line = e.line)
    }
    internal fun normalize(params: List<Param>, e: CallE, recv: E? = null, cls: ClassInfo? = null, typeParams: List<String> = emptyList()): CallE =
        normalized[e] ?: normalize0(params, e, recv, cls, typeParams).also { normalized[e] = it }

    internal fun normalize0(params: List<Param>, e0: CallE, recv: E? = null, cls: ClassInfo? = null, typeParams: List<String> = emptyList()): CallE {
        val e = packVararg(params, e0, typeParams)
        val named = e.args.filterIsInstance<NamedE>()
        if (named.isEmpty() && allArgs(e).size >= params.size) return e
        if (e !== e0 && named.isEmpty() && allArgs(e).size >= params.size) return e
        if (named.isEmpty() && params.none { it.default != null }) return e
        val slots = arrayOfNulls<E>(params.size)
        val pos = e.args.filter { it !is NamedE }
        if (pos.size > params.size) return e
        pos.forEachIndexed { i, a -> slots[i] = a }
        for (na in named) {
            val i = params.indexOfFirst { it.name == na.name }
            if (i < 0) fail("unknown parameter '${na.name}'")
            if (slots[i] != null) fail("parameter '${na.name}' passed twice")
            slots[i] = na.e
        }
        if (e.lambda != null) { if (slots[params.lastIndex] != null) fail("too many arguments"); slots[params.lastIndex] = LambdaE(e.lambda, line = line) }
        for (i in params.indices) if (slots[i] == null) {
            val d = params[i].default ?: fail("missing argument '${params[i].name}'")
            lateinit var sub: Subst
            sub = Subst(emptyMap(), rw = { x ->
                val pi = if (x is NameE) params.indexOfFirst { it.name == x.n } else -1
                when {
                    x is LambdaE -> x // keeps the closure's identity stable across compile restarts
                    x is NameE && pi >= 0 -> {
                        val a = slots[pi] ?: fail("default argument refers to a later parameter")
                        if (!simpleArg(a)) fail("default argument referring to a non-trivial argument is not supported")
                        a
                    }
                    x is NameE && recv != null && cls != null && (cls.index(x.n) >= 0 || "\$prop\$${x.n}" in cls.methods) -> MemberE(recv, x.n, false, line = line)
                    x is NameE && x.n == "this" && recv != null -> recv
                    // The default of an extension's parameter: `endIndex: Int = size`.
                    x is NameE && x.n in SIZES && x.n !in globalVars && params[0].name == "this" -> MemberE(sub.e(NameE("this", line = line)), x.n, false, line = line)
                    x is CallE && x.callee is NameE && recv != null && cls != null && hasMethod(Ty.Cls(cls.name), x.callee.n) ->
                        CallE(MemberE(recv, x.callee.n, false, line = line), x.typeArgs, x.args.map { sub.e(it) }, x.lambda?.let { sub.block(it) }, line = line)
                    else -> null
                }
            })
            val dv = sub.e(d)
            // A vararg default `= intArrayOf(1, 2)` is an array: copied into the list the vararg is lowered to.
            slots[i] = if (params[i].vararg && probeType(dv) is Ty.Arr) CallE(MemberE(dv, "toList", false, line = line), emptyList(), emptyList(), null, line = line) else dv
        }
        return CallE(e.callee, e.typeArgs, slots.map { it!! }, null, line = e.line)
    }

    /** Parameters (with defaults) of the method [n] as declared in [ci] or the nearest supertype declaring defaults. */
    internal fun methodParams(ci: ClassInfo, n: String): List<Param>? {
        val own = ci.methods[n]?.params ?: return null
        if (own.any { it.default != null }) return own
        for (s in ci.ancestors + ci.supers) {
            classes[s]?.methods?.get(n)?.params?.takeIf { ps -> ps.any { it.default != null } }?.let { return it }
            ifaceDecls[s]?.methods?.firstOrNull { it.name == n }?.params?.takeIf { ps -> ps.any { it.default != null } }?.let { return it }
        }
        return own
    }

    /** Whether `recv[i]` is handled by the built-in indexing paths (or a class `get`/`set`); otherwise it is an extension operator call. */
    internal fun builtinIndexable(recv: E, set: Boolean): Boolean = when (val t = probeType(recv)) {
        null, is Ty.Cls, is Ty.Iface, is Ty.Arr, is Ty.MapTy, is Ty.ListTy -> true
        Ty.Str, Ty.Args -> !set
        else -> false
    }

    /**
     * The variables that still move at their last use, and those that every open scope releases. A probe that reads a
     * variable for the last time moves it; without the way back the real code would copy it and nothing would release it.
     */
    internal inner class Moves {
        private val nodes = HashSet(moveNodes); private val refs = scopes.map { ArrayList(it.refs) }
        fun restore() {
            moveNodes.clear(); moveNodes.addAll(nodes)
            refs.forEachIndexed { i, saved -> scopes[i].refs.let { if (it.size != saved.size) { it.clear(); it.addAll(saved) } } }
        }
    }

    /**
     * Code-generation state saved before a probe (code generated only to learn a type) and restored after it: the IR
     * builders, the current block, move/reference bookkeeping, and the generic function instances requested meanwhile
     * (so a probe never leaves instances behind; real generation requests them again). Step 3a of
     * docs/constraint-solver-plan.md: lambda bodies with stub types (3b) are probed through this.
     */
    internal inner class Snapshot {
        private val moves = Moves()
        private val sf = funcs.length; private val sb = body.length; private val sa = allocas.length
        private val sc = cur; private val st = term; private val sn = scopes.size
        private val sr = HashSet(refVals)
        private val si = HashSet(instances.keys); private val sp = pending.size; private val sic = HashSet(instCls.keys)
        private val srq = requested.size
        fun restore() {
            funcs.setLength(sf); body.setLength(sb); allocas.setLength(sa); cur = sc; term = st
            // Scopes a compile error left open: their variables have no storage any more.
            while (scopes.size > sn) scopes.removeAt(scopes.size - 1)
            moves.restore(); refVals.clear(); refVals.addAll(sr)
            instances.keys.retainAll(si); instCls.keys.retainAll(sic)
            if (pending.size > sp) pending.subList(sp, pending.size).removeAll { it !in si }
            if (requested.size > srq) requested.subList(srq, requested.size).clear()
        }
    }

    /** Runs [block] as a probe: everything it generates is rolled back ([Snapshot]); a compile error yields null. */
    internal inline fun <T> probe(block: () -> T): T? {
        val snap = Snapshot()
        return try { block() } catch (x: CompileError) { null } finally { snap.restore() }
    }

    /** Values given to a [returnLocal] while its type is looked for, and the types found. */
    private val returnValues = HashMap<String, ArrayList<Pair<E, Ty>>>()
    private val returnTypes = HashMap<String, Ty>()

    /** A lambda body left by `return@label value` ([returnLocal]): a dry run finds the values, their common type is the local's. */
    private fun genByReturnLocal(e: WhenE): Val {
        val n = returnLocal(e)!!
        val vs = ArrayList<Pair<E, Ty>>()
        returnValues[n] = vs
        // The run ends at the read of the still undeclared local; an error before it is reported by the real run below.
        try { probe { genWhen(e) } } finally { returnValues.remove(n) }
        val t = if (vs.isEmpty()) Ty.UnitV else joinTypes(vs.map { it.first }, vs.map { it.second })
        returnTypes[n] = if (t == Ty.Unit) Ty.UnitV else t
        try { return genWhen(e) } finally { returnTypes.remove(n) }
    }

    /** Type of [e] without emitting code (generation is rolled back), or null if it does not compile. */
    internal fun probeType(e: E): Ty? = probe { genExpr(e).t }

    /** The type of the variable of `for (x in iter)`, or null when it is not a range, list, array or string. */
    internal fun loopVarType(iter: E): Ty? {
        val r = (if (iter is BinE && iter.op == BinOp.STEP) iter.l else iter) as? BinE
        if (r == null || r.op !in setOf(BinOp.RANGE, BinOp.UNTIL, BinOp.DOWN_TO))
            return when (val t = probeType(iter)) { is Ty.Arr -> t.elem; Ty.Str -> Ty.Char; is Ty.ListTy -> t.elem
                is Ty.Cls, is Ty.Iface -> {
                    fun call(r: E, n: String) = CallE(MemberE(r, n, false, line = iter.line), emptyList(), emptyList(), null, line = iter.line)
                    probeType(call(call(iter, "iterator"), "next")) ?: probeType(call(iter, "next"))
                }
                else -> null }
        val lo = probeType(r.l) ?: return null; val hi = probeType(r.r) ?: return null
        val wide = setOf(Ty.I64, Ty.U64)
        return when {
            lo is Ty.Cls || lo is Ty.Iface || hi is Ty.Cls || hi is Ty.Iface -> null
            lo == Ty.Char && hi == Ty.Char -> Ty.Char
            lo.isUnsigned || hi.isUnsigned -> if (lo in wide || hi in wide) Ty.U64 else Ty.U32
            else -> if (lo in wide || hi in wide) Ty.I64 else Ty.I32
        }
    }

    /** [probeType] with extra names in scope (lambda parameters of known types). */
    internal fun probeWith(ps: List<Pair<String, Ty>>, e: E): Ty? {
        if (ps.isEmpty()) return probeType(e)
        scopes.add(Scope().also { sc -> ps.forEach { (n, t) -> sc.vars[n] = Local("%probe.$n", t, false) } })
        try { return probeType(e) } finally { scopes.removeAt(scopes.size - 1) }
    }

    internal val secondaryCache = HashMap<CallE, String>()

    /** The secondary-constructor factory `C$sec$k` a constructor call resolves to, or null for the primary constructor. */
    private fun fits(args: List<Ty?>, ps: List<Param>, exact: Boolean) = args.indices.all { i ->
        val pt = resolveOrNull(ps[i].type); val at = args[i]
        at == null || pt == null || at == pt || at == Ty.Nothing || (!exact && (statically(at, pt) || at.isInt && pt.isInt && pt.rank >= at.rank || (at.v0isNull() && pt.llvm == "ptr")))
    }

    /** The companion object of the class [n] if `n(…)` means its `invoke`: it has one, and no constructor takes the arguments of [e]. */
    private fun companionCalled(n: String, e: CallE): String? {
        val comp = prog.companions[n]?.first?.takeIf { c -> hasMemberNamed(Ty.Cls(c), "invoke") } ?: return null
        val args = allArgs(e)
        val ctors = listOfNotNull((classDecls[n] ?: genericClasses[n])?.ctorParams?.takeIf { it.firstOrNull()?.name != IMPLICIT_PRIMARY }) + funDecls.filterKeys { it.startsWith("$n\$sec\$") }.values.map { it.params }
        if (args.any { it is NamedE } || ctors.any { ps -> ps.any { it.vararg } }) return null
        val sized = ctors.filter { ps -> args.size in ps.count { it.default == null }..ps.size }
        return comp.takeIf { sized.isEmpty() || args.map { probeType(it) }.let { ats -> sized.none { fits(ats, it, false) } } }
    }

    internal fun secondaryFor(n: String, e: CallE): String? {
        val facs = funDecls.keys.filter { it.startsWith("$n\$sec\$") }
        if (facs.isEmpty() || e.args.any { it is NamedE }) return null
        secondaryCache[e]?.let { return it.ifEmpty { null } }
        val args = allArgs(e)
        val cands = (listOf(n to classDecls.getValue(n).ctorParams).filter { (_, ps) -> ps.firstOrNull()?.name != IMPLICIT_PRIMARY } + facs.map { it to funDecls.getValue(it).params })
            .filter { (_, ps) -> args.size in ps.count { it.default == null }..ps.size }
        val pick = if (cands.size <= 1) cands.firstOrNull()?.first ?: n else {
            val ats = args.map { probeType(it) }
            cands.firstOrNull { fits(ats, it.second, true) }?.first ?: cands.firstOrNull { fits(ats, it.second, false) }?.first ?: n
        }
        secondaryCache[e] = if (pick == n) "" else pick
        return if (pick == n) null else pick
    }
    internal fun Ty.v0isNull() = this == Ty.RawPtr

    /** Calls whose context arguments were filled in already. */
    internal val ctxFilled = HashSet<CallE>() // CallE has identity equality

    internal fun fits(from: Ty, to: Ty): Boolean = from == to || isAny(to) ||
        (from is Ty.Cls && to is Ty.Iface && to.name in classes.getValue(from.name).supers) ||
        (from is Ty.Cls && to is Ty.Cls && to.name in classes.getValue(from.name).ancestors) ||
        (from is Ty.Iface && to is Ty.Iface && ifaceDecls[from.name]?.supers?.contains(to.name) == true)

    /** The receivers whose members code named without a receiver, while a lambda is run dry: [Local]s, or [OUTER] for those its class holds. */
    private var usedReceivers: MutableSet<Any>? = null
    /** Only the type of a lambda's body and what it uses are wanted: no classes for the lambdas in it. */
    private var inDryRun = false
    private val OUTER = "\$outer"

    /**
     * What [make] gives for the innermost of the receivers around the current code for which it compiles: the lambdas with
     * receiver and the extension function that it is in, then those that the current closure captured. Null when there is no choice.
     */
    private fun ofReceiver(make: (E) -> E): Val? {
        val rs = receivers()
        if (rs.size == 1 && rs[0].holder != OUTER) { usedReceivers?.add(rs[0].holder); return null }
        for (r in rs) {
            val e = make(r.e)
            if (probeType(e) == null) continue
            usedReceivers?.add(r.holder)
            return genExpr(e)
        }
        return null
    }

    /** A receiver around the current code: the expression reading it, its type, and what holds it (see [usedReceivers]). */
    private class Receiver(val e: E, val t: Ty, val holder: Any)

    private fun receivers(): List<Receiver> =
        scopes.reversed().flatMap { sc -> sc.vars.entries.filter { it.key.startsWith("\$ctx\$r") }.sortedByDescending { it.key.drop(6).toInt() }.map { Receiver(NameE(it.key, line = line), it.value.t, it.value) } } +
            (owner?.let { o -> around(o).map { (e, t) -> Receiver(e, t, OUTER) } } ?: emptyList())

    /** The innermost receiver around the current code, the object of the current method last, that can be used as a [t]. */
    private fun receiverOf(t: Ty): E? = (receivers() + listOfNotNull(owner?.takeIf { !isClosure(it) }?.let { Receiver(NameE("\$self", line = line), Ty.Cls(it.name), OUTER) }))
        .firstOrNull { fits(it.t, t) }?.let { usedReceivers?.add(it.holder); it.e }

    private fun isClosure(c: ClassInfo) = c.name.startsWith("\$Lam")

    /** Whether [n] is a declaration of the program or of the part of the library compiled with it, or a common function of the language. */
    private fun isDeclared(n: String) = n in sigs || n in funDecls || n in genericFuns || n in classes || n in classDecls || n in genericClasses || n in globalVars ||
        "\$get\$$n" in sigs || n in prog.companions || n in CONSTS || n.startsWith("\$") || n in FREE_FUNS && n !in memberNames

    /** The names of the methods that the program's classes and interfaces declare: `check(x)` may be one of them. */
    private val memberNames by lazy { (prog.classes.flatMap { it.methods } + prog.ifaces.flatMap { it.methods }).mapTo(HashSet()) { it.name } }

    /** The names of the variables and parameters declared in [b]. */
    private fun boundNames(b: Block): Set<String> {
        val res = HashSet<String>()
        object : Subst(emptyMap(), srw = { s -> if (s is VarS) res.add(s.name) else if (s is ForS) res.add(s.name); null }) {
            override fun block(b: Block, declared: String?): Block { res.addAll(b.params); declared?.let { res.add(it) }; if (b.params.isEmpty()) res.add("it"); return super.block(b, declared) }
        }.block(b)
        return res
    }

    /** The innermost implicit value (receiver, context parameter, `this` of the class) of type [t]. */
    internal fun ctxArg(t: Ty): E {
        var thisSeen = false
        for (i in scopes.indices.reversed()) {
            val vs = scopes[i].vars.entries.filter { it.key.startsWith("\$ctx\$") && fits(it.value.t, t) }
            if (vs.isNotEmpty()) return NameE(vs.maxBy { it.key.drop(6).toIntOrNull() ?: -1 }.key, line = line)
            // An implicit receiver (`with(c) { ... }`, an extension's `this`) can be named only while no inner `this` shadows it.
            val th = scopes[i].vars["this"] ?: continue
            if (!thisSeen && fits(th.t, t)) return NameE("this", line = line)
            thisSeen = true
        }
        owner?.let { o -> if (fits(Ty.Cls(o.name), t)) return NameE("this", line = line) }
        fail("no context argument of type $t in scope")
    }

    /** [e] with the context arguments of [ps] inserted (positional, or named when [e] uses named arguments). */
    internal fun withCtx(ps: List<Param>?, e: CallE, tenvFor: (TypeRef) -> Ty = { resolve(it) }): CallE? {
        if (ps == null || ps.none { it.ctx } || e in ctxFilled) return null
        val named = e.args.any { it is NamedE }
        val args = ArrayList(e.args)
        if (named) { for (p in ps) if (p.ctx && args.none { (it as? NamedE)?.name == p.name }) args.add(0, NamedE(p.name, ctxArg(tenvFor(p.type)))) }
        else ps.forEachIndexed { i, p -> if (p.ctx) args.add(minOf(i, args.size), ctxArg(tenvFor(p.type))) }
        return CallE(e.callee, e.typeArgs, args, e.lambda).also { it.line = e.line; ctxFilled.add(it) }
    }

    internal fun genNamedCall(n: String, e00: CallE): Val {
        // `iterator { yield(x) }` where `this` has its own `iterator()`.
        val builder = n == "iterator" && e00.lambda != null && funDecls[n]?.name in compilationContext.libFuns
        // A member of the implicit receiver wins over a top-level function with context parameters.
        if (!builder && lookup(n) == null && extRecvHas(n, true)) return method(genExpr(NameE("\$this_ext", line = line)), n, e00)
        // Another member extension applicable to the extension receiver: `fun T.a() = b()` calls `this.b()` (`fun T.b()`).
        if (lookup(n) == null) lookup("\$this_ext")?.let { l -> if (hasMext(n, l.t)) return method(genExpr(NameE("\$this_ext", line = line)), n, e00) }
        if (!builder && lookup(n) == null && n in funDecls && n !in LiftedLocals.names && e00 !in ctxFilled) lookup("this")?.let { l ->
            val rt = l.t
            if ((rt is Ty.Cls || rt is Ty.Iface) && hasMember(rt, methodName(rt, n, e00)) && (rt !is Ty.Cls || classes.getValue(rt.name).index(n) < 0 || hasMethod(rt, n))) return method(genExpr(NameE("this", line = line)), n, e00)
        }
        // `Registry()` for an `object Registry` with an `operator fun invoke()`: only its `$init$` function creates it.
        if (n in classDecls && lookup(n) == null && "\$init\$$n" in funDecls && !curFunKey.startsWith("null.\$init\$$n.")) return method(genExpr(e00.callee), "invoke", e00)
        if (n in prog.companions && lookup(n) == null) companionCalled(n, e00)?.let { return method(genNamedCall("\$get\$$it", CallE(NameE("\$get\$$it", line = line), emptyList(), emptyList(), null, line = line)), "invoke", e00) }
        val e0 = if (lookup(n) == null) withCtx(funDecls[n]?.params, e00) ?: e00 else e00
        if (n in classDecls && lookup(n) == null) secondaryFor(n, e0)?.let { return genNamedCall(it, e0) }
        owner?.let { o -> val i = o.index(n); if (i >= 0 && methodName(Ty.Cls(o.name), n, e0) !in o.methods && callable(o.fields[i].second)) {
            if (fnSig(o.fields[i].second) == null) return invokeValue(property(Val("%this", Ty.Cls(o.name)), n), e0)!!
            // `f()` for a property `f: R.() -> X`: `this` is the receiver.
            val self = isRecvFn(o.fields[i].second) && fnSig(o.fields[i].second)!!.params.size == allArgs(e0).size + 1
            return invokeFn(property(Val("%this", Ty.Cls(o.name)), n), if (self) CallE(e0.callee, e0.typeArgs, listOf(NameE("this", line = line)) + e0.args, e0.lambda, line = e0.line) else e0)
        } }
        /** `check(true)` in a class with a method `check(s: String)` means the built-in one. */
        fun memberTakes(self: E): Boolean = probeType(CallE(MemberE(self, n, false, line = line), e0.typeArgs, e0.args, e0.lambda, line = line)) != null
        owner?.let { o -> if (!builder && methodName(Ty.Cls(o.name), n, e0) in o.methods && (n !in FREE_FUNS || n in funDecls || memberTakes(NameE("\$self", line = line)))) return callMethod(Val("%this", Ty.Cls(o.name)), o, n, e0) }
        // `compareBy<T> { }` names only the element type; further selectors are `thenBy`.
        if ((n == "compareBy" || n == "compareByDescending") && funDecls[n]?.name in compilationContext.libFuns) {
            if (e0.typeArgs.size == 1) return withExpected(e0, resolve(TypeRef("Comparator", e0.typeArgs, false))) { genNamedCall(n, CallE(e0.callee, emptyList(), e0.args, e0.lambda, line = line)) }
            if (n == "compareBy" && e0.args.size > 1)
                return e0.args.drop(1).fold(genNamedCall(n, CallE(e0.callee, e0.typeArgs, e0.args.take(1), null, line = line))) { c, a ->
                    method(c, "thenBy", CallE(MemberE(e0.callee, "thenBy", false, line = line), emptyList(), listOf(a), null, line = line)) }
        }
        // `compareValuesBy(a, b, { it.x }, { it.y })`: the library has the form with one selector.
        if (n == "compareValuesBy" && e0.args.size > 3 && funDecls[n]?.name in compilationContext.libFuns)
            return withTemps(e0.args.take(2).map { genExpr(it) }) { (a, b) ->
                fun by(selectors: List<E>): E = CallE(e0.callee, emptyList(), listOf(a, b) + selectors, null, line = line)
                withTemps(listOf(genExpr(by(e0.args.subList(2, 3))))) { (first) ->
                    genExpr(IfE(BinE(BinOp.NE, first, IntL(0, false)), Block(listOf(ExprS(first))), Block(listOf(ExprS(by(e0.args.drop(3)))))))
                }
            }
        // `generateSequence { next }` and `generateSequence({ seed }) { next }`: the library has a function for each overload.
        if (n == "generateSequence" && funDecls[n]?.name in compilationContext.libFuns) {
            val first = e0.args.firstOrNull().let { if (it is NamedE) it.e else it }
            if (allArgs(e0).size == 1) return genNamedCall("kxGenerate", e0)
            if (first is LambdaE || first != null && probeType(first)?.let { fnSig(it) } != null)
                return genNamedCall(if (probe { genNamedCall("kxGenerateFromSome", e0).t } != null) "kxGenerateFromSome" else "kxGenerateFrom", e0)
        }
        // `maxOf(a, b, c)`: the library has the form with two arguments.
        if ((n == "maxOf" || n == "minOf") && e0.args.size > 2 && e0.args.none { it is NamedE } && funDecls[n]?.let { it.name in compilationContext.libFuns && it.params.size == 2 } == true)
            return genNamedCall(n, CallE(e0.callee, e0.typeArgs, listOf(CallE(e0.callee, e0.typeArgs, e0.args.dropLast(1), null, line = line), e0.args.last()), null, line = line))
        val e = (funDecls[n]?.params ?: classDecls[n]?.ctorParams?.takeIf { n !in PRELUDE_EXCEPTIONS || e0.args.any { a -> a is NamedE } })?.let { normalize(it, e0, typeParams = funDecls[n]?.typeParams ?: classDecls[n]?.typeParams.orEmpty()) } ?: e0
        // So does a method of a receiver around the code, if it takes these arguments.
        if (n in FREE_FUNS && n in memberNames && n !in sigs)
            for (r in receivers() + listOfNotNull(lookup("this")?.let { Receiver(NameE("this", line = line), it.t, it) })) {
                if (!hasMember(r.t, n) || !memberTakes(r.e)) continue
                usedReceivers?.add(r.holder)
                return method(genExpr(r.e), n, e0)
            }
        // User-declared functions and classes shadow the built-in ones (e.g. a user `fun check`).
        if (n !in sigs && n !in classes) when (n) {
            "kxExcName" -> return exceptionName(e.args.single())
            IS_INIT -> return isInitialized(e.args.single())
            in ARC_BUILTINS -> return genArcBuiltin(n, e)
            in MATH_FUNS -> if (e.args.size == 1) return genExpr(e.args[0]).let { a -> mathCall(MATH_FUNS.getValue(n), if (a.t == Ty.F32) Ty.F32 else Ty.F64, a) }
            "atan2" -> if (e.args.size == 2) { val a = genExpr(e.args[0]); val b = genExpr(e.args[1]); return mathCall(n, if (a.t == Ty.F32 && b.t == Ty.F32) Ty.F32 else Ty.F64, a, b) }
            // The greater of two numbers of one type (`max(1, 2L)`: Long); NaN if either is NaN.
            "max", "min", "kxMax", "kxMin" -> if (e.args.size == 2) {
                val a = genExpr(e.args[0]); val b = genExpr(e.args[1]); val isMax = n.endsWith("ax")
                if (a.t.isFp && b.t.isFp) return mathCall(if (isMax) "maximum" else "minimum", numType(a, b), a, b)
                val (x, y) = if (a.t.isNum && b.t.isNum && a.t != b.t) numType(a, b).let { coerce(a, it) to coerce(b, it) } else a to b
                return withTemps(listOf(x, y)) { (l, r) -> genExpr(IfE(BinE(if (isMax) BinOp.GE else BinOp.LE, l, r, line = line), Block(listOf(ExprS(l, line = line))), Block(listOf(ExprS(r, line = line))), line = line)) }
            }
            "sqrt", "kotlin.math.sqrt", "abs", "kotlin.math.abs" -> {
                val a = genExpr(e.args.single())
                if (n.endsWith("abs") && a.t.isInt) {
                    val w = coerce(a, if (a.t == Ty.I64) Ty.I64 else Ty.I32)
                    val neg = emitT("sub ${w.t.llvm} 0, ${w.v}")
                    return Val(emitT("select i1 ${emitT("icmp slt ${w.t.llvm} ${w.v}, 0")}, ${w.t.llvm} $neg, ${w.t.llvm} ${w.v}"), w.t)
                }
                if (a.t == Ty.F32) return Val(emitT("call float @llvm.${if (n.endsWith("sqrt")) "sqrt" else "fabs"}.f32(float ${a.v})"), Ty.F32)
                val fn = if (n.endsWith("sqrt")) "llvm.sqrt.f64" else "llvm.fabs.f64"
                return Val(emitT("call double @$fn(double ${coerce(a, Ty.F64).v})"), Ty.F64)
            }
            "ArrayDeque" -> if (e.args.size == 1 && "kxDequeOf" in funDecls) {
                // `ArrayDeque(capacity)`, `ArrayDeque(elements)`.
                val t = probeType(e.args[0])
                if (t?.isInt == true) return genNamedCall(n, CallE(e.callee, e.typeArgs, emptyList(), null, line = line))
                val list = if (t is Ty.ListTy) e.args[0] else CallE(MemberE(e.args[0], "toList", false, line = line), emptyList(), emptyList(), null, line = line)
                return genNamedCall("kxDequeOf", CallE(NameE("kxDequeOf", line = line), e.typeArgs, listOf(list), null, line = line))
            }
            "StringBuilder" -> {
                if (e.args.size > 1) fail("StringBuilder expects at most one argument")
                val sb = emitT("call ptr @rt_sb_new()")
                e.args.singleOrNull()?.let { a -> val v = genExpr(a); if (v.t == Ty.Str) appendVal("rt_sb_", "ptr $sb, ", v) else releaseIfOwned(v) }
                return Val(sb, Ty.SB, true)
            }
            "HashMap", "hashMapOf", "mutableMapOf", "LinkedHashMap", "linkedMapOf", "mapOf" -> {
                // `mapOf(k to v, ...)`: the pairs are put in order; without type arguments the expected type or the pairs give them.
                fun pair(a: E): Pair<E, E>? = (a as? CallE)?.takeIf { it.args.size == 1 && it.lambda == null && (it.callee as? MemberE)?.n == "to" }?.let { (it.callee as MemberE).recv to it.args[0] }
                if ("kxMapOf" in funDecls && e.args.any { pair(it) == null }) {
                    val list = CallE(NameE("arrayListOf", line = line), emptyList(), e.args, null, line = line)
                    return genNamedCall("kxMapOf", CallE(NameE("kxMapOf", line = line), e.typeArgs, listOf(list), null, line = line))
                }
                val pairs = e.args.map { pair(it) ?: fail("$n arguments must be `key to value` pairs") }
                val exp = expected.lastOrNull { it.first === e }?.second?.takeIf { mapArgs(it) != null }
                if (e.typeArgs.size != 2 && pairs.isEmpty() && exp == null) fail("$n needs explicit key/value types, e.g. $n<Int, Long>()")
                // `"b" to listOf()`: the other pairs tell the type.
                fun join(xs: List<E>, what: String): Ty {
                    val known = xs.mapNotNull { x -> probeType(x)?.let { x to it } }.ifEmpty { fail("cannot infer the $what type of $n") }
                    if (known.all { isPairCall(it.first) }) joinPairs(known.map { it.second })?.let { return it }
                    // Only nulls: nothing is known about the values that other maps of this type may hold.
                    if (known.all { it.first is NullL }) return if ("Any" in ifaces) Ty.Iface("Any") else throw NeedAny()
                    return joinTypes(known.map { it.first }, known.map { it.second })
                }
                val t = (if (e.typeArgs.size == 2) mapTy(resolve(e.typeArgs[0]), resolve(e.typeArgs[1])) else exp
                    ?: mapTy(join(pairs.map { it.first }, "key"), join(pairs.map { it.second }, "value")))
                if (t is Ty.Cls) {
                    val (kt, vt) = mapArgs(t) ?: throw missing.values.last()
                    return withTemps(listOf(genExpr(CallE(NameE(OBJ_MAP, line = line), listOf(tyRef(kt), tyRef(vt)), emptyList(), null, line = line)))) { (x) ->
                        for ((k, v) in pairs) releaseIfOwned(genExpr(CallE(MemberE(x, "put", false, line = line), emptyList(), listOf(k, v), null, line = line)))
                        genExpr(x)
                    }
                }
                t as Ty.MapTy
                val m0 = emitT("call ptr @${if (t.k == Ty.Str) "rt_smap_new" else "rt_map_new"}()")
                // Reference values: the map owns them and releases them on overwrite and with itself.
                val m = releaseFn(t.v)?.let { emitT("call ptr @rt_map_with_vrel(ptr $m0, ptr $it)") } ?: m0
                for ((k, v) in pairs) {
                    val kv = genExpr(k)
                    val vv = if (t.v.isRef) consume(coerce(argFor(v, t.v, true), t.v)) else coerce(genExpr(v), t.v)
                    emit("call void @rt_map_put(ptr $m, i64 ${mapKey(kv, t)}, i64 ${toSlot(vv)})")
                    releaseIfOwned(kv)
                }
                return Val(m, t, true)
            }
            "IntArray", "LongArray", "DoubleArray", "FloatArray", "ByteArray", "BooleanArray", "CharArray", "UIntArray", "ULongArray", "ShortArray", "UByteArray", "UShortArray" -> {
                val et = when (n) { "ShortArray" -> Ty.I32; "UByteArray", "UShortArray" -> Ty.U32; "ByteArray" -> Ty.I8; "IntArray" -> Ty.I32; "LongArray" -> Ty.I64; "FloatArray" -> Ty.F32; "BooleanArray" -> Ty.I1; "CharArray" -> Ty.Char; "UIntArray" -> Ty.U32; "ULongArray" -> Ty.U64; else -> Ty.F64 }
                initByValue(e)?.let { return genExpr(it) }
                val lam = initLambda(e)
                if (e.args.size != (if (lam != null && e.lambda == null) 2 else 1)) fail("$n(${e.args.size} arguments) is not supported")
                if (lam != null) return initLoop(e.args[0], lam, et, { sz, t -> Val(emitT("call ptr @rt_arr_new(i64 ${checkArrSize(coerce(sz, Ty.I64)).v}, i64 ${t.size})"), Ty.Arr(t), true) }) { c, i, v ->
                    emit("store ${et.llvm} ${coerce(v, et).v}, ptr ${emitT("getelementptr ${et.llvm}, ptr ${emitT("getelementptr i8, ptr ${c.v}, i64 8")}, i32 $i")}")
                }
                val size = checkArrSize(coerce(genExpr(e.args.single()), Ty.I64))
                return Val(emitT("call ptr @rt_arr_new(i64 ${size.v}, i64 ${et.size})"), Ty.Arr(et), true)
            }
            COLL_LIT -> fail("collection literals need an explicitly typed target (val x: List<Int> = [...])")
            // Coroutine primitives used by the kotlinx.coroutines library (Kotlinx.kt).
            "kxCoSuspend" -> { coSuspend(); return Val("", Ty.Unit) }
            // `a === b` of two `Any`s, which programs cannot write (see [identity]): the library handles boxed values itself.
            "kxSame" -> { val a = genExpr(e.args[0]); val b = genExpr(e.args[1])
                val same = emitT("icmp eq ptr ${a.v}, ${b.v}"); releaseIfOwned(a); releaseIfOwned(b); return Val(same, Ty.I1) }
            // UTF-8 byte length / byte i of a string (String.encodeToByteArray in the prelude).
            "kxStrBytes" -> { val v = genExpr(e.args[0]); val n = emitT("trunc i64 ${libcCall("strlen", listOf(v.v))} to i32"); releaseIfOwned(v); return Val(n, Ty.I32) }
            "kxStrByte" -> { val v = genExpr(e.args[0]); val i = coerce(genExpr(e.args[1]), Ty.I64)
                val b = emitT("load i8, ptr ${emitT("getelementptr i8, ptr ${v.v}, i64 ${i.v}")}"); releaseIfOwned(v); return Val(b, Ty.I8) }
            // `s[i]` for an index known to be in range: the check counts the length of the string.
            "kxStrChar" -> { val v = genExpr(e.args[0]); val i = coerce(genExpr(e.args[1]), Ty.I64)
                val c = strChar(emitT("getelementptr i8, ptr ${v.v}, i64 ${i.v}")); releaseIfOwned(v); return Val(c, Ty.Char) }
            "kxCoStart" -> {
                // Creates the coroutine of a `suspend () -> Unit` value without running it; the handle as a Long.
                val f = genExpr(e.args.single())
                val ii = (f.t as? Ty.Iface)?.takeIf { isSuspFnName(it.name) }?.let { ifaces.getValue(it.name) } ?: fail("kxCoStart needs a suspend function value")
                if (f.owned) fail("kxCoStart needs a stored function value")
                if (ii.methods.getValue("invoke").params.isNotEmpty()) fail("kxCoStart needs a suspend () -> Unit")
                if (compilationContext.clrObjects) {
                    // The record ABI has no vtable. The initial call returns the heap frame and does not run the body.
                    val targets = classes.values.mapNotNull { c ->
                        if (ii.name !in c.supers) null else c.impl["invoke"]?.let { impl -> clrObjectId(c.name) to "m.$impl.invoke" }
                    }.sortedBy { it.first }
                    if (targets.isEmpty()) {
                        emit("call void @rt_panic(ptr ${cstr(ClrObj.PANIC_DISPATCH)})")
                        emit("unreachable"); term = true
                        startBlock(label("costart.none"))
                        return Val("0", Ty.I64)
                    }
                    val id = emitT("load i64, ptr ${emitT("getelementptr i8, ptr ${f.v}, i64 ${ClrObj.OFF_ID}")}")
                    val join = label("costart.end")
                    val incoming = ArrayList<Pair<String, String>>()
                    for ((cid, callee) in targets) {
                        val yes = label("costart.hit"); val no = label("costart.miss")
                        condBr(emitT("icmp eq i64 $id, $cid"), yes, no)
                        startBlock(yes)
                        val h = emitT("call ptr @$callee(ptr ${f.v}, ptr null)")
                        val from = cur
                        if (!term) { br(join); incoming.add(h to from) }
                        startBlock(no)
                    }
                    emit("call void @rt_panic(ptr ${cstr(ClrObj.PANIC_DISPATCH)})")
                    emit("unreachable"); term = true
                    startBlock(join)
                    val handle = when {
                        incoming.isEmpty() -> "null"
                        else -> emitT("phi ptr " + incoming.joinToString(", ") { "[ ${it.first}, %${it.second} ]" })
                    }
                    return Val(emitT("ptrtoint ptr $handle to i64"), Ty.I64)
                }
                val vt = emitT("load ptr, ptr ${emitT("getelementptr i8, ptr ${f.v}, i64 8")}")
                val fp = emitT("load ptr, ptr ${emitT("getelementptr ptr, ptr $vt, i64 ${slots.indexOf("invoke") + VT_HEADER}")}")
                val h = emitT("call ptr $fp(ptr ${f.v}, ptr null)")
                return Val(emitT("ptrtoint ptr $h to i64"), Ty.I64)
            }
            "kxCoResume" -> {
                // Resumes a coroutine handle; true when it has finished.
                val h = emitT("inttoptr i64 ${coerce(genExpr(e.args.single()), Ty.I64).v} to ptr")
                emit("call void @llvm.coro.resume(ptr $h)")
                return Val(emitT("call i1 @llvm.coro.done(ptr $h)"), Ty.I1)
            }
            "kxCoDestroy" -> {
                emit("call void @llvm.coro.destroy(ptr ${emitT("inttoptr i64 ${coerce(genExpr(e.args.single()), Ty.I64).v} to ptr")})")
                return Val("", Ty.Unit)
            }
            "println", "print" -> {
                if (e.args.size > 1) fail("$n expects at most one argument")
                val a = e.args.singleOrNull()
                if (a is StrL && isQuiet(a)) for (p in a.parts) {
                    when (p) {
                        is StrText -> if (p.s.isNotEmpty()) emit("call void @rt_print_str(ptr ${cstr(p.s)})")
                        is E -> appendVal("rt_print_", "", genExpr(p))
                    }
                } else if (a != null) {
                    val v = genExpr(a)
                    appendVal("rt_print_", "", v)  // releases an owned nullable-primitive box
                }
                if (n == "println") emit("call void @rt_newline()")
                return Val("", Ty.Unit)
            }
            "\$throw" -> if (excMode) {
                throwValue(genArg(e.args.single()))
                return Val("undef", Ty.Nothing)
            } else {
                // Without `try` in the program: `throw E(msg)` of a standard exception type terminates like an uncaught exception.
                val x = e.args.single()
                val en = ((x as? CallE)?.callee as? NameE)?.n
                if (en == null || en !in EXCEPTIONS || x.args.size > 1) fail("only throwing standard exceptions (e.g. IllegalStateException(msg)) is supported")
                val m = x.args.singleOrNull()?.let { a ->
                    val v = genExpr(a)
                    if (v.t == Ty.Str) v else { val sb = emitT("call ptr @rt_sb_new()"); appendVal("rt_sb_", "ptr $sb, ", v); Val(emitT("call ptr @rt_sb_done(ptr $sb)"), Ty.Str) }
                }
                emit("call void @rt_throw(ptr ${cstr(EXCEPTIONS.getValue(en))}, ptr ${m?.v ?: "null"})"); emit("unreachable"); term = true
                return Val("undef", Ty.Nothing)
            }
            "error", "TODO" -> {
                val m = if (e.args.isEmpty()) Val(cstr("An operation is not implemented."), Ty.Str)
                    else if (n == "TODO") coerce(genExpr(StrL(listOf(StrText("An operation is not implemented: "), e.args[0]), line = line)), Ty.Str)
                    // `error(message: Any)`: the text of any value.
                    else if (probeType(e.args[0]) != Ty.Str) coerce(genExpr(StrL(listOf(e.args[0]), line = line)), Ty.Str)
                    else coerce(genExpr(e.args[0]), Ty.Str)
                if (excMode) { throwNew(if (n == "error") "IllegalStateException" else "NotImplementedError", m); return Val("undef", Ty.Nothing) }
                emit("call void @rt_panic(ptr ${m.v})"); emit("unreachable"); term = true
                return Val("undef", Ty.Nothing)
            }
            "checkNotNull", "requireNotNull" -> {
                val v = if (e.typeArgs.isEmpty()) genExpr(e.args[0]) else argFor(e.args[0], resolve(TypeRef(e.typeArgs[0].name, e.typeArgs[0].args, true)), true)
                return genNonNull(v) {
                    val m = if (e.lambda != null) coerce(genBlockBody(e.lambda, true), Ty.Str) else Val(cstr("Required value was null."), Ty.Str)
                    if (excMode) throwNew(if (n == "checkNotNull") "IllegalStateException" else "IllegalArgumentException", m)
                    else { emit("call void @rt_panic(ptr ${m.v})"); if (!term) { emit("unreachable"); term = true } }
                }
            }
            "check", "require" -> {
                val c = coerce(genExpr(e.args[0]), Ty.I1)
                val ok = label("check.ok"); val bad = label("check.fail")
                condBr(c.v, ok, bad)
                startBlock(bad)
                val m = if (e.lambda != null) coerce(genBlockBody(e.lambda, true), Ty.Str) else Val(cstr(if (n == "check") "Check failed." else "Failed requirement."), Ty.Str)
                if (excMode) throwNew(if (n == "check") "IllegalStateException" else "IllegalArgumentException", m)
                else { emit("call void @rt_panic(ptr ${m.v})"); emit("unreachable"); term = true }
                startBlock(ok)
                return Val("", Ty.Unit)
            }
            "assertTrue", "assertFalse", "assertEquals", "assertNotEquals", "assertNull", "assertNotNull" -> {
                val a = e.args
                val (cond, msg) = when (n) {
                    "assertTrue" -> a[0] to strL("Expected value to be true.")
                    "assertFalse" -> UnE(UnOp.NOT, a[0]) to strL("Expected value to be false.")
                    "assertNull" -> BinE(BinOp.EQ, a[0], NullL()) to strL("Expected value to be null, but was: <", a[0], ">.")
                    "assertNotNull" -> BinE(BinOp.NE, a[0], NullL()) to strL("Expected value to be not null.")
                    "assertEquals" -> BinE(BinOp.EQ, a[0], a[1]) to strL("Expected <", a[0], ">, actual <", a[1], ">.")
                    else -> BinE(BinOp.NE, a[0], a[1]) to strL("Illegal value: <", a[1], ">.")
                }
                listOf(cond, msg).forEach { it.line = line }
                // kotlin.test compares generic values with equals, including NaNs and signed zero.
                val c = if ((n == "assertEquals" || n == "assertNotEquals") &&
                    probeType(a[0])?.isFp == true && probeType(a[0]) == probeType(a[1])) {
                    val x = Val(doubleBits(genExpr(a[0])), Ty.I64)
                    val y = Val(doubleBits(genExpr(a[1])), Ty.I64)
                    compare((cond as BinE).op, x, y)
                } else coerce(genExpr(cond), Ty.I1)
                val ok = label("assert.ok"); val bad = label("assert.fail")
                condBr(c.v, ok, bad)
                startBlock(bad)
                val m = coerce(genExpr(msg), Ty.Str)
                if (excMode) throwNew("AssertionError", m)
                else { emit("call void @rt_panic(ptr ${m.v})"); emit("unreachable"); term = true }
                startBlock(ok)
                return if (n == "assertNotNull") genExpr(UnE(UnOp.NOT_NULL, a[0], line = line)) else Val("", Ty.Unit)
            }
            "assertFailsWith", "assertFails" -> if (excMode && e.lambda != null) {
                val t = e.typeArgs.singleOrNull() ?: TypeRef("Throwable", emptyList(), false)
                val v = "\$af${tmpN++}"
                val msg = strL("Expected an exception of $t to be thrown, but was completed successfully.")
                val thr = CallE(NameE("\$throw"), emptyList(), listOf(CallE(NameE("AssertionError"), emptyList(), listOf(msg), null)), null)
                val body = Block(e.lambda.stmts + ExprS(thr, line = line))
                return genTry(TryE(body, listOf(Catch(v, t, Block(listOf(ExprS(NameE(v, line = line), line = line))))), null), true)
            }
            "Array" -> if ((e.lambda != null && e.args.size == 1) || (e.lambda == null && e.args.size == 2)) {
                initByValue(e)?.let { return genExpr(it) }
                val et = e.typeArgs.singleOrNull()?.let { resolve(it) }
                return initLoop(e.args[0], initLambda(e)!!, et, { _, t -> Val(emitT("call ptr @rt_list_new(ptr ${releaseFn(t) ?: "null"})"), Ty.ListTy(t), true) }) { c, _, v ->
                    emit("call void @rt_list_add(ptr ${c.v}, i64 ${toSlot(consume(v))})")
                }
            }
            "intArrayOf", "longArrayOf", "doubleArrayOf", "floatArrayOf", "byteArrayOf", "booleanArrayOf", "charArrayOf", "uintArrayOf", "ulongArrayOf", "shortArrayOf", "ubyteArrayOf", "ushortArrayOf" -> {
                if (e.args.any(::isSpread)) return genExpr(spreadBlock(e.args, emptyList(), line) { v ->
                    // `intArrayOf(1, *xs)` -> `IntArray(l.size) { l[it] }` over the collected list.
                    fun <T : E> T.l(): T = also { it.line = line }
                    val get = IndexE(NameE(v).l(), NameE("it").l()).l()
                    CallE(NameE(ARRAY_OF_CTOR.getValue(n)).l(), emptyList(), listOf(MemberE(NameE(v).l(), "size", false).l()),
                        Block(listOf(ExprS(get, line = line)))).l()
                })
                val et = when (n) { "shortArrayOf" -> Ty.I32; "ubyteArrayOf", "ushortArrayOf" -> Ty.U32; "intArrayOf" -> Ty.I32; "longArrayOf" -> Ty.I64; "doubleArrayOf" -> Ty.F64; "floatArrayOf" -> Ty.F32; "booleanArrayOf" -> Ty.I1; "charArrayOf" -> Ty.Char; "uintArrayOf" -> Ty.U32; "ulongArrayOf" -> Ty.U64; else -> Ty.I8 }
                val a = emitT("call ptr @rt_arr_new(i64 ${e.args.size}, i64 ${et.size})")
                val data = emitT("getelementptr i8, ptr $a, i64 8")
                e.args.forEachIndexed { i, x -> emit("store ${et.llvm} ${coerce(genExpr(x), et).v}, ptr ${emitT("getelementptr ${et.llvm}, ptr $data, i64 $i")}") }
                return Val(a, Ty.Arr(et), true)
            }
            "ArrayList", "mutableListOf", "arrayListOf", "listOf", "arrayOf" -> {
                // `ArrayList<T>(capacity)`: the capacity is only a hint (evaluated for its effects, then dropped).
                if (n != "ArrayList" && e.args.any(::isSpread)) return genExpr(spreadBlock(e.args, e.typeArgs, line) { NameE(it, line = line) })
                val capOnly = n == "ArrayList" && e.args.size == 1 && e.args[0] !is NamedE && e.typeArgs.isNotEmpty() && probeType(e.args[0])?.isInt == true
                if (capOnly) releaseIfOwned(genExpr(e.args[0]))
                else if (n == "ArrayList" && e.args.isNotEmpty()) fail("ArrayList(collection) is not supported")
                // Elements typed only together (`listOf(build { set(x) }, build {})`, also packed varargs): their common type.
                val exp = expected.lastOrNull { it.first === e }?.second?.let { (it as? Ty.ListTy)?.elem ?: iterableElem(it) }
                val ct = if (capOnly || e.typeArgs.isNotEmpty() || exp != null) null else commonType(e.args.map { Block(listOf(ExprS(it, line = line))) })
                // `val x: List<Shape> = listOf(Circle(), Square())`: explicit or expected element type.
                val known = e.typeArgs.singleOrNull()?.let { resolve(it) } ?: exp
                // `listOf(bar<Char> {}, bar {})` (kt35914): a bare call takes the explicit type arguments of a sibling call
                // of the same generic function.
                val sib = e.args.filterIsInstance<CallE>().filter { it.typeArgs.isNotEmpty() && (it.callee as? NameE)?.n in genericFuns }
                    .groupBy { (it.callee as NameE).n }.mapValues { (_, l) -> l.map { it.typeArgs }.distinct().singleOrNull() }
                fun withSib(a: E): E = if (a is CallE && a.typeArgs.isEmpty() && a.callee is NameE) sib[a.callee.n]?.let { ta ->
                    CallE(a.callee, ta, a.args, a.lambda, line = a.line) } ?: a else a
                val vals = if (capOnly) emptyList() else e.args.map(::withSib).map { a -> if (known != null) argFor(a, known, true) else if (ct != null) withExpected(a, ct) { genArg(a) } else genArg(a) }
                // `val x: List<String> = listOf()`, a defaulted `List<T>` parameter: the expected type names the element.
                val et = known ?: vals.takeIf { it.isNotEmpty() }?.let { vs -> joinTypes(e.args, vs.map { it.t }) } ?: fail("$n needs an explicit element type, e.g. $n<Long>()")
                    .let { if (it == Ty.Unit) Ty.UnitV else it }
                val rel = releaseFn(et) ?: "null"
                val l = emitT("call ptr @rt_list_new(ptr $rel)")
                for (v in vals) emit("call void @rt_list_add(ptr $l, i64 ${toSlot(consume(coerce(v, et)))})")
                return Val(l, Ty.ListTy(et), true)
            }
        }
        POSIX[n]?.let { (ps, ret) ->
            if (ps.size != e.args.size) fail("$n expects ${ps.size} arguments")
            if (n in LIBC_SIGS) return Val(libcCall(n, e.args.mapIndexed { i, a -> coerce(genExpr(a), ps[i]).v }), ret)
            val args = e.args.mapIndexed { i, a -> "${ps[i].llvm} ${coerce(genExpr(a), ps[i]).v}" }
            return Val(emitT("call ${ret.llvm} @$n(${args.joinToString(", ")})"), ret)
        }
        genericClasses[n]?.let { cd ->
            val ta = if (e.typeArgs.isNotEmpty()) {
                if (e.typeArgs.size != cd.typeParams.size) fail("$n expects ${cd.typeParams.size} type arguments")
                e.typeArgs
            } else {
                // Infer from the constructor argument types; the probe's IR is rolled back, the call is generated below.
                // Default values and `vararg` lists are left to the call of the instance, where the type parameters are known.
                val given = givenArgs(cd.ctorParams, e) ?: fail("constructor $n expects ${cd.ctorParams.size} arguments")
                val all = given.map { it.second }
                val env = LinkedHashMap<String, Ty>()
                val sb = body.length; val sa = allocas.length; val sc = cur; val st = term; val moves = Moves()
                val ex = expected.lastOrNull { it.first === e }?.second
                val one = LinkedHashMap<String, Ty>()
                if (ex != null) unify(TypeRef(n, cd.typeParams.map { TypeRef(it, emptyList(), false) }, false), ex, cd.typeParams, one)
                fun expectedArg(pt: TypeRef): Ty? = if (cd.typeParams.any { it !in one }) null else probe { val sv = tenv; tenv = sv + one; try { resolve(pt) } finally { tenv = sv } }
                // Lambdas last: `Box(5) { it + 1 }` takes the lambda's parameter types from the other arguments.
                val tys = arrayOfNulls<Ty>(all.size)
                for (i in all.indices.sortedBy { if (all[it] is LambdaE) 2 else if (all[it] is NullL) 1 else 0 }) {
                    val (pt, a) = given[i]
                    // `Node(null, 3)`: null says only that a `T` is nullable.
                    env[pt.name]?.takeIf { a is NullL }?.let { t -> tys[i] = Ty.RawPtr; if (!pt.nullable && canBox(t)) env[pt.name] = Ty.NBox(t) }
                    if (tys[i] != null) continue
                    // `Pair(1, emptyList())`: an argument without a type of its own has the expected one.
                    tys[i] = if (a is LambdaE) lambdaFor(a, pt, cd.typeParams, one + env).t else expectedArg(pt)?.let { probeType(a) ?: it } ?: genExpr(a).t
                    unify(pt, tys[i]!!, cd.typeParams, env)
                }
                body.setLength(sb); allocas.setLength(sa); cur = sc; term = st; moves.restore()
                // `block(Controller())` / `val c: Controller<String> = Controller()`: the rest from the expected type.
                if (ex != null) {
                    // `val b: Box<Int?> = Box(1)`: the expected arguments replace the inferred ones if the values fit them.
                    val wider = cd.typeParams.all { it in one } && cd.typeParams.any { it in env && env[it] != one[it] } && given.indices.all { i ->
                        val pt = expectedArg(given[i].first)
                        val at = if (pt == null || tys[i] == pt) pt else probe { argFor(all[i], pt).t }
                        pt != null && at != null && (at == pt || at == Ty.RawPtr && pt.llvm == "ptr" || pt == Ty.NBox(at) || all[i] is IntL && pt.isInt || elemUpcast(at, pt) || fits(at, pt))
                    }
                    for ((k, v) in one) if (wider || k !in env) env[k] = v
                    // `val o: Opt<Int> = Leaf()`: from a supertype.
                    if (cd.typeParams.any { it !in env }) inferTypeArgs(TypeRef(n, emptyList(), false), ex).args.forEachIndexed { i, a -> env.getOrPut(cd.typeParams[i]) { resolve(a) } }
                }
                // `when { ... -> build { setTypeVariable(x) }; else -> Buildee() }`: the sibling builder's type.
                cd.typeParams.map { tp -> tyRef(env[tp] ?: fail("cannot infer type parameter $tp of $n; pass it explicitly")) }
            }
            return genNamedCall((instanceTy(n, ta) as Ty.Cls).name, CallE(e.callee, emptyList(), e.args, e.lambda))
        }
        classes[n]?.let { ci ->
            val cd = classDecls.getValue(n)
            // Dispatch targets can appear on a later pass, but a constructed class
            // already has its inherited methods and interface defaults.
            if (compilationContext.clrObjects) {
                val missingMethod = ci.methods.keys.firstOrNull { it !in ci.impl }
                    ?: ci.supers.firstNotNullOfOrNull { s -> ifaces[s]?.methods?.keys?.firstOrNull { it !in ci.impl } }
                if (missingMethod != null) fail("no dotnet implementation of $missingMethod for $n")
            }
            if (cd.hasCtorBody || clrPreludeException(n)) {
                val all = excArgs(n, allArgs(e))
                if (all.size != cd.ctorParams.size) fail("constructor $n expects ${cd.ctorParams.size} arguments")
                // The class's own (concrete) parameter types, as its constructor was defined: outside any instance bindings.
                val vals = evalArgs(all.size) { i -> resolveGlobal(cd.ctorParams[i].type).let { pt -> coerce(argFor(all[i], pt), pt) } }
                val res = Val(emitT("call ptr @ctor.$n(${vals.joinToString(", ") { "${it.t.llvm} ${it.v}" }})"), Ty.Cls(n), true)
                vals.forEach { releaseIfOwned(it) }
                afterCall()
                return res
            }
            val all = excArgs(n, allArgs(e))
            if (all.size != ci.fields.size) fail("constructor $n expects ${ci.fields.size} arguments")
            val vals = evalArgs(all.size) { i -> consume(coerce(argFor(all[i], ci.fields[i].second, true), ci.fields[i].second)) }
            if (compilationContext.clrObjects) {
                val p = emitT("call ptr @rt_alloc(i64 ${clrObjectSize(ci)})")
                initObj(ci, p, vals)
                return Val(p, Ty.Cls(n), true)
            }
            val szp = emitT("getelementptr ${ci.llType}, ptr null, i32 1")
            val size = emitT("ptrtoint ptr $szp to i64")
            val tok = reuseFor.remove(e)?.takeIf { l -> scopes.any { it.vars.containsValue(l) && it.refs.remove(l) } }
            val p = if (tok == null) emitT("call ptr ${allocFn(n)}(i64 $size)") else {
                // Reuse the dying object's cell if this was its last reference, else drop it and allocate.
                reuseSites++
                val old = emitT("load ptr, ptr ${tok.slot}")
                emit("store ptr null, ptr ${tok.slot}")
                val lr = label("reuse"); val ld = label("reuse.dec"); val lf = label("reuse.fresh"); val lj = label("reuse.join")
                val isnull = emitT("icmp eq ptr $old, null")
                val chk = label("reuse.chk")
                condBr(isnull, lf, chk)
                startBlock(chk)
                // A cyclic object must also have no color or buffered bit; an acyclic one has no flags (count only).
                val ct = if ((tok.t as Ty.Cls).name in cyclic) "i64" else cntTy()
                val rc = emitT("load $ct, ptr $old")
                condBr(emitT("icmp eq $ct $rc, 1"), lr, ld)
                startBlock(lr)
                emit("call void @relf.${(tok.t).name}(ptr $old)")
                br(lj)
                startBlock(ld)
                emit("call void ${releaseFn(tok.t)}(ptr $old)")
                br(lf)
                startBlock(lf)
                val fresh = emitT("call ptr ${allocFn(n)}(i64 $size)")
                val fromF = cur
                br(lj)
                startBlock(lj)
                emitT("phi ptr [ $old, %$lr ], [ $fresh, %$fromF ]")
            }
            initObj(ci, p, vals)
            return Val(p, Ty.Cls(n), true)
        }
        // `maxOf { }` in an extension of a list is not the function `maxOf(a, b)`.
        genericFuns[n]?.takeIf { it.params.size == allArgs(e).size || n !in extFuns }?.let { return genGenericCall(it, e) }
        if (n !in sigs) {
            // Extension (or member) call on the implicit receiver: in a member extension the extension receiver comes
            // before the dispatch receiver (`fun String.loud() = uppercase()`), unless a lambda rebound `this`.
            if (lookup("\$this_ext") != null && owner?.let { o -> lookup("this")?.t.let { it == null || it == Ty.Cls(o.name) } } == true) {
                val onExt = CallE(MemberE(NameE("\$this_ext", line = line), n, false, line = line), e.typeArgs, e.args, e.lambda, line = line)
                if (probeType(onExt) != null) return genExpr(onExt)
            }
            ofReceiver { CallE(MemberE(it, n, false, line = line), e.typeArgs, e.args, e.lambda, line = line) }?.let { return it }
            if (lookup("this") != null) return method(genExpr(NameE("this", line = line)), n, e)
            owner?.let { o -> if (extFuns[n] != null) { usedReceivers?.add(OUTER); return method(Val("%this", Ty.Cls(o.name)), n, e) } }
        }
        // `p(args)` for a property `p` of the class whose getter returns something callable.
        if (n !in sigs) probeType(NameE(n, line = line))?.takeIf(::callable)?.let { return invokeValue(genExpr(NameE(n, line = line)), e)!! }
        val sig = sigs[n] ?: fail("unknown function '$n'")
        val all = allArgs(e)
        if (sig.params.size != all.size) fail("$n expects ${sig.params.size} arguments")
        funDecls[n]?.let { suspendingCopy(it, e) }?.let { return genGenericCall(it, e) }
        val vals = evalArgs(all.size) { i -> coerce(argFor(all[i], sig.params[i]), sig.params[i]) }
        val args = vals.filter { it.t != Ty.Args }.joinToString(", ") { "${it.t.llvm} ${it.v}" }
        val call = "call ${sig.ret.llvm} @k.$n($args)"
        val res = if (sig.suspend) awaitCall(call, sig.ret)
            else if (sig.ret == Ty.Unit || sig.ret == Ty.Nothing) { emit(call); Val("", Ty.Unit) } else Val(emitT(call), sig.ret, sig.ret.isRef)
        vals.forEach { releaseIfOwned(it) }
        afterCall()
        return if (sig.ret == Ty.Nothing) neverReturns() else res
    }

    /**
     * Call of a generic function: type arguments are explicit (`f<Int>(x)`) or inferred from the argument types;
     * the call binds to the monomorphized instance `@"k.f<Int>"`, queued for generation on first use.
     * Monomorphization keeps primitives unboxed and every instance's RC code exact for its concrete types.
     */
    /** `fun <T> f(): T` with an expected result type: T is the expected type. */
    internal fun bindExpectedRet(f: FunD, e: CallE, env: MutableMap<String, Ty>) {
        // `fun <T> call(fn: () -> T) = fn()`: the result type of the called parameter.
        val called = ((f.exprBody as? CallE)?.callee as? NameE)?.n
        val r = f.ret ?: f.params.firstOrNull { it.name == called }?.type?.takeIf { baseFn(it.name) == "\$Fn" && !it.nullable }?.args?.last() ?: return
        // The call may have been normalized (trailing lambda, defaults) into a new CallE with the same callee.
        val ex = (expected.lastOrNull { it.first === e } ?: expected.lastOrNull()?.takeIf { it.first.callee === e.callee })?.second ?: return
        if (r.name in f.typeParams && r.name !in env && r.args.isEmpty() && !r.nullable && ex !is Ty.NBox) env[r.name] = ex
        // `fun <T : Any> get(key: String): T?` with an expected `String?`.
        else if (r.name in f.typeParams && r.name !in env && r.args.isEmpty() && r.nullable && (ex is Ty.NBox || ex.isRef)) env[r.name] = (ex as? Ty.NBox)?.inner ?: ex
        // `fun <T> Continuation(...): Continuation<T>` with an expected `Continuation<Unit>`: bind from the instance type.
        else if (r.args.isNotEmpty() && r.name !in f.typeParams) { val one = LinkedHashMap<String, Ty>(); unify(r, ex, f.typeParams, one); for ((k, v) in one) if (k !in env) env[k] = v }
    }

    /** The lambda [a] for a parameter of type [pt], typed by the type parameters [tps] already bound in [env]. */
    private fun lambdaFor(a: LambdaE, pt: TypeRef, tps: List<String>, env: Map<String, Ty>): Val {
        val kind = baseFn(pt.name)
        if (kind != "\$Fn" && kind != "\$FnR") return genExpr(a)
        fun bound(r: TypeRef): Boolean = (r.name !in tps || r.name in env) && r.args.all { bound(it) }
        fun res(r: TypeRef): Ty? = if (!bound(r)) null else { val sv = tenv; tenv = sv + env; try { resolve(r) } finally { tenv = sv } }
        val ps = pt.args.dropLast(1).map { res(it) ?: return genExpr(a) }
        return genLambda(a, ps, res(pt.args.last())?.let { if (it == Ty.UnitV) Ty.Unit else it }, kind == "\$FnR", susp = kind != pt.name)
    }

    /**
     * Is the generic method [n] of [c] called through the vtable? Its instances are called directly while no other class
     * or interface of the hierarchy declares it.
     */
    private fun overridable(c: ClassInfo, n: String): Boolean = c.impl[n] == null || classOrder.any { d ->
        // `Res<Nothing>`, whose objects can stand for a `Res<Int>`, has the same method and does not override it.
        d.name != c.impl[n] && (c.name !in instOrigin || instOrigin[d.name]?.first != instOrigin[c.name]?.first) && d.methods.any { it.name == n && it.typeParams.isNotEmpty() } && (d.name in c.ancestors || c.name in classes.getValue(d.name).ancestors) } ||
        c.supers.any { s -> ifaceDecls[s]?.methods.orEmpty().any { it.name == n && it.typeParams.isNotEmpty() } }

    /** Calls the generic function or method [f]; [virtual] is the type of [recv] if a subclass may override it. */
    internal fun genGenericCall(f: FunD, e: CallE, cls: ClassInfo? = null, recv: Val? = null, virtual: Ty? = null): Val {
        if (virtual == null) suspendingCopy(f, e)?.let { return genGenericCall(it, e, cls, recv) }
        if (f.params.size != allArgs(e).size) fail("${f.name} expects ${f.params.size} arguments")
        val env = LinkedHashMap<String, Ty>()
        if (e.typeArgs.isNotEmpty()) {
            if (e.typeArgs.size != f.typeParams.size) fail("${f.name} expects ${f.typeParams.size} type arguments")
            f.typeParams.forEachIndexed { i, tp -> env[tp] = resolve(e.typeArgs[i]) }
        }
        // Owned receiver and evaluated arguments are released if a later argument throws (see [evalArgs]).
        val atBase = argTemps.size
        fun track(v: Val) { argTemps.add(Triple(v, tryStack.size, body)) }
        if (recv?.owned == true) track(recv)
        val raw = run { try {
            // Non-lambda arguments first (they bind type parameters), then lambdas typed from the partially bound signature.
            val all = allArgs(e)
            val rawN = arrayOfNulls<Val>(all.size)
            // Lower bounds of the type parameters from the non-lambda arguments, solved together (see [Constraints]).
            val cs = Constraints()
            // A generic call argument (`Continuation(ctx) { ... }`) is generated after the others, with the parameter type as
            // its expected type when the other arguments bound it (its own type arguments are then inferred from it).
            fun genericArg(a: E) = a is CallE && (a.callee as? NameE)?.n?.let { it in genericFuns && it !in sigs } == true
            // `::f` of an overloaded, generic or built-in function: resolved after the other arguments, from the bound parameter type.
            fun ovRef(a: E) = a is UnE && a.op == UnOp.REF && a.e is NullL && needsExpected(a.ref!!)
            all.forEachIndexed { i, a -> if (a !is LambdaE && !genericArg(a) && !ovRef(a)) { rawN[i] = genExpr(a); track(rawN[i]!!); if (e.typeArgs.isEmpty()) cs.collect(f.params[i].type, rawN[i]!!.t, f.typeParams) } }
            if (all.any { it !is LambdaE && genericArg(it) }) {
                val env0 = LinkedHashMap(env)
                Constraints().also { c0 -> all.indices.forEach { i -> if (rawN[i] != null && e.typeArgs.isEmpty()) c0.collect(f.params[i].type, rawN[i]!!.t, f.typeParams) } }.solveInto(env0)
                all.forEachIndexed { i, a ->
                    if (a is LambdaE || !genericArg(a)) return@forEachIndexed
                    val pt = f.params[i].type
                    fun bound(r: TypeRef): Boolean = (r.name !in f.typeParams || r.name in env0) && r.args.all { bound(it) }
                    val et = if (bound(pt)) { val sv = tenv; tenv = sv + env0; try { resolve(pt) } catch (_: CompileError) { null } finally { tenv = sv } } else null
                    rawN[i] = if (et != null) withExpected(a, et) { genExpr(a) } else genExpr(a)
                    track(rawN[i]!!)
                    if (e.typeArgs.isEmpty()) cs.collect(pt, rawN[i]!!.t, f.typeParams)
                }
            }
            cs.solveInto(env)
            bindExpectedRet(f, e, env)
            all.forEachIndexed { i, a ->
                if (ovRef(a)) {
                    val pt = f.params[i].type
                    fun bound(r: TypeRef): Boolean = (r.name !in f.typeParams || r.name in env) && r.args.all { bound(it) }
                    if ((a as UnE).ref!! !in Overloads.map || !bound(pt)) {
                        if (baseFn(pt.name) == "\$Fn" && pt.args.dropLast(1).all { bound(it) }) {
                            val sv = tenv; tenv = sv + env
                            // The result may not be known yet.
                            refExpected = try { FunSig("invoke", pt.args.dropLast(1).map { resolve(it) }, pt.args.last().let { if (bound(it)) resolve(it) else Ty.Nothing }) } finally { tenv = sv }
                        }
                        rawN[i] = try { genExpr(a) } finally { refExpected = null }
                        track(rawN[i]!!)
                        unify(pt, rawN[i]!!.t, f.typeParams, env)
                        return@forEachIndexed
                    }
                    val sv = tenv; tenv = sv + env
                    val et = try { resolve(pt) } catch (x: CompileError) { fail("cannot infer the type of ::${a.ref}") } finally { tenv = sv }
                    rawN[i] = adaptedRef(a, et) ?: fail("cannot resolve ::${a.ref}")
                    track(rawN[i]!!)
                    return@forEachIndexed
                }
                if (a !is LambdaE) return@forEachIndexed
                val pt = f.params[i].type.let { samFnRef(it) ?: it }
                fun isBound(r: TypeRef): Boolean = (r.name !in f.typeParams || r.name in env) && r.args.all { isBound(it) }
                fun res(r: TypeRef): Ty? = if (!isBound(r)) null else { val sv = tenv; tenv = sv + env; try { resolve(r) } finally { tenv = sv } }
                val ptn = baseFn(pt.name)
                val isFn = ptn == "\$Fn" || ptn == "\$FnR"
                if (f.name == "with" && hasReturn(a.body.stmts) && all.size == 2 && i == 1 && a.body.params.isEmpty() && rawN[0] != null) return inlineWith(rawN[0]!!, a.body)
                // `build { it.yield(this) }` for `UserKlass.(Buildee<FT>) -> Unit`: the builder is the parameter. Its
                // calls are read as receiver calls, `this` (the bound receiver) as a value of the receiver's type.
                if (ptn == "\$FnR" && pt.args.size == 3 && isBound(pt.args[0]) && !isBound(pt.args[1]) && a.body.params.size <= 1) {
                    val pn = a.body.params.firstOrNull() ?: "it"
                    val rt = res(pt.args[0])
                    if (rt != null) {
                        lateinit var rw2: Subst
                        rw2 = Subst(emptyMap(), rw = { y -> when {
                            y is CallE && y.callee is MemberE && !y.callee.safe && (y.callee.recv as? NameE)?.n == pn ->
                                CallE(NameE(y.callee.n, line = y.line), y.typeArgs, y.args.map { rw2.e(it) }, y.lambda?.let { rw2.block(it) }, line = y.line)
                            y is NameE && y.n == "this" -> NameE("\$recvArg", line = y.line)
                            // The receiver's own properties (`name`), unless a local of that name is in scope.
                            y is NameE && lookup(y.n) == null && (rt as? Ty.Cls)?.let { c -> classes[c.name]?.let { it.index(y.n) >= 0 || "\$prop\$${y.n}" in it.methods } } == true ->
                                MemberE(NameE("\$recvArg", line = y.line), y.n, false, line = y.line)
                            else -> null } })
                        builderInfer(rw2.block(a.body), pt.args[1], f.typeParams, env, listOf("\$recvArg" to rt))
                    }
                }
                if (ptn == "\$FnR" && pt.args.size >= 2 && !isBound(pt.args[0])) {
                    val lpTys = pt.args.subList(1, pt.args.size - 1).map { res(it) }
                    val lpNames = if (a.body.params.isNotEmpty()) a.body.params else if (lpTys.size == 1) listOf("it") else emptyList()
                    builderInfer(a.body, pt.args[0], f.typeParams, env,
                        if (lpNames.size == lpTys.size && lpTys.all { it != null }) lpNames.zip(lpTys.map { it!! }) else emptyList())
                    // A builder whose lambda gives no type information (`build {}` in an `if`/`when`/vararg next to
                    // `build { setTypeVariable(x) }`): the expected type, which is the branches' common type (commonType).
                    if (!isBound(pt.args[0])) bindExpectedRet(f, e, env)
                }
                if (isFn && pt.args.dropLast(1).any { !isBound(it) }) usageInfer(a.body, pt, f.typeParams, env)
                val lps = if (isFn) pt.args.dropLast(1).map { res(it) }.takeIf { l -> l.all { it != null } }?.map { it!! } else null
                val lrt = if (isFn) res(pt.args.last())?.let { if (it == Ty.UnitV) Ty.Unit else it } else null
                // The library's functions take a list from the lambda; Kotlin's `flatMap` any collection.
                val toList = if (lrt == null && isFn && pt.args.last().name == "ArrayList" && f.name in compilationContext.libFuns) Snapshot() else null
                rawN[i] = genLambda(a, lps, lrt, ptn == "\$FnR", susp = ptn != pt.name)
                val made = fnSig(rawN[i]!!.t)?.ret
                if (toList != null && (made is Ty.Arr || copiesToList(made))) {
                    toList.restore()
                    val listBody = compilationContext.listBodies.getOrPut(a.body) {
                        val v = (a.body.stmts.last() as ExprS).e
                        Block(a.body.stmts.dropLast(1) + ExprS(CallE(MemberE(v, "toList", false, line = v.line), emptyList(), emptyList(), null, line = v.line), line = v.line), a.body.params, a.body.paramTypes)
                    }
                    rawN[i] = genLambda(LambdaE(listBody, line = a.line), lps, null, ptn == "\$FnR", susp = ptn != pt.name)
                }
                track(rawN[i]!!)
                unify(pt, rawN[i]!!.t, f.typeParams, env)
            }
            rawN.map { it!! }
        } finally { while (argTemps.size > atBase) argTemps.removeAt(argTemps.size - 1) } }
        bindExpectedRet(f, e, env)
        for (tp in f.typeParams) if (tp !in env) fail("cannot infer type parameter $tp of ${f.name}; pass it explicitly")
        val bound = f.typeParams.associateWith { env.getValue(it) }
        if (virtual != null) {
            val args = f.typeParams.map { tyRef(bound.getValue(it)) }
            val n = virtualInstance(f.name, args); val t = virtual.toString()
            val ii = (virtual as? Ty.Iface)?.let { ifaces.getValue(it.name) }
            val sig = (if (ii != null) ii.methods[n] else methodSigs["$t.$n"]) ?: throw NeedVirtual(t, f.name, args)
            val vals = raw.mapIndexed { i, v -> coerce(v, sig.params[i]) }
            return if (ii != null) callIface(recv!!, ii, n, sig, vals) else callMethod(recv!!, classes.getValue(t), n, sig, vals)
        }
        val sym = "\"${if (cls != null) "m.${cls.name}." else "k."}${f.name}<${f.typeParams.joinToString(",") { bound.getValue(it).toString() }}>\""
        val inst = instances[sym] ?: run {
            val saved = tenv; tenv = bound
            val sig = try {
                val ps = f.params.map { resolve(it.type) }
                // An unchecked null returned as an unbounded T must survive until a consumer
                // requires a primitive. A primitive return ABI would unbox it inside the callee.
                val ret = f.ret?.let { r ->
                    val t = resolveRet(r)
                    val cast = (f.exprBody ?: (f.body?.stmts?.lastOrNull() as? RetS)?.e) as? AsE
                    if (cast?.e is NullL && cast.type.name == r.name && "${f.line}:${r.name}" in TypeParamBounds.unbounded &&
                        t.llvm != "ptr" && boxName(t) != null) {
                        if (!canBox(t)) throw NeedAny()
                        Ty.NBox(t)
                    } else t
                } ?: if (f.exprBody != null) probeGenericRet(f, sym, ps, cls) else Ty.Unit
                FunSig(f.name, ps, ret, f.isSuspend)
            } finally { tenv = saved }
            if (cls != null) instCls[sym] = cls
            Triple(f, bound, sig).also { instances[sym] = it; pending.add(sym) }
        }
        if (settled != null) requested.add(SettledFunctions.Request(sym, inst, instCls[sym]?.name))
        val sig = inst.third
        val vals = raw.mapIndexed { i, v -> coerce(v, sig.params[i]) }
        val args = (listOfNotNull(recv?.let { "ptr ${it.v}" }) + vals.map { "${it.t.llvm} ${it.v}" }).joinToString(", ")
        // An owned receiver (e.g. `Obj.genericMethod(...)`) is released when the call throws, like in callMethod0.
        return finishCall("call ${sig.ret.llvm} @$sym($args)", sig.ret, vals, recv, susp = sig.suspend)
    }

    /** Builder-style receivers of standard collections: method name -> parameter types over the receiver's type parameters. */
    internal val BUILDER_STD: Map<String, Pair<List<String>, Map<String, List<TypeRef>>>> by lazy {
        fun r(n: String) = TypeRef(n, emptyList(), false)
        val list = listOf("E") to mapOf("add" to listOf(r("E")), "addAll" to listOf(TypeRef("ArrayList", listOf(r("E")), false)))
        mapOf("MutableList" to list, "ArrayList" to list, "MutableCollection" to list, "MutableSet" to list,
            "MutableMap" to (listOf("K", "V") to mapOf("put" to listOf(r("K"), r("V")))))
    }

    /**
     * Builder inference: the receiver type [recv] of a lambda with receiver still mentions unbound type parameters of
     * the called function. Calls on the implicit receiver inside the lambda (`yield(x)`, `put(k, v)`) whose parameters
     * are typed by the receiver's type parameters bind them from the (probed) argument types.
     */
    /**
     * Binds type parameters of a lambda's receiver/parameter types from how the lambda uses `this` / its parameters:
     * `val x: Buildee<Target> = this` and `consume(it)` with a non-generic top-level `consume(p: String)`.
     */
    internal fun usageInfer(b: Block, pt: TypeRef, tps: List<String>, env: MutableMap<String, Ty>) {
        val recv = baseFn(pt.name) == "\$FnR"
        val ps = pt.args.dropLast(1)
        val rest = if (recv) ps.drop(1) else ps
        val names = if (b.params.isNotEmpty()) b.params else if (rest.size == 1) listOf("it") else emptyList()
        val byName = HashMap<String, TypeRef>()
        if (recv) byName["this"] = ps[0]
        names.forEachIndexed { i, n -> rest.getOrNull(i)?.let { byName[n] = it } }
        fun bound(r: TypeRef): Boolean = (r.name !in tps || r.name in env) && r.args.all { bound(it) }
        fun use(n: String, declared: TypeRef) {
            val r = byName[n] ?: return
            if (bound(r) || declared.nullable) return
            val t = try { resolve(declared) } catch (x: CompileError) { return }
            try { unify(r, t, tps, env) } catch (x: CompileError) {}
        }
        // Producing position: `consume(materialize())` / `consume(value)` with a no-argument method or a property of the
        // (generic) receiver class whose type mentions the class's type parameters.
        val rcd = if (recv) genericClasses[ps[0].name]?.takeIf { it.typeParams.size == ps[0].args.size } else null
        val rsub = rcd?.typeParams?.zip(ps[0].args)?.toMap() ?: emptyMap()
        fun subst(r: TypeRef): TypeRef = rsub[r.name]?.let { if (r.nullable) TypeRef(it.name, it.args, true) else it } ?: TypeRef(r.name, r.args.map { subst(it) }, r.nullable)
        fun produced(a: E): TypeRef? {
            if (rcd == null) return null
            val n = when { a is NameE && a.n !in byName -> a.n; a is CallE && a.args.isEmpty() && a.lambda == null && (a.callee as? NameE) != null -> (a.callee).n; else -> return null }
            val t = if (a is CallE) rcd.methods.firstOrNull { it.name == n && it.params.isEmpty() && it.typeParams.isEmpty() }?.ret
                else rcd.fields.firstOrNull { it.name == n }?.type
            return t?.let { subst(it) }
        }
        fun ex(e: E?) {
            if (e is CallE) {
                val f = (e.callee as? NameE)?.n?.let { funDecls[it] }?.takeIf { it.typeParams.isEmpty() && it.recv == null }
                e.args.forEachIndexed { i, a ->
                    val pr = if (f != null && i < f.params.size) produced(a) else null
                    // A nullable sink would bind a non-null type (class types do not track nullability here): skipped.
                    if (pr != null && !bound(pr) && f!!.params[i].type.nullable) {}
                    else if (pr != null && !bound(pr)) { try { unify(pr, resolve(f!!.params[i].type), tps, env) } catch (x: CompileError) {} }
                    else if (a is NameE && f != null && i < f.params.size) use(a.n, f.params[i].type) else ex(a)
                }
            }
        }
        for (st in b.stmts) when (st) {
            is VarS -> { val i = st.init; if (st.type != null && i is NameE) use(i.n, st.type) else ex(i) }
            is ExprS -> ex(st.e)
            else -> {}
        }
    }

    private val EACH = setOf("forEach", "onEach", "map", "filter")

    internal fun builderInfer(b: Block, recv: TypeRef, tps: List<String>, env: MutableMap<String, Ty>, lamParams: List<Pair<String, Ty>> = emptyList()) {
        val (ctps, methods0) = genericClasses[recv.name]?.let { cd -> cd.typeParams to cd.methods.groupBy { it.name }.mapValues { (_, fs) -> fs.first().params.map { it.type } } }
            ?: genericIfaces[recv.name]?.let { d -> d.typeParams to d.methods.groupBy { it.name }.mapValues { (_, fs) -> fs.first().params.map { it.type } } }
            ?: BUILDER_STD[recv.name] ?: return
        /** Return types of the receiver's no-argument methods (`materialize(): CT`). */
        val rets0 = genericClasses[recv.name]?.methods?.filter { it.params.isEmpty() && it.ret != null }?.groupBy { it.name }?.mapValues { it.value.first().ret!! } ?: emptyMap()
        if (ctps.size != recv.args.size) return
        // Extensions on the receiver's class (`fun <E> Buildee<E>.f(x: E)`, `val <E> Buildee<E>.p: E`), in the class's
        // type parameters: generic ones act like members; ones on a concrete receiver (`fun Buildee<A>.f()`) fix it.
        val extM = HashMap<String, List<TypeRef>>(); val extR = HashMap<String, TypeRef>(); val propT = HashMap<String, TypeRef>()
        val concrete = HashMap<String, TypeRef>()
        for ((key, fs) in extFuns) for (f in fs) {
            val rt = f.params.firstOrNull()?.type ?: continue
            if (rt.name != recv.name || rt.args.size != ctps.size) continue
            val prop = key.removePrefix("\$prop\$").removePrefix("\$get\$")
            val isProp = key != prop
            if (rt.args.none { it.name in f.typeParams }) { if (f.typeParams.isEmpty()) concrete[if (isProp) prop else key] = rt; continue }
            if (!rt.args.all { it.name in f.typeParams && it.args.isEmpty() }) continue
            val m = rt.args.withIndex().associate { (i, a) -> a.name to TypeRef(ctps[i], emptyList(), false) }
            fun ms(r: TypeRef): TypeRef = m[r.name]?.let { if (r.nullable) TypeRef(it.name, it.args, true) else it } ?: TypeRef(r.name, r.args.map { ms(it) }, r.nullable)
            if (isProp) { f.ret?.let { propT[prop] = ms(it) } }
            else { extM[key] = f.params.drop(1).map { ms(it.type) }; if (f.params.size == 1) f.ret?.let { extR[key] = ms(it) } }
        }
        // A function or property with a context parameter of the receiver's class and concrete arguments
        // (`context(c: Controller<String>) fun findUser()`) fixes the receiver's arguments when used in the lambda.
        for ((key, f) in funDecls) {
            val cp = f.params.firstOrNull { it.ctx } ?: continue
            val rt = cp.type
            if (rt.name == recv.name && rt.args.size == ctps.size && f.typeParams.isEmpty() && rt.args.none { it.name in tps })
                concrete.getOrPut(key.removePrefix("\$prop\$").removePrefix("\$get\$")) { rt }
        }
        /** A receiver property's declared type: field, accessor (generic extensions on the class become its methods), or extension. */
        fun propType(n: String): TypeRef? = propT[n] ?: genericClasses[recv.name]?.let { cd ->
            cd.fields.firstOrNull { it.name == n }?.type ?: cd.methods.firstOrNull { it.name == "\$prop\$$n" && it.params.isEmpty() }?.ret
                ?: cd.methods.firstOrNull { it.name == "\$set\$$n" && it.params.size == 1 }?.params?.get(0)?.type }
        val methods = extM + methods0
        val rets = extR + rets0
        val sub = ctps.zip(recv.args).toMap()
        fun subst(r: TypeRef): TypeRef = sub[r.name]?.let { if (r.nullable) TypeRef(it.name, it.args, true) else it } ?: TypeRef(r.name, r.args.map { subst(it) }, r.nullable)
        /** A property of the (generic) receiver read unqualified (`emit(key)`): its type once its type arguments are bound. */
        fun recvField(n: String): Ty? {
            val ft = genericClasses[recv.name]?.fields?.firstOrNull { it.name == n }?.type?.let { subst(it) } ?: return null
            fun bound(r: TypeRef): Boolean = (r.name !in tps || r.name in env) && r.args.all { bound(it) }
            if (!bound(ft)) return null
            val sv = tenv; tenv = sv + env
            return try { resolve(ft) } catch (x: CompileError) { null } finally { tenv = sv }
        }
        /** The parameters of the lambdas around each of [calls], as in `repeat(3) { emit(it) }` and `xs.forEach { x -> emit(x) }`. */
        val lamsOf = HashMap<CallE, List<Pair<String, () -> Ty?>>>()
        var lams = emptyList<Pair<String, () -> Ty?>>()
        val calls = ArrayList<CallE>()
        /** Names read in the body (also `this.p`): extension properties used there. */
        val names = HashSet<String>()
        var stF: (S) -> Unit = {}
        /** The locals that hold the receiver (`this@buildList` in a lambda inside the builder's). */
        val receivers = hashSetOf("this")
        fun isThis(e: E) = e is NameE && e.n in receivers
        fun ex(e: E?) {
            when (e) {
                null -> {}
                // Nested plain lambdas (`execute { yield(arg) }`) still see the builder's receiver.
                is CallE -> { if (e.callee is NameE) calls.add(e.also { lamsOf[it] = lams })
                    else if (e.callee is MemberE && !e.callee.safe && isThis(e.callee.recv)) calls.add(CallE(NameE(e.callee.n, line = e.line), e.typeArgs, e.args, null, line = e.line).also { lamsOf[it] = lams })
                    if (e.callee !is NameE) ex(e.callee); e.args.forEach { ex(it) }
                    e.lambda?.let { b ->
                        val f = e.callee; val around = lams
                        lams = around + ((b.params.firstOrNull() ?: "it") to { if (f is NameE && f.n == "repeat") Ty.I32 else if (f is MemberE && f.n in EACH) loopVarType(f.recv) else null })
                        b.stmts.forEach { stF(it) }
                        lams = around
                    } }
                is LambdaE -> e.body.stmts.forEach { stF(it) }
                is NamedE -> ex(e.e)
                is BinE -> { ex(e.l); ex(e.r) }
                is UnE -> ex(e.e)
                is MemberE -> { if (isThis(e.recv)) names.add(e.n); ex(e.recv) }
                is NameE -> names.add(e.n)
                is IfE -> { ex(e.cond); e.th.stmts.forEach { stF(it) }; e.el?.stmts?.forEach { stF(it) } }
                is TryE -> { e.body.stmts.forEach { stF(it) }; e.catches.forEach { c -> c.body.stmts.forEach { stF(it) } }; e.fin?.stmts?.forEach { stF(it) } }
                is WhenE -> { ex(e.subj); e.branches.forEach { (cs, bl) -> cs?.forEach { ex(it) }; bl.stmts.forEach { stF(it) } } }
                else -> {}
            }
        }
        /** Lambda-local `val`s: name -> declared type or initializer (types flow through them). */
        val locals = HashMap<String, VarS>()
        /** Every local and loop variable of the body in source order, with the expression that gives its type. */
        val typed = ArrayList<Pair<String, () -> Ty?>>()
        /** `x = value` assignments to plain names (`temp = materialize()`). */
        val assigns = ArrayList<Pair<String, E>>()
        fun stImpl(s: S) {
            when (s) {
                is ExprS -> ex(s.e)
                is VarS -> {
                    if (!s.isVar && isThis(s.init)) receivers.add(s.name)
                    locals[s.name] = s
                    typed.add(s.name to { s.type?.let { try { resolve(it) } catch (x: CompileError) { null } } ?: probeType(s.init) })
                    ex(s.init)
                }
                is AssignS -> { if (s.op == "=" && s.target is NameE) assigns.add(s.target.n to s.value); ex(s.value) }
                is RetS -> ex(s.e)
                is WhileS -> { ex(s.cond); s.body.stmts.forEach { stImpl(it) } }
                is ForS -> { typed.add(s.name to { loopVarType(s.iter) }); ex(s.iter); s.body.stmts.forEach { stImpl(it) } }
                else -> {}
            }
        }
        stF = ::stImpl
        b.stmts.forEach { stImpl(it) }
        // Local classes using the receiver (Parser's RecvLocalClasses): their `$cap$$othisN.m(args)` calls.
        for (c in calls.toList()) if ((c.callee as NameE).n == "\$classHint") {
            val cd = genericClasses[(c.args.singleOrNull() as? NameE)?.n] ?: continue
            val tp = cd.typeParams.firstOrNull { it.startsWith("R\$") } ?: continue
            val cap = "\$cap\$" + tp.removePrefix("R\$")
            // Read the class body as if written in the lambda: `$cap$$othisN.m(a)` -> `m(a)`, `$cap$x` -> `x`.
            var strip: Subst? = null
            strip = Subst(emptyMap(), rw = { y -> when {
                y is CallE && y.callee is MemberE && !y.callee.safe && (y.callee.recv as? NameE)?.n == cap ->
                    CallE(NameE(y.callee.n, line = y.line), y.typeArgs, y.args.map { strip!!.e(it) }, y.lambda?.let { strip!!.block(it) }, line = y.line)
                y is NameE && y.n.startsWith("\$cap\$") -> NameE(y.n.removePrefix("\$cap\$"), line = y.line)
                else -> null } })
            cd.methods.forEach { m -> m.body?.let { strip.block(it).stmts.forEach { s -> stImpl(s) } }; m.exprBody?.let { stImpl(ExprS(strip.e(it), line = it.line)) } }
            cd.inits.forEach { if (it is Block) strip.block(it).stmts.forEach { s -> stImpl(s) } }
        }
        fun free(r: TypeRef): Boolean = (r.name in tps && r.name !in env) || r.args.any { free(it) }
        /**
         * A lambda for a receiver function-type parameter or property (`() -> TV`, `(TV) -> Unit`): its result type
         * binds the result; how its parameter is used (`f(it)` with a known parameter type, `it.m()` with a method only
         * one class has) binds the parameter.
         */
        fun lamInfer(pr: TypeRef, a: LambdaE) {
            val bn = baseFn(pr.name)
            if (bn != "\$Fn" || pr.args.isEmpty()) return
            val pts = pr.args.dropLast(1); val ret = pr.args.last()
            val names = if (a.body.params.isNotEmpty()) a.body.params else if (pts.size == 1) listOf("it") else emptyList()
            if (names.size != pts.size) return
            fun bound(r: TypeRef): Boolean = (r.name !in tps || r.name in env) && r.args.all { bound(it) }
            val ptys = if (pts.all { bound(it) }) { val sv = tenv; tenv = sv + env; try { pts.map { resolve(it) } } catch (x: CompileError) { null } finally { tenv = sv } } else null
            // A nullable result `K?` binds K from the body's non-null type (`parse { it as Int }`: K = Int).
            if (free(ret) && ptys != null) {
                val last = (a.body.stmts.lastOrNull() as? ExprS)?.e
                val t0 = if (last == null) Ty.Unit else probeWith(names.zip(ptys), last)
                val t = if (ret.nullable && t0 is Ty.NBox) t0.inner else t0
                val r = if (ret.nullable) TypeRef(ret.name, ret.args, false) else ret
                if (t != null && t != Ty.RawPtr && t != Ty.Nothing && !(ret.nullable && t == Ty.Unit)) try { unify(r, if (t == Ty.Unit) Ty.UnitV else t, tps, env) } catch (x: CompileError) {}
            }
            pts.forEachIndexed { i, ptr ->
                if (!free(ptr)) return@forEachIndexed
                val pn = names[i]
                var found: Ty? = null
                fun scan(x: E) {
                    if (found != null) return
                    if (x is CallE && x.callee is NameE) {
                        val j = x.args.indexOfFirst { (it as? NameE)?.n == pn }
                        val fps = if (j >= 0 && lookup(x.callee.n) == null) sigs[x.callee.n]?.params else null
                        if (fps != null && fps.size == x.args.size) found = fps[j]
                    }
                    if (x is CallE && x.callee is MemberE && (x.callee.recv as? NameE)?.n == pn) {
                        val owners = classes.values.filter { hasMethod(Ty.Cls(it.name), x.callee.n) }
                        if (owners.size == 1) found = Ty.Cls(owners[0].name)
                    }
                }
                Subst(emptyMap(), rw = { x -> scan(x); null }).block(a.body)
                found?.let { t -> try { unify(ptr, t, tps, env) } catch (x: CompileError) {} }
            }
        }
        /** Follows lambda-local vals to the expression whose type is known outside the lambda. */
        fun origin(a: E, depth: Int = 0): E {
            if (depth < 8 && a is NameE && lookup(a.n) == null) locals[a.n]?.let { v -> if (v.type == null && !v.isVar) return origin(v.init, depth + 1) }
            // Through a generic pass-through function (`fun <T> id(x: T): T`): `yield(id(arg))`, `consume(id(materialize()))`.
            if (depth < 8 && a is CallE && a.callee is NameE && a.args.size == 1 && a.lambda == null && a.args[0] !is NamedE && a.callee.n !in methods && lookup(a.callee.n) == null) {
                val g = funDecls[a.callee.n]
                val tp = g?.typeParams?.singleOrNull()
                if (g != null && tp != null && g.recv == null && g.params.size == 1 && g.params[0].type.let { it.name == tp && !it.nullable && it.args.isEmpty() } &&
                    g.ret?.let { it.name == tp && !it.nullable && it.args.isEmpty() } == true) return origin(a.args[0], depth + 1)
            }
            return a
        }
        /** `materialize()` (a receiver method returning a free type) flowing into a place of known type [t]. */
        fun sink(a: E, t: Ty) {
            val o = origin(a)
            if (o is CallE && o.callee is NameE && o.args.isEmpty() && o.lambda == null && lookup(o.callee.n) == null) {
                val r = rets[o.callee.n]?.let { subst(it) } ?: return
                if (free(r) && t != Ty.Unit && t != Ty.RawPtr && t != Ty.Args) unify(r, t, tps, env)
            }
            // A receiver property (`consume(value)`, member or extension).
            val pn = (o as? NameE)?.n ?: ((o as? MemberE)?.takeIf { (it.recv as? NameE)?.n == "this" }?.n)
            if (pn != null && (o !is NameE || (lookup(pn) == null && pn !in locals))) {
                val r = propType(pn)?.let { subst(it) } ?: return
                if (free(r) && !r.nullable && t != Ty.Unit && t != Ty.RawPtr && t != Ty.Args) unify(r, t, tps, env)
            }
        }
        // Nullable sinks are skipped: class types do not carry nullability, so `CT` would be bound non-null.
        fun refNullable(r: TypeRef) = r.nullable && (try { resolve(TypeRef(r.name, r.args, false)) } catch (x: CompileError) { null }).let { it is Ty.Cls || it is Ty.Iface }
        for (v in locals.values) if (v.type != null && (!v.type.nullable || refNullable(v.type))) { val vt = try { resolve(v.type) } catch (x: CompileError) { null }; if (vt != null) sink(v.init, vt) }
        // Types named by local declarations that use the receiver (`fun f(): Buildee<Target> = this`): Parser.typeHint.
        for (c in calls) if ((c.callee as NameE).n == "\$typeHint") for (ta in c.typeArgs)
            if (ta.name == recv.name && recv.args.any { free(it) } && ta.args.none { free(it) }) try { unify(recv, resolve(ta), tps, env) } catch (x: CompileError) {}
        // `var temp = arg; temp = materialize()` (or an outer variable): the target's type.
        // Extensions on a concrete receiver type (`this.f()` with `fun Buildee<A>.f()`) fix the receiver's arguments.
        if (recv.args.any { free(it) }) for ((n, rt) in concrete) if (n in names || calls.any { (it.callee as NameE).n == n }) {
            try { unify(recv, resolve(rt), tps, env) } catch (x: CompileError) {}
            break
        }
        // `p = value` for a receiver property of a free type (member or extension `var`).
        for ((n, value) in assigns) {
            if (lookup(n) != null || n in locals) continue
            val r = propType(n)?.let { subst(it) } ?: continue
            if (!free(r) || r.nullable) continue
            if (value is LambdaE) { lamInfer(r, value); continue }
            val o = origin(value)
            val t = (if (o is NameE) (lookup(o.n)?.t ?: locals[o.n]?.type?.let { try { resolve(it) } catch (x: CompileError) { null } }) else probeType(o)) ?: continue
            if (t != Ty.Unit && t !is Ty.NBox) try { unify(r, t, tps, env) } catch (x: CompileError) {}
        }
        for ((n, value) in assigns) {
            val outer = lookup(n)
            val vt = if (outer != null) (if (locals[n] == null) outer.t else null) else locals[n]?.let { v ->
                if (v.type != null) (if (v.type.nullable) null else try { resolve(v.type) } catch (x: CompileError) { null })
                else origin(v.init).let { o -> if (o is CallE && o.callee is NameE && o.callee.n in rets && lookup(o.callee.n) == null) null else probeType(o) }
            }
            if (vt != null && vt !is Ty.NBox) sink(value, vt)
            // `var temp = materialize(); temp = arg`: the assigned value's type flows back into the initializer.
            val lv = locals[n]
            if (vt == null && outer == null && lv != null && lv.type == null) {
                val o = origin(value)
                val t = if (o is NameE) (lookup(o.n)?.t ?: locals[o.n]?.type?.let { try { resolve(it) } catch (x: CompileError) { null } })
                    else if (o is CallE && o.callee is NameE && o.callee.n in rets) null else probeType(o)
                if (t != null && t !is Ty.NBox) sink(lv.init, t)
            }
        }
        for (c in calls) {
            val n = (c.callee as NameE).n
            if (n in methods || c.lambda != null || c.args.any { it is NamedE }) continue
            val gd = funDecls[n] ?: (if (lookup(n) == null) owner?.methods?.get(n) else null)
            if (gd != null && gd.typeParams.isNotEmpty() && gd.params.size == c.args.size) {
                // `shareTypeInfo(x, materialize())` with `fun <T> shareTypeInfo(from: T, to: T)`: the other argument's type.
                gd.params.forEachIndexed { i, p ->
                    if (p.type.name !in gd.typeParams || p.type.nullable || p.type.args.isNotEmpty()) return@forEachIndexed
                    val j = gd.params.indices.firstOrNull { j -> j != i && gd.params[j].type.name == p.type.name && !gd.params[j].type.nullable && origin(c.args[j]).let { o -> !(o is CallE && o.callee is NameE && o.callee.n in rets) } } ?: return@forEachIndexed
                    val o = origin(c.args[j]); if (o is LambdaE || o is NamedE) return@forEachIndexed
                    val t = probeType(o) ?: return@forEachIndexed
                    sink(c.args[i], t)
                }
                continue
            }
            // (also a method of the enclosing class: local functions of methods are lifted to methods)
            val om = if (lookup(n) == null && n !in sigs) owner?.methods?.get(n)?.takeIf { it.typeParams.isEmpty() } else null
            val ps = sigs[n]?.params ?: om?.params?.map { p -> try { resolve(p.type) } catch (x: CompileError) { Ty.Unit } } ?: continue
            if (ps.size != c.args.size) continue
            val decl = funDecls[n]
            // `foo(this)` with `fun foo(c: Controller<String>)`: the receiver's type.
            c.args.forEachIndexed { i, a -> if ((a as? NameE)?.n == "this" && recv.args.any { free(it) }) try { unify(recv, ps[i], tps, env) } catch (x: CompileError) {} }
            c.args.forEachIndexed { i, a -> val dt = decl?.params?.getOrNull(i)?.type ?: om?.params?.getOrNull(i)?.type
                if (dt?.nullable != true || refNullable(dt)) sink(a, ps[i]) }
        }
        // `for (i in 1..3) emit(i)`, `var n = 0; emit(n + 1)`: a name declared with two different types stays unknown.
        val known by lazy {
            val out = ArrayList(lamParams)
            val clash = HashSet<String>()
            for ((n, type) in typed) {
                val sc = Scope().also { sc -> out.forEach { (k, t) -> sc.vars[k] = Local("%probe.$k", t, false) } }
                scopes.add(sc)
                val t = try { type() } finally { scopes.removeAt(scopes.size - 1) }
                val old = out.firstOrNull { it.first == n }
                if (t == null || t == Ty.Unit || t == Ty.RawPtr || t == Ty.Nothing || (old != null && old.second != t)) { clash.add(n); out.removeAll { it.first == n } }
                else if (old == null && n !in clash) out.add(n to t)
            }
            out
        }
        /** [known] with the parameters of the lambdas around [c]. */
        fun inside(c: CallE): List<Pair<String, Ty>> = lamsOf[c].orEmpty().fold(known as List<Pair<String, Ty>>) { names, (n, type) ->
            val sc = Scope().also { sc -> names.forEach { (k, t) -> sc.vars[k] = Local("%probe.$k", t, false) } }
            scopes.add(sc)
            val t = try { type() } finally { scopes.removeAt(scopes.size - 1) }
            names.filter { it.first != n } + listOfNotNull(t?.let { n to it })
        }
        val nothingArgs = HashMap<String, HashSet<Ty>>()
        val sameAs = ArrayList<Pair<String, String>>()
        // Parameters bound by an argument here: `emit(Loading); emit(Data(x))` gives the common supertype of all arguments.
        val byArgs = HashSet<String>()
        for (c in calls) {
            val n = (c.callee as NameE).n
            val ps = methods[n] ?: continue
            val cargs = allArgs(c)
            if (ps.size != cargs.size) continue
            cargs.forEachIndexed { i, a ->
                val pr = subst(ps[i])
                if (free(pr) && a is LambdaE) { lamInfer(pr, a); return@forEachIndexed }
                val again = pr.name in byArgs && pr.args.isEmpty()
                if (!free(pr) && !again || a is LambdaE || a is NamedE) return@forEachIndexed
                val o = origin(a)
                // `emit2(get())` with `get(): K1` into a `K2` parameter: K2 is K1 (bound below once K1 is).
                if (o is CallE && o.callee is NameE && o.args.isEmpty() && o.lambda == null && lookup(o.callee.n) == null && pr.args.isEmpty() && !pr.nullable)
                    rets[o.callee.n]?.let { subst(it) }?.let { r -> if (r.name in tps && r.args.isEmpty() && r.name != pr.name) sameAs.add(pr.name to r.name) }
                val t = (if (o is NameE && lookup(o.n) == null) locals[o.n]?.type?.let { try { resolve(it) } catch (x: CompileError) { null } } else null)
                    ?: (if (o is NameE && lookup(o.n) == null) recvField(o.n) else null)
                    ?: probeWith(lamParams, o) ?: probeWith(inside(c), o) ?: return@forEachIndexed
                // `yield(null)` / `yield(throw e)`: `Nothing?` / `Nothing` unless something else binds it (below).
                if (pr.name in tps && pr.args.isEmpty() && ((t == Ty.RawPtr && o is NullL) || t == Ty.Nothing)) nothingArgs.getOrPut(pr.name) { HashSet() }.add(t)
                if (again) { env[pr.name]?.let { old -> if (t != Ty.Nothing) lub(old, t)?.let { env[pr.name] = it } }; return@forEachIndexed }
                if (t != Ty.Unit && t != Ty.RawPtr && t != Ty.Args) { unify(pr, t, tps, env); if (pr.name in tps && pr.name in env) byArgs.add(pr.name) }
            }
        }
        // `val x: Buildee<TargetType> = this` (also in local functions / classes inside the lambda): a type naming the
        // receiver's class with concrete arguments, in a body that uses its receiver, binds the receiver's arguments.
        if (recv.args.any { free(it) }) {
            val seq = ArrayList<String>()
            val probe = object : AbstractMap<String, TypeRef>() {
                override val entries: Set<Map.Entry<String, TypeRef>> get() = emptySet()
                override fun get(key: String): TypeRef? { seq.add(key); return null }
            }
            Subst(probe).block(b)
            var usesThis = false
            Subst(emptyMap(), rw = { x -> if (x is NameE && (x.n == "this" || x.n.startsWith("this@"))) usesThis = true; null }).block(b)
            if (usesThis) for (k in seq.indices) {
                if (seq[k] != recv.name || k + recv.args.size >= seq.size + 1) continue
                val args = (1..recv.args.size).map { seq.getOrNull(k + it) ?: "" }
                if (args.any { it.isEmpty() || it in tps || (it !in classes && it !in classDecls && it !in setOf("Int", "Long", "String", "Double", "Boolean", "Char")) }) continue
                val cand = TypeRef(recv.name, args.map { TypeRef(it, emptyList(), false) }, false)
                try { unify(recv, resolve(cand), tps, env); break } catch (x: CompileError) {}
            }
        }
        repeat(2) { for ((x, y) in sameAs) { if (x !in env) env[y]?.let { env[x] = it }; if (y !in env) env[x]?.let { env[y] = it } } }
        for ((tp, ts) in nothingArgs) if (tp !in env) env[tp] = if (Ty.RawPtr in ts) Ty.RawPtr else Ty.Nothing
    }

    /**
     * `with(r) { ... return x ... }`: the lambda is expanded in place, so `return` leaves the enclosing function
     * (non-local return). The receiver is a local `this` (also the implicit context value).
     */
    internal fun inlineWith(r: Val, b: Block): Val {
        // The receiver moves into the block's scope: no longer a pending call argument (see releaseArgTemps).
        for (k in argTemps.indices) if (argTemps[k].first === r) argTemps[k] = Triple(Val(r.v, r.t, false), argTemps[k].second, argTemps[k].third)
        scopes.add(Scope())
        val l = declare("this", r.t, false, r.owned && r.t.isRef)
        emit("store ${r.t.llvm} ${r.v}, ptr ${l.slot}")
        val v = genBlockBody(ownReceiver(b, r.t), true)
        if (!term && v.t.isRef && !v.owned && v.v != "null" && v.v != "") retain(v.v, v.t)
        if (!term) releaseScope(scopes.last())
        scopes.removeAt(scopes.size - 1)
        return if (v.t.isRef) Val(v.v, v.t, true) else v
    }

    /** Does a block contain an unlabeled `return` outside nested lambdas (a non-local return if the lambda were inline)? */
    internal fun hasReturn(ss: List<S>): Boolean {
        fun b(x: Block?) = x != null && hasReturn(x.stmts)
        fun e(x: E?): Boolean = when (x) {
            is IfE -> e(x.cond) || b(x.th) || b(x.el)
            is WhenE -> x.branches.any { b(it.body) }
            is TryE -> b(x.body) || x.catches.any { b(it.body) } || b(x.fin)
            is BinE -> e(x.l) || e(x.r)
            // A nested `with` with a return is expanded in place too: its return leaves the enclosing function.
            is CallE -> x.callee is NameE && x.callee.n == "with" && (b(x.lambda) || x.args.any { it is LambdaE && b(it.body) })
            else -> false
        }
        return ss.any { s -> when (s) {
            is RetS -> true
            is ExprS -> e(s.e)
            is VarS -> e(s.init)
            is AssignS -> e(s.value)
            is WhileS -> b(s.body)
            is ForS -> b(s.body)
            else -> false
        } }
    }

    internal val probingGeneric = HashSet<String>()

    /**
     * Return type of the generic instance [sym] of expression-bodied [f] without a declared return type: its body is
     * generated once with the instance's type bindings (already in `tenv`) in a fresh scope and the IR is rolled back.
     */
    internal fun probeGenericRet(f: FunD, sym: String, ps: List<Ty>, cls: ClassInfo?): Ty {
        if (!probingGeneric.add(sym)) fail("recursive generic function '${f.name}' needs an explicit return type")
        val snap = Snapshot(); val so = owner; val sr = retTy; val sl = line; val sco = inCoroutine; val spl = probedLambda
        val savedScopes = ArrayList(scopes); val sts = ArrayList(tryStack); val sfs = ArrayList(finStack)
        try {
            owner = cls; retTy = Ty.Unit; line = f.line; inCoroutine = f.isSuspend; probedLambda = null
            scopes.clear(); scopes.add(Scope())
            f.params.forEachIndexed { i, p -> declare(p.name, ps[i], false, false) }
            val t = genExpr(f.exprBody!!).t
            if (t == Ty.RawPtr || t == Ty.Args) fail("expression-bodied function '${f.name}' needs an explicit return type")
            return if (t == Ty.Nothing) Ty.Unit else t
        } finally {
            probingGeneric.remove(sym)
            scopes.clear(); scopes.addAll(savedScopes); tryStack.clear(); tryStack.addAll(sts); finStack.clear(); finStack.addAll(sfs)
            snap.restore(); owner = so; retTy = sr; line = sl; inCoroutine = sco; probedLambda = spl
        }
    }

    /** `Box<Int>` -> the monomorphized class `Box$Int`; requests the instance if the program does not have it yet. */
    internal fun instanceTy(n: String, args: List<TypeRef>): Ty {
        val tps = genericClasses[n]?.typeParams ?: genericIfaces.getValue(n).typeParams
        if (args.size != tps.size) fail("$n expects ${tps.size} type arguments")
        val concrete = args.map { tyRef(resolveRet(it)) }  // type arguments name the instance: Unit stays Unit
        val m = mangle(n, concrete)
        if (m in classes) return Ty.Cls(m)
        if (m in ifaces) return Ty.Iface(m)
        // Recorded, and a placeholder type goes on (this pass's output is discarded, see generate).
        touchedMissing = true
        missing.getOrPut(m) { NeedInstance(n, concrete) }
        return if (n in genericClasses) Ty.Cls(m) else Ty.Iface(m)
    }

    /** Binds type parameters in [ref] against the concrete argument type [t]; the first binding wins (later args coerce). */
    /**
     * Constraint system of one generic call (step 2 of docs/constraint-solver-plan.md): lower bounds per type
     * parameter, in argument order. A variable is fixed to its bound when all bounds agree, to the least common
     * class/interface of class-typed bounds otherwise, else (no common supertype) to the first bound as before.
     */
    internal inner class Constraints {
        val lower = LinkedHashMap<String, ArrayList<Ty>>()
        fun collect(ref: TypeRef, t: Ty, tps: List<String>) {
            val one = LinkedHashMap<String, Ty>()
            unify(ref, t, tps, one)
            for ((k, v) in one) lower.getOrPut(k) { ArrayList() }.add(v)
        }
        fun solveInto(env: MutableMap<String, Ty>) {
            for ((k, bs) in lower) if (k !in env) env[k] = solve(bs)
        }
        fun solve(bs: List<Ty>): Ty {
            // `compareValues(null, 1)`: a null makes the type of the other arguments nullable.
            val vals = bs.filter { it != Ty.RawPtr }
            if (vals.isEmpty() || vals.size == bs.size) return solve0(bs)
            val t = solve0(vals)
            return if (t == Ty.Str || boxName(t) == null) t else if ("Any" in ifaces) Ty.NBox(t) else throw NeedAny()
        }
        private fun solve0(bs: List<Ty>): Ty = bs.distinct().singleOrNull() ?: bs.drop(1).fold(bs[0] as Ty?) { a, b -> a?.let { lub(it, b) } } ?: bs[0]
    }

    /** Supertypes of a class/interface type, nearest first (the type itself, superclasses, then interfaces). */
    internal fun supertypes(t: Ty): List<Ty>? = when (t) {
        is Ty.Cls -> { val ci = classes[t.name] ?: return null
            (listOf(t.name) + ci.ancestors).map { Ty.Cls(it) as Ty } + (listOf(t.name) + ci.ancestors).flatMap { classes[it]?.supers.orEmpty() }.filter { it in ifaces }.distinct().map { Ty.Iface(it) } }
        is Ty.Iface -> listOf(t) + ifaceDecls[t.name]?.supers.orEmpty().filter { it in ifaces }.map { Ty.Iface(it) }
        else -> null
    }

    /** Least common supertype of two class/interface types (first shared superclass of [a], else [nearestIface]), or null. */
    internal fun lub(a: Ty, b: Ty): Ty? {
        if (a == b) return a
        val sb = supertypes(b)?.toSet() ?: return null
        val common = supertypes(a)?.filter { it in sb && !(it is Ty.Cls && it.name.substringBefore('$') in genericClasses) && !(it is Ty.Iface && instOrigin[it.name] != null) }.orEmpty()
        val first = common.firstOrNull() as? Ty.Iface ?: return common.firstOrNull()
        return nearestIface(common.mapNotNull { (it as? Ty.Iface)?.name }.toSet() - "Any") ?: first
    }

    /**
     * The type of [items] of the types [ts] kept in one list or map: their least common supertype, `T?` next to a null,
     * and `Any` for unrelated types. Int literals take the type of the other integers.
     */
    internal fun joinTypes(items: List<E>, ts: List<Ty>): Ty {
        if (ts.distinct().size == 1 || ts.any { fnSig(it) != null || it == Ty.Unit || it == Ty.UnitV }) return ts[0]
        fun lit(e: E): Boolean = e is IntL || (e is UnE && e.op == UnOp.NEG && lit(e.e))
        // `null`, also at the end of every branch of an `if` or `when`.
        fun isNull(e: E): Boolean = e is NullL || e is WhenE && e.branches.all { b -> (b.body.stmts.lastOrNull() as? ExprS)?.let { isNull(it.e) } == true }
        val vals = ts.indices.filter { !(isNull(items[it]) || ts[it] == Ty.Nothing) }
        if (vals.isEmpty()) return ts[0]
        val nullable = items.any(::isNull) || ts.any { it is Ty.NBox }
        val plain = vals.map { i -> i to ts[i].let { if (it is Ty.NBox) it.inner else it } }
        val ds = plain.filter { (i, t) -> !(t == Ty.I32 && lit(items[i])) }.map { it.second }.distinct().takeIf { it.size == 1 && it[0].isInt } ?: plain.map { it.second }.distinct()
        val t = ds.drop(1).fold(ds[0] as Ty?) { a, b -> a?.let { lub(it, b) } } ?: if ("Any" in ifaces) Ty.Iface("Any") else throw NeedAny()
        return if (!nullable || t == Ty.Str || boxName(t) == null) t else if ("Any" in ifaces) Ty.NBox(t) else throw NeedAny()
    }

    /** May a list or map with elements of type [from] be used as one of [to]? Only references: they are stored alike. */
    internal fun elemUpcast(from: Ty, to: Ty): Boolean =
        from == to || ((from is Ty.Cls || from is Ty.Iface) && fnSig(from) == null && fits(from, to)) ||
            (from is Ty.ListTy && to is Ty.ListTy && elemUpcast(from.elem, to.elem))

    internal fun unify(ref: TypeRef, t: Ty, tps: List<String>, env: MutableMap<String, Ty>) {
        // `T?` against `Int?` binds `T` to `Int`.
        if (ref.name in tps) { if (ref.name !in env && t != Ty.Nothing) env[ref.name] = if (ref.nullable && t is Ty.NBox) t.inner else t; return }
        when {
            t is Ty.ListTy && ref.args.size == 1 -> unify(ref.args[0], t.elem, tps, env)
            t is Ty.MapTy && ref.args.size == 2 -> { unify(ref.args[0], t.k, tps, env); unify(ref.args[1], t.v, tps, env) }
            t is Ty.Iface && (baseFn(ref.name) == "\$Fn" || baseFn(ref.name) == "\$FnR") -> fnSig(t)?.let { s -> if (s.params.size + 1 == ref.args.size) { s.params.forEachIndexed { i, p -> unify(ref.args[i], p, tps, env) }; unify(ref.args.last(), s.ret, tps, env) } }
            t is Ty.Cls || t is Ty.Iface -> {
                val n = if (t is Ty.Cls) t.name else (t as Ty.Iface).name
                val o = instOrigin[n]
                if (o != null && (o.first == ref.name || o.first == OBJ_MAP && ref.name in MAP_TYPES || o.first == "HashSet" && ref.name in SET_TYPES) && o.second.size == ref.args.size) {
                    val saved = tenv; tenv = emptyMap()
                    val tys = try { o.second.map { resolve(it) } } finally { tenv = saved }
                    ref.args.forEachIndexed { i, a -> unify(a, tys[i], tps, env) }
                } else if (ref.name == "Iterable" && copiesToList(t)) copiedElem(t)?.let { unify(ref.args[0], it, tps, env) }
                else if (t is Ty.Cls) classes[n]?.let { c -> val widened = nothingSupers(c); c.supers.filter { it !in widened } }?.forEach { s -> unify(ref, if (s in ifaces) Ty.Iface(s) else Ty.Cls(s), tps, env) }
                else ifaceDecls[n]?.supers?.forEach { s -> if (s !in nothingInstances[n].orEmpty()) unify(ref, Ty.Iface(s), tps, env) }
            }
        }
    }

    /** Top-level extension functions (`ext$Recv$name`) by name; those of a class come before those of its supertypes. */
    internal val extFuns: Map<String, List<FunD>> by lazy {
        val supers = (prog.classes + genericClasses.values).associate { it.name to it.supers } + (prog.ifaces + genericIfaces.values).associate { it.name to it.supers }
        fun below(n: String, of: String): Boolean = n != of && (of == "Any" || supers[n]?.any { it == of || it != n && below(it, of) } == true)
        fun receiver(f: FunD): String = f.params[0].type.name.let { if (it in f.typeParams) TypeParamBounds.bounds["${f.line}:$it"]?.name ?: "Any" else it }
        prog.funs.filter { it.name.startsWith("ext$") }.groupBy { it.sourceName.removePrefix("ext$").substringAfter("$") }
            .mapValues { (_, fs) -> if (fs.size < 2) fs else ArrayList<FunD>().also { sorted ->
                for (f in fs) sorted.add(sorted.indexOfFirst { below(receiver(f), receiver(it)) }.let { if (it < 0) sorted.size else it }, f)
            } }
    }
    private val SET_TYPES = setOf("Set", "MutableSet", "LinkedHashSet")
    internal val LISTY = setOf("List", "MutableList", "ArrayList", "Array", "Collection", "MutableCollection", "Iterable")

    /**
     * The extensions meant by operator function [n] on a number, Char, Boolean or String of type [t] with argument [arg]:
     * those for operands without a built-in operator, which always wins (`2.0 * vector`, `"ab" * 3`).
     */
    internal fun operatorExtensions(t: Ty, n: String, arg: E): List<FunD> {
        val fs = extFuns[n]?.filter { f -> f.params.size == 2 && !f.params[0].type.nullable && extMatches(t, f.params[0].type, f.typeParams) }.orEmpty()
        return if (fs.isEmpty() || isBuiltInOperator(t, n, arg)) emptyList() else fs
    }

    private fun isBuiltInOperator(t: Ty, n: String, arg: E): Boolean {
        if (!t.isNum && t != Ty.Char && t != Ty.I1 && t != Ty.Str || t == Ty.Str && n == "plus" || n !in OPERATOR_NAMES) return true
        val a = probeType(arg)
        return a == null || a is Ty.NBox || when {
            t.isNum -> a.isNum
            n == "compareTo" -> a == t
            t == Ty.Char -> n == "plus" && a.isInt || n == "minus" && (a.isInt || a == Ty.Char)
            else -> false
        }
    }

    /** Does extension receiver type [recv] (with the extension's type parameters [tps]) accept a value of type [t]? */
    internal fun extMatches(t: Ty, recv: TypeRef, tps: List<String>): Boolean {
        if (recv.name in tps) return true
        return when (t) {
            is Ty.ListTy -> recv.name in LISTY
            is Ty.MapTy -> recv.name in MAP_TYPES
            is Ty.Cls -> {
                val ci = classes.getValue(t.name)
                val names = (listOf(t.name) + ci.ancestors + ci.supers)
                recv.name in names || recv.name in SET_TYPES && instOrigin[t.name]?.first == "HashSet" && (recv.args.any { it.name in tps } || resolveOrNull(recv) == t) || names.any { instOrigin[it]?.first == recv.name } || recv.name in MAP_TYPES && instOrigin[t.name]?.first == OBJ_MAP ||
                    recv.name == "Iterable" && copiesToList(t)
            }
            is Ty.Iface -> (listOf(t.name) + ifaceDecls[t.name]?.supers.orEmpty()).any { recv.name == it || instOrigin[it]?.first == recv.name } ||
                // Extension on a function type (`fun (suspend () -> T).startCoroutine`).
                // `(Int.() -> T).p` also takes a plain `(Int) -> T` value: the two are twins (twinFn) at run time.
                (recv.name.startsWith("\$Fn") && (t.name.startsWith(recv.name + "$") || setOf(recv.name, "$" + t.name.drop(1).substringBefore("$")) == setOf("\$Fn", "\$FnR")) &&
                    fnSig(t)?.let { it.params.size + 1 == recv.args.size } == true)
            // `fun Any.f()` / `fun Any?.f()` on a primitive or String: the receiver is boxed.
            else -> recv.args.isEmpty() && (recv.name == "Any" && "Any" in ifaces && t != Ty.Unit && t != Ty.RawPtr && t != Ty.Args ||
                (try { resolve(recv) } catch (_: CompileError) { null }) == t)
        }
    }

    /** The extension receiver `$this_ext` of the member extension being compiled has property / method [n]. */
    internal fun extRecvHas(n: String, call: Boolean): Boolean {
        // The hidden delegate of a member extension property belongs to the dispatch receiver.
        if (n.startsWith("\$dg\$")) return false
        val t = lookup("\$this_ext")?.t as? Ty.Cls ?: return false
        val c = classes[t.name] ?: return false
        return if (call) hasMethod(t, n) else c.index(n) >= 0 || "\$prop\$$n" in c.methods
    }
    /**
     * A function value [n] called on a receiver of type [t] while an extension function [n] applies to it too: Kotlin
     * picks one by scope level (KT-37592), which is not modeled, so the call is refused rather than maybe miscompiled.
     */
    internal fun refuseValueVsExt(n: String, t: Ty?) {
        if (t != null && (hasMext(n, t) || extFuns[n]?.any { it.params.isNotEmpty() && extMatches(t, it.params[0].type, it.typeParams) } == true))
            fail("a function value and an extension function both named '$n' are not supported")
    }

    /** A member extension `mext$m` applicable to [t] exists on an enclosing object or an implicit receiver. */
    internal fun hasMext(m: String, t: Ty): Boolean {
        if (owner?.let { hasMemberExt(Ty.Cls(it.name), m, t) } == true) return true
        val rt = lookup("this")?.t
        return rt != null && (rt is Ty.Cls && rt.name != owner?.name || rt is Ty.Iface) && hasMemberExt(rt, m, t) || capturedMext(m, t) != null
    }

    /** The companion object (of class [cls] or a class it is nested in) declaring a member extension [m] applicable to [t]. */
    internal fun companionMext(cls: String, m: String, t: Ty): String? {
        var c = cls
        while (true) {
            prog.companions[c]?.first?.takeIf { it != cls }?.let { cn ->
                if (hasMemberExt(Ty.Cls(cn), m, t) && !hasMember(t, m)) return cn
            }
            c = NestedClasses.outer[c] ?: return null
        }
    }

    internal fun hasMember(t: Ty, n: String): Boolean = when (t) {
        is Ty.Cls -> classes.getValue(t.name).let { n in it.methods || it.index(n) >= 0 }
        // Generic methods are only in the declaration: [IfaceInfo] has their instances.
        is Ty.Iface -> ifaces[t.name]?.methods?.containsKey(n) == true || ifaceDecls[t.name]?.methods?.any { it.name == n } == true
        else -> false
    }

    /** All classes of this pass have their supertypes in [classes]: what follows from them does not change any more. */
    private var classesKnown = false
    private val supertypesMemo = HashMap<String, Set<String>>()
    private val instanceClassesMemo = HashMap<Pair<String, Boolean>, List<String>>()

    /** The class [c] and all its supertypes. */
    private fun supertypes(c: String): Set<String> {
        fun find(): Set<String> {
            val seen = LinkedHashSet<String>()
            fun add(n: String) {
                if (!seen.add(n)) return
                val d = classDecls[n] ?: return
                d.supers.forEach { add(it) }
                classes[n]?.let { ci -> ci.supers.forEach { add(it) }; ci.ancestors.forEach { add(it) } }
            }
            add(c)
            return seen
        }
        return if (classesKnown) supertypesMemo.getOrPut(c) { find() } else find()
    }

    /** Classes whose instances are instances of the class or interface named [n] (generic instances included for `Box<*>`). */
    internal fun instanceClasses(n: String, star: Boolean): List<String> {
        fun find(): List<String> {
            val targets = if (star) (classes.keys + ifaces.keys).filter { it == n || it.startsWith("$n$") }.toSet() else setOf(n)
            return classes.keys.filter { c -> supertypes(c).any { it in targets } }.sorted()
        }
        return if (classesKnown) instanceClassesMemo.getOrPut(n to star) { find() } else find()
    }

    /** Static upcast check: is every value of type [a] a [b]? */
    internal fun statically(a: Ty, b: Ty): Boolean = a == b ||
        (a is Ty.Cls && b is Ty.Cls && b.name in classes.getValue(a.name).ancestors) ||
        (a is Ty.Cls && b is Ty.Iface && a.name in instanceClasses(b.name, false))

    internal fun resolveOrNull(t: TypeRef): Ty? = try { resolve(TypeRef(t.name, t.args, false)) } catch (_: CompileError) { null }

    /** Declaration line of the generic function instance being generated (key of [TypeParamBounds]); -1 outside. */
    internal var instLine = -1
    /** The generic function instance being generated; null outside. */
    internal var instFun: FunD? = null

    /** Slots of aliases made by `x is Int?`-style smart casts (unboxed although the value may be null). */
    internal val nullableAliases = HashSet<String>()

    /** `x++` with an `operator fun T?.inc()` extension: the operator call resolves to the extension. */
    internal var incViaExt = false

    /** Set while generating a call whose receiver is `x!!` (see [method]). */
    internal var nonNullRecv = false

    /** Is `::n` a function that only the expected type tells apart: overloaded, generic or known to the compiler alone? */
    private fun needsExpected(n: String): Boolean = lookup(n) == null && (n in Overloads.map || funDecls[n]?.typeParams?.isNotEmpty()
        ?: (n !in classDecls && n !in globalVars && prog.globals.none { it.name == n } && "\$get\$$n" !in sigs && owner?.let { hasMethod(Ty.Cls(it.name), n) || it.index(n) >= 0 } != true))

    /** An argument with a known parameter type: lambdas get their parameter/return types from a function type. */
    internal fun argFor(a: E, t: Ty, own: Boolean = false): Val =
        adaptedRef(a, t) ?: if (a is LambdaE) (samSig(t)?.let { (s, recv) -> genLambda(a, s.params, s.ret, recv, susp = s.suspend) }
            ?: fnSig(t).let { s -> genLambda(a, s?.params, s?.ret, isRecvFn(t), susp = t is Ty.Iface && isSuspFnName(t.name)) }) else withExpected(a, t) {
            if (a is UnE && a.op == UnOp.REF) refExpected = fnSig(t)
            try { if (own) genArg(a) else genExpr(a) } finally { refExpected = null }
        }

    /**
     * The single abstract method of fun interface [t] (an instance `I$Int` too), when a lambda the parser left
     * unwrapped is passed there (a parameter typed by the receiver's type arguments, `fun with(b: Consumer<T>)`):
     * the lambda is typed by it, then [samConvert] wraps it. Second: an extension method (a receiver lambda).
     */
    internal fun samSig(t: Ty): Pair<FunSig, Boolean>? {
        if (t !is Ty.Iface || fnSig(t) != null) return null
        val base = instOrigin[t.name]?.first ?: t.name
        val c = classDecls["$base\$Sam"] ?: genericClasses["$base\$Sam"] ?: return null
        val m = c.methods.singleOrNull() ?: return null
        return (ifaces[t.name]?.methods?.get(m.name) ?: return null) to (c.fields.single().type?.name?.startsWith("\$FnR") == true)
    }

    /** The function type of the method of a generic fun interface [t] (`Fold<S>`); [coerce] wraps the lambda typed by it. */
    private fun samFnRef(t: TypeRef): TypeRef? {
        val c = genericClasses["${t.name}\$Sam"]?.takeIf { t.args.size == it.typeParams.size } ?: return null
        return Subst(c.typeParams.zip(t.args).toMap()).ty(c.fields.single().type!!)
    }

    /**
     * Adapted reference `::f` passed where a function type is expected whose shape differs from `f`'s: defaults and
     * varargs are filled in, and a result is dropped when `Unit` is expected. Lowered to a lambda of the expected type.
     */
    internal fun adaptedRef(a: E, t: Ty): Val? {
        if (a !is UnE || a.op != UnOp.REF || a.e !is NullL) return null
        val s = fnSig(t) ?: return null
        if (isRecvFn(t)) return null
        var n = a.ref!!
        // `::f` of an overloaded top-level function: the overload whose parameter types match the expected type.
        if (n in Overloads.map && lookup(n) == null) {
            val c = Overloads.map.getValue(n).filter { o -> o.params.size == s.params.size && o.params.withIndex().all { (i, q) -> (try { resolve(q.type) } catch (x: CompileError) { null }) == s.params[i] } }
            n = c.singleOrNull()?.name ?: fail("cannot choose an overload of ::$n for ${t}")
            // References to the same resolved overload share their stateless closure class.
            val le = compilationContext.overloadReferences.getOrPut(n to t.toString()) {
                val names = s.params.indices.map { "rp\$$it" }
                val call = CallE(NameE(n, line = line), emptyList(), names.map { NameE(it, line = line) }, null, line = line)
                LambdaE(Block(listOf(ExprS(call, line = line)), names, s.params.map { tyRef(it) }), line = line)
            }
            return genLambda(le, s.params, s.ret, susp = t is Ty.Iface && isSuspFnName(t.name))
        }
        val f = funDecls[n]?.takeIf { it.typeParams.isEmpty() && it.recv == null } ?: return null
        val exact = f.params.size == s.params.size && f.params.none { it.vararg } && (f.ret?.let { resolveRet(it) } ?: return null).let { it == s.ret || s.ret != Ty.Unit }
        if (exact) return null
        if (s.params.size > f.params.size && f.params.none { it.vararg }) return null
        val le = RefLambdas.map.getOrPut(a to s.params.toString()) {
            val names = s.params.indices.map { "rp\$$it" }
            val call = CallE(NameE(n, line = line), emptyList(), names.map { NameE(it, line = line) }, null, line = line)
            LambdaE(Block(listOf(ExprS(call, line = line)), names, s.params.map { tyRef(it) }), line = line)
        }
        return genLambda(le, s.params, s.ret)
    }

    /** Expected types of generic calls in result position, used to infer a type parameter that only appears in the return type. */
    internal val expected = ArrayList<Pair<CallE, Ty>>()
    /** The same for lambdas in result position (`{ a -> { b -> a - b } }`): they take their parameter types from it. */
    internal val expectedLambdas = ArrayList<Pair<LambdaE, Ty>>()
    /** The same for integer literals (`if (c) 1 else f()` of type `Long`) and for `?:`, whose sides may have different types. */
    private val expectedTails = ArrayList<Pair<E, Ty>>()

    internal fun <R> withExpected(a: E, t: Ty, f: () -> R): R {
        val tails = ArrayList<CallE>(); val lambdas = expectedLambdas.size; val others = expectedTails.size
        fun collect(x: E?) {
            when (x) {
                is CallE -> tails.add(x)
                is LambdaE -> expectedLambdas.add(x to t)
                is IntL -> if (x !== a) expectedTails.add(x to ((t as? Ty.NBox)?.inner ?: t))
                is MemberE -> if (x !== a && instOrigin[(t as? Ty.Cls)?.name]?.first == "HashSet") expectedTails.add(x to t)
                is UnE -> if (x.op == UnOp.NEG && x.e is IntL && t != Ty.I8) collect(x.e)
                is BinE -> if (x.op == BinOp.ELVIS) { expectedTails.add(x to t); collect(x.r) }
                is IfE -> { collect((x.th.stmts.lastOrNull() as? ExprS)?.e); collect((x.el?.stmts?.lastOrNull() as? ExprS)?.e) }
                is WhenE -> x.branches.forEach { collect((it.body.stmts.lastOrNull() as? ExprS)?.e) }
                is TryE -> (listOf(x.body) + x.catches.map { it.body }).forEach { collect((it.stmts.lastOrNull() as? ExprS)?.e) }
                else -> {}
            }
        }
        if (t != Ty.Unit && t != Ty.Nothing) collect(a)
        val n = expected.size
        for (c in tails) expected.add(c to t)
        try { return f() } finally {
            while (expected.size > n) expected.removeAt(expected.size - 1)
            while (expectedLambdas.size > lambdas) expectedLambdas.removeAt(expectedLambdas.size - 1)
            while (expectedTails.size > others) expectedTails.removeAt(expectedTails.size - 1)
        }
    }

    /** The type of the enclosing class's field [n] (a closure's captured value inside its `invoke`), if any. */
    internal fun capturedFnType(n: String): Ty? = owner?.fields?.firstOrNull { it.first == n }?.second

    /**
     * Supertypes of [c] with function types (`class A : Int.() -> String`, kept by the parser as `$Fn` / `$FnR` with
     * type arguments) resolved to their interfaces; a class implements the twin too, like a closure ([twinFn]).
     */
    internal fun classSupers(c: ClassD): List<String> = declaredSupers(c).let { ss -> ss + ss.flatMap { s -> if (s in ifaces) nothingInstances[s].orEmpty() else emptyList() }.filter { it !in ss }.distinct() }

    private fun declaredSupers(c: ClassD): List<String> = c.supers.flatMap { s ->
        val args = c.superTypeArgs[s]
        if (!isFnSuper(s) || args == null) listOf(s)
        else {
            val ft = resolve(TypeRef(s, args, false)) as Ty.Iface
            val sig = fnSig(ft) ?: fail("unknown function type $ft")
            listOfNotNull(ft.name, twinFn(sig.params, sig.ret, s == "\$FnR")?.name)
        }
    }

    internal fun isRecvFn(t: Ty) = t is Ty.Iface && t.name.startsWith("\$FnR")

    /** The `invoke` signature if [t] is a function type. */
    internal fun fnSig(t: Ty): FunSig? = (t as? Ty.Iface)?.takeIf { it.name.startsWith("\$Fn") }?.let { ifaces[it.name]?.methods?.get("invoke") }

    /** Function type `(ps) -> r`: the interface `$Fn$...` with one `invoke` method (requested if not in the program yet). */
    /** Function type; [receiver]: `R.(A) -> X` (a distinct `$FnR...` interface whose first parameter is `this`). */
    internal fun fnTy(ps: List<Ty>, r: Ty, receiver: Boolean = false, susp: Boolean = false): Ty.Iface {
        val name = mangle((if (receiver) "\$FnR" else "\$Fn") + (if (susp) "S" else ""), (ps + r).map { tyRef(it) })
        if (name in ifaces) return Ty.Iface(name)
        throw NeedIface(InterfaceD(name, listOf(FunD("invoke", ps.mapIndexed { i, t -> Param("p$i", tyRef(t)) }, tyRef(r), null, null, 0)), 0))
    }

    /**
     * `R.(A) -> T` and `(R, A) -> T` are the same type at run time: every closure implements both interfaces (same
     * `invoke` signature), so a value of one converts to the other without a wrapper.
     */
    internal fun twinFn(ps: List<Ty>, r: Ty, receiver: Boolean, susp: Boolean = false): Ty.Iface? = if (ps.isEmpty()) null else fnTy(ps, r, !receiver, susp)
    internal var suspConvN = 0
    internal var curFunKey = ""
    internal fun isFnTwin(a: Ty, b: Ty): Boolean = a is Ty.Iface && b is Ty.Iface &&
        ((a.name.startsWith("\$FnR$") && b.name == "\$Fn$" + a.name.removePrefix("\$FnR$")) || (b.name.startsWith("\$FnR$") && a.name == "\$Fn$" + b.name.removePrefix("\$FnR$")) ||
         (a.name.startsWith("\$FnRS$") && b.name == "\$FnS$" + a.name.removePrefix("\$FnRS$")) || (b.name.startsWith("\$FnRS$") && a.name == "\$FnS$" + b.name.removePrefix("\$FnRS$")))

    /** The number of context parameters of a `context(C) R.(P) -> T` type [t] (Parser's CtxRecvFnTypes), else 0. */
    internal fun recvCtxCount(t: Ty): Int {
        val s = fnSig(t) ?: return 0
        return CtxRecvFnTypes.all.firstOrNull { (args, _) -> args.size == s.params.size + 1 && args.withIndex().all { (i, a) ->
            val want = if (i < s.params.size) s.params[i] else s.ret
            (try { resolve(a) } catch (x: CompileError) { null }).let { r -> r == want || (r == Ty.UnitV && want == Ty.Unit) } } }?.second ?: 0
    }

    internal fun invokeFn(f: Val, e: CallE): Val {
        val ii = ifaces.getValue((f.t as Ty.Iface).name)
        // `context(C) R.() -> T` invoked without its context arguments: they come from the implicit values in scope.
        val sig = fnSig(f.t)
        val k = recvCtxCount(f.t)
        val e2 = if (sig != null && k > 0 && e.args.none { it is NamedE } && allArgs(e).size == sig.params.size - k)
            CallE(e.callee, e.typeArgs, sig.params.take(k).map { ctxArg(it) } + e.args, e.lambda, line = e.line) else e
        val v = callIface(f, ii, "invoke", e2)
        releaseIfOwned(f)
        return v
    }

    /**
     * Lambda literal -> closure object: a synthesized class `$Lam<id>$<types>` whose fields are the captured locals
     * (by value; captured `var`s were boxed into `$Ref` cells by the frontend) and, inside a class, `$outer` (`this`),
     * implementing the function-type interface with an `invoke` method holding the body. Captures are retained into
     * the closure and released with it, so Perceus RC and the cycle collector treat closures like any object.
     */
    /**
     * Callable reference `::f`, `::C` (constructor), `C::m` / `C::p` (unbound: receiver is the first parameter) and
     * `x::m` (bound: receiver evaluated once): lowered to an equivalent lambda with typed parameters.
     */

    /** Temporaries holding callable references; the names restart with every function (`tmpN`), and so does the set. */
    internal val refVals = HashSet<String>()

    internal fun genRef(node: UnE, recv: E?, n: String): Val = genRef0(node, recv, n).also { refVals.add(it.v) }

    /** An anonymous `fun R.(A) -> X` (a reference `R::$afN`) has the receiver function type: the closure implements both twins. */
    internal fun asRecvFn(v: Val): Val = fnSig(v.t)?.takeIf { !isRecvFn(v.t) && it.params.isNotEmpty() }?.let { s -> Val(v.v, fnTy(s.params, s.ret, receiver = true), v.owned) } ?: v

    /** The expected function type of the callable reference being generated ([argFor]): it types a reference to a generic member. */
    internal var refExpected: FunSig? = null

    internal fun genRef0(node: UnE, recv: E?, n: String): Val {
        val exp = refExpected; refExpected = null
        /** Parameter types of a generic member [name] taken from the expected type ([bound]: the receiver is not a parameter). */
        fun expParams(name: String, bound: Boolean): List<TypeRef> =
            exp?.params?.let { if (bound) it else it.drop(1) }?.map { tyRef(it) } ?: fail("reference to generic method $name is not supported")
        // The synthesized lambda is cached per reference node so repeated (dry-run) generation reuses one closure class.
        var builtinGet = false
        fun setLam(params: List<TypeRef>, target: (List<E>) -> E): Val {
            val le = RefLambdas.setters.getOrPut(node to params.toString()) {
                val names = params.indices.map { "rp\$$it" }
                val xs = names.map { NameE(it, line = line) }
                LambdaE(Block(listOf(AssignS(target(xs.dropLast(1)), "=", xs.last(), line = line)), names, params), line = line)
            }
            return genExpr(le)
        }
        fun lam(params: List<TypeRef>, ret: Ty? = null, body: (List<E>) -> E): Val {
            if (params.size > 22) fail("references with more than 22 parameters are not supported")
            // `xs.forEach(set::add)`: the result is dropped where the function type returns Unit.
            val drops = exp?.ret == Ty.Unit
            val le = RefLambdas.map.getOrPut(node to params.toString()) {
                val names = params.indices.map { "rp\$$it" }
                val call = body(names.map { NameE(it, line = line) })
                LambdaE(Block(listOf(ExprS(call, line = line)), names, params), line = line)
            }
            return if (drops) genLambda(le, null, Ty.Unit) else if (ret != null) genLambda(le, null, ret) else genExpr(le)
        }
        fun callOn(r: E, name: String, args: List<E>, isProp: Boolean): E =
            if (name == "get" && args.size == 1 && builtinGet) IndexE(r, args[0], line = line)
            else if (isProp) MemberE(r, name, false, line = line)
            else CallE(MemberE(r, name, false, line = line), emptyList(), args, null, line = line)
        /** The overload of method [name] of [t] with the expected parameter types. */
        fun overload(t: Ty, name: String, bound: Boolean): String {
            if (name !in compilationContext.methodOverloads || !hasMethod(t, name)) return name
            val want = exp?.params?.let { if (bound) it else it.drop(1) } ?: fail("cannot choose an overload of ::$name without an expected function type")
            val all = when (t) { is Ty.Cls -> classes.getValue(t.name).methods.values; is Ty.Iface -> ifaceDecls.getValue(t.name).methods; else -> emptyList() }
            return all.filter { f -> f.sourceName == name && f.typeParams.isEmpty() && f.params.size == want.size && f.params.withIndex().all { (i, q) -> resolveOrNull(q.type) == want[i] } }
                .singleOrNull()?.name ?: fail("cannot choose an overload of ::$name")
        }
        fun memberParams0(t: Ty, name: String, bound: Boolean): Pair<List<TypeRef>, Boolean>? = when (t) {
            is Ty.Cls -> classes.getValue(t.name).let { ci ->
                ci.methods[name]?.let { m -> (if (m.typeParams.isNotEmpty()) expParams(name, bound) else m.params.map { it.type }) to false }
                    ?: if (ci.index(name) >= 0 || "\$prop\$$name" in ci.methods) emptyList<TypeRef>() to true else null
            }
            is Ty.Iface -> ifaceDecls[t.name]?.methods?.firstOrNull { it.name == name }?.let { m -> m.params.map { it.type } to false }
                ?: ifaceDecls[t.name]?.methods?.firstOrNull { it.name == "\$prop\$$name" }?.let { emptyList<TypeRef>() to true }
            else -> null
        }
        /** A member that only the compiler knows (`String::toInt`), if calling it like that works. */
        fun knownCall(t: Ty, name: String, bound: Boolean): Pair<List<TypeRef>, Boolean>? {
            val ps = exp?.params?.let { if (bound) it else it.drop(1) }.orEmpty()
            val values = (listOf(t) + ps).mapIndexed { i, x -> "ref\$$i" to x }
            val r = NameE(values[0].first, line = line)
            if (probeWith(values, CallE(MemberE(r, name, false, line = line), emptyList(), values.drop(1).map { NameE(it.first, line = line) }, null, line = line)) != null) return ps.map { tyRef(it) } to false
            return if (ps.isEmpty() && probeWith(values, MemberE(r, name, false, line = line)) != null) emptyList<TypeRef>() to true else null
        }
        fun memberParams(t: Ty, name: String, bound: Boolean): Pair<List<TypeRef>, Boolean>? = memberParams0(t, name, bound)
            // An extension `operator fun Double.times(v: V)` does not hide the member that takes a number.
            ?: exp?.params?.let { if (bound) it else it.drop(1) }?.let { want -> builtinMember(t, name)?.takeIf { (ps, _) -> ps.map { resolve(it) } == want && ps.isNotEmpty() }?.also { if (name == "get") builtinGet = true } }
            ?: extFuns[name]?.filter { it.params.isNotEmpty() && extMatches(t, it.params[0].type, it.typeParams) }?.takeIf { it.isNotEmpty() }?.let { fs ->
                fun mentions(r: TypeRef, tps: List<String>): Boolean = r.name in tps || r.args.any { mentions(it, tps) }
                // Kotlin picks between an extension function and an extension property of the same name by scope (a
                // local `fun R.foo` is not visible above its declaration); local functions are lifted here, so the
                // choice cannot be made and taking the function would silently call the wrong one.
                if (extFuns["\$prop\$$name"]?.any { it.params.size == 1 && extMatches(t, it.params[0].type, it.typeParams) } == true)
                    fail("reference to $name, both an extension function and an extension property, is not supported")
                // `Short` and `Int` are one type here, so a call could not tell `Short.f` from `Int.f`.
                if (fs.size > 1 && fs.all { it.typeParams.isEmpty() } && fs.distinctBy { resolveOrNull(it.params[0].type) }.size < fs.size)
                    fail("reference to overloaded extension $name is not supported")
                // `f` of an interface and of its super-interface with the same parameters: the call in the lambda picks one.
                val f = fs.first().takeIf { f -> fs.all { g -> g.typeParams.isEmpty() && g.params.drop(1).map { "${it.type}" } == f.params.drop(1).map { "${it.type}" } } } ?: fs.singleOrNull()
                    ?: fail("reference to overloaded extension $name is not supported")
                // A generic extension whose type parameters occur only in the receiver: the lambda's call `recv.f(..)`
                // infers them from the receiver (`List<T>.first()`); others take them from the expected type.
                (if (f.params.drop(1).none { mentions(it.type, f.typeParams) }) f.params.drop(1).map { it.type }
                else if (exp != null) expParams(name, bound) else fail("reference to overloaded or generic extension $name is not supported")) to false }
            // A generic extension property needs no instantiation here: the reference's getter call resolves it.
            ?: extFuns["\$prop\$$name"]?.firstOrNull { it.params.size == 1 && extMatches(t, it.params[0].type, it.typeParams) }?.let { emptyList<TypeRef>() to true }
            ?: builtinMember(t, name)?.also { if (name == "get") builtinGet = true }
            ?: (if (name == "equals" && exp == null && (t is Ty.Cls || t is Ty.Iface)) { if ("Any" !in ifaces) throw NeedAny(); listOf(TypeRef("Any", emptyList(), true)) to false } else null)
            ?: knownCall(t, name, bound)
        if (recv == null) {
            // A generic or built-in function, or one of several overloads: the expected parameters tell which one is meant.
            fun expected(): Val? {
                val values = exp?.params?.mapIndexed { i, t -> "ref\$$i" to t } ?: return null
                fun call(xs: List<E>) = CallE(NameE(n, line = line), emptyList(), xs, null, line = line)
                val c = call(values.map { NameE(it.first, line = line) })
                // Nothing but the expected result tells the type of `::mutableListOf`.
                val ret = exp.ret.takeIf { it != Ty.Nothing && it != Ty.Unit && probeWith(values, c) == null }
                if ((if (ret == null) probeWith(values, c) else withExpected(c, ret) { probeWith(values, c) }) == null) return null
                return lam(values.map { tyRef(it.second) }, ret, ::call)
            }
            funDecls[n]?.let { f ->
                if (f.typeParams.isNotEmpty()) return expected() ?: fail("reference to generic function $n is not supported")
                // A callable reference retains the declared Nothing result even though a
                // standalone lambda whose body never completes normally defaults to Unit.
                val result = sigs[n]?.ret?.takeIf { it == Ty.Nothing }
                return lam(f.params.map { it.type }, result) { xs -> CallE(NameE(n, line = line), emptyList(), xs, null, line = line) }
            }
            classDecls[n]?.takeIf { it.typeParams.isEmpty() && it.enumEntries == null }?.let { c ->
                return lam(c.ctorParams.map { it.type }) { xs -> CallE(NameE(n, line = line), emptyList(), xs, null, line = line) }
            }
            owner?.let { o -> if (hasMethod(Ty.Cls(o.name), n) || o.index(n) >= 0) { refExpected = exp; return genRef(node, NameE("this", line = line), n) } }
            // Top-level property `::x`: a getter function value.
            // A local function that captures locals is a local holding a lambda: `::f` is that value.
            // (A top-level property of function type is not one: `::f.get()` reads the property.)
            lookup(n)?.takeIf { it !== globalVars[n] }?.let { l -> if (fnSig(l.t) != null) return genExpr(NameE(n, line = line)) }
            if (n in globalVars || prog.globals.any { it.name == n } || "\$get\$$n" in sigs) {
                val g = lam(emptyList()) { NameE(n, line = line) }
                val isVar = prog.globals.firstOrNull { it.name == n }?.isVar == true || "\$set\$$n" in sigs
                val st = if (isVar) setLam(listOf(tyRef(fnSig(g.t)!!.ret))) { NameE(n, line = line) } else null
                return propRef(g, st, n)
            }
            return expected() ?: fail("unsupported callable reference ::$n")
        }
        // An anonymous `fun R.(...)` that captures locals is a local holding a lambda (receiver first): `R::$afN` is that value.
        if (recv is NameE && n.startsWith("\$af")) lookup(n)?.let { l -> if (fnSig(l.t) != null) return asRecvFn(genExpr(NameE(n, line = line))) }
        // Unbound reference through a type name.
        val recvTa = (recv as? NameE)?.let { RefTypeArgs.map[it] }.orEmpty()
        val typeName = (recv as? NameE)?.n?.takeIf { lookup(it) == null && "\$get\$$it" !in sigs && (it in classes || it in ifaces || it in BUILTIN_REF_TYPES || recvTa.isNotEmpty()) && !(it == "this") }
        if (typeName != null) {
            // `R::$afN` of `context(c: C) fun R.()`: the context values come first, as in `context(C) R.() -> T`,
            // and are passed by name so the call does not look them up in scope.
            if (n.startsWith("\$af")) extFuns[n]?.singleOrNull()?.takeIf { f -> f.params.any { it.ctx } }?.let { f ->
                val (ctx, rest) = f.params.drop(1).partition { it.ctx }
                val g = lam(ctx.map { it.type } + f.params[0].type + rest.map { it.type }) { xs ->
                    val args = (ctx + rest).zip(xs.take(ctx.size) + xs.drop(ctx.size + 1)) { p, x -> NamedE(p.name, x, line = line) }
                    CallE(MemberE(xs[ctx.size], n, false, line = line), emptyList(), args, null, line = line)
                }
                // Its inferred type is `context(C) R.() -> T`, so calls through it fill the context from scope.
                fnSig(g.t)!!.let { sg -> CtxRecvFnTypes.add(TypeRef("\$Fn", (sg.params + sg.ret).map { tyRef(it) }, false), ctx.size) }
                return g
            }
            val tr = TypeRef(typeName, recvTa, false)
            val t = resolve(tr)
            val m = overload(t, n, false)
            val (ps, isProp) = memberParams(t, m, false)
                // `C::f` of a function of the companion object.
                ?: prog.companions[typeName]?.takeIf { n in it.second }?.let { refExpected = exp; return genRef(node, NameE(it.first, line = line), n) }
                ?: fail("unknown member $typeName::$n")
            val g = lam(listOf(tr) + ps) { xs -> callOn(xs[0], m, xs.drop(1), isProp) }
            if (!isProp) return if (n.startsWith("\$af")) asRecvFn(g) else g
            val st = if (fieldIsVar(t, n)) setLam(listOf(tr, tyRef(fnSig(g.t)!!.ret))) { xs -> MemberE(xs[0], n, false, line = line) } else null
            return propRef(g, st, n)
        }
        // Bound reference: the receiver is evaluated once and captured.
        val r = genExpr(recv)
        val m = overload(r.t, n, true)
        val (ps, isProp) = memberParams(r.t, m, true) ?: fail("unsupported callable reference ${r.t}::$n")
        scopes.add(Scope())
        val l = declare("\$refRecv", r.t, false, r.owned && r.t.isRef)
        emit("store ${r.t.llvm} ${r.v}, ptr ${l.slot}")
        val g0 = lam(ps) { xs -> callOn(NameE("\$refRecv", line = line), m, xs, isProp) }
        val res = consume(if (!isProp) g0 else propRef(g0,
            if (fieldIsVar(r.t, n)) setLam(listOf(tyRef(fnSig(g0.t)!!.ret))) { MemberE(NameE("\$refRecv", line = line), n, false, line = line) } else null, n))
        releaseScope(scopes.last()); scopes.removeAt(scopes.size - 1)
        return res
    }

    /** Whether property [n] of class type [t] is a `var` (its reference gets a `set`). */
    internal fun fieldIsVar(t: Ty, n: String): Boolean = t is Ty.Cls && (classDecls[t.name]?.fields?.any { it.name == n && it.isVar } == true)

    /**
     * Property reference value: a `$PRef` object wrapping the getter (and for `var`s the setter) function values. It
     * implements the getter's function type, so it is passed and called like a function; `name`, `get` and `set` are members.
     */
    internal fun propRef(getter: Val, setter: Val?, pname: String): Val {
        val ft = getter.t as Ty.Iface
        val gs = fnSig(ft)!!
        val cname = mangle("\$PRef", listOf(tyRef(ft)) + listOfNotNull(setter?.let { tyRef(it.t) }))
        if (compilingLibrary) compilationContext.libClasses.add(cname)
        if (cname !in classes) {
            fun fwd(m: String, field: String, ps: List<Ty>, ret: Ty): FunD {
                val names = ps.indices.map { "p$it" }
                val call = CallE(MemberE(MemberE(NameE("this", line = line), field, false, line = line), "invoke", false, line = line),
                    emptyList(), names.map { NameE(it, line = line) }, null, line = line)
                return FunD(m, names.mapIndexed { i, x -> Param(x, tyRef(ps[i])) }, tyRef(ret), null, call, line)
            }
            val methods = listOfNotNull(fwd("invoke", "\$g", gs.params, gs.ret), fwd("get", "\$g", gs.params, gs.ret),
                setter?.let { fwd("set", "\$s", fnSig(it.t)!!.params, Ty.Unit) })
            val fields = listOfNotNull(FieldD("\$g", tyRef(ft), false), setter?.let { FieldD("\$s", tyRef(it.t), false) }, FieldD("name", tyRef(Ty.Str), false))
            throw NeedClass(ClassD(cname, fields, listOf(ft.name) + listOfNotNull(twinFn(gs.params, gs.ret, ft.name.startsWith("\$FnR"))?.name), methods, line))
        }
        scopes.add(Scope())
        val gl = declare("\$prg", ft, false, getter.owned)
        emit("store ptr ${getter.v}, ptr ${gl.slot}")
        val args = arrayListOf<E>(NameE("\$prg"))
        if (setter != null) { val sl = declare("\$prs", setter.t, false, setter.owned); emit("store ptr ${setter.v}, ptr ${sl.slot}"); args.add(NameE("\$prs")) }
        args.add(strL(pname))
        args.forEach { it.line = line }
        val v = consume(genNamedCall(cname, CallE(NameE(cname), emptyList(), args, null, line = line)))
        releaseScope(scopes.last()); scopes.removeAt(scopes.size - 1)
        return v
    }

    internal val BUILTIN_REF_TYPES = setOf("String", "Int", "Long", "Double", "Boolean", "Char", "StringBuilder")

    /** Members of built-in types usable in callable references (`String::length`, `"s"::get`, `Int::toString`): parameters and whether it is a property. */
    internal fun builtinMember(t: Ty, name: String): Pair<List<TypeRef>, Boolean>? {
        val self = { tyRef(t) }
        val int = { tyRef(Ty.I32) }
        val str = { tyRef(Ty.Str) }
        return when (t) {
            Ty.Str -> when (name) {
                "length" -> emptyList<TypeRef>() to true
                "get" -> listOf(int()) to false
                "toString" -> emptyList<TypeRef>() to false
                "plus", "compareTo" -> listOf(str()) to false
                else -> null
            }
            Ty.SB -> when (name) { "length" -> emptyList<TypeRef>() to true; "toString" -> emptyList<TypeRef>() to false; "get" -> listOf(int()) to false; else -> null }
            Ty.I32, Ty.I64, Ty.F64, Ty.Char, Ty.I1 -> when (name) {
                "toString", "inc", "dec" -> emptyList<TypeRef>() to false
                "plus", "minus", "times", "div", "rem", "compareTo", "and", "or" -> listOf(self()) to false
                else -> null
            }
            is Ty.ListTy, is Ty.Arr -> when (name) { "size" -> emptyList<TypeRef>() to true; "get" -> listOf(int()) to false; else -> null }
            else -> null
        }
    }

    /**
     * The body [b] of a lambda with a receiver of type [t]. An enclosing lambda took `this`, and the names that it does not
     * know, for the object or receiver around it: here they are this lambda's receiver and its members.
     */
    private fun ownReceiver(b: Block, t: Ty): Block {
        val own = (t as? Ty.Cls)?.let { classes[it.name] }
        fun taken(x: E) = x.outerThis || x is MemberE && x.implicit && own?.has(x.n) == true
        var any = false
        Subst(emptyMap(), rw = { x -> if (taken(x)) any = true; null }).block(b)
        return if (!any) b else compilationContext.ownReceiverNames.getOrPut(b to own?.name.orEmpty()) {
            Subst(emptyMap(), rw = { x -> if (taken(x)) NameE(if (x.outerThis) "this" else (x as MemberE).n, line = x.line) else null }).block(b)
        }
    }

    internal fun genLambda(e: LambdaE, ps: List<Ty>?, ret: Ty?, receiver: Boolean = false, asRecvFn: Boolean = false, susp: Boolean = false): Val {
        val b0 = e.body
        requireLocalReturns(b0)
        val declared = b0.params
        // The parser's unbound inner-constructor reference (`Outer::Inner`) names its receiver `rp$o`: it is a plain
        // lambda with the receiver first, which is what a receiver function type's value is at run time.
        if (receiver && ps != null && declared.size == ps.size && declared.firstOrNull() == "rp\$o")
            return genLambda(e, ps, ret, false, asRecvFn = true, susp = susp)
        if (receiver) {
            // Lambda with receiver: the first parameter is `this` (implicit receiver of unqualified calls).
            if (ps == null || ps.isEmpty()) fail("lambda with receiver needs a known receiver type")
            val rest = ps.drop(1)
            val names = if (declared.isEmpty()) (if (rest.size == 1) listOf("it") else if (rest.isEmpty()) emptyList() else fail("lambda needs ${rest.size} parameters")) else declared
            if (names.size != rest.size) fail("lambda expects ${rest.size} parameters, has ${names.size}")
            // Declared parameter types (`{ x: Int -> }`) must agree with the function type.
            b0.paramTypes.forEachIndexed { i, pt -> if (pt != null && resolve(pt) != rest[i]) fail("lambda parameter '${names[i]}' is declared ${resolve(pt)}, expected ${rest[i]}") }
            val b = ownReceiver(b0, ps[0])
            if (b !== b0) return genLambda(LambdaE(b, line = e.line), ps, ret, true, asRecvFn, susp)
            val b1 = RecvLambdas.map.getOrPut(b0) { Block(b0.stmts, listOf("this") + names.mapIndexed { i, n -> if (n == "_") "\$_$i" else n }, emptyList()) }
            return genLambda(LambdaE(b1, line = e.line), ps, ret, false, asRecvFn = true, susp = susp)
        }
        val ptys0: List<Ty> = if (declared.isEmpty()) {
            ps ?: emptyList()
        } else declared.mapIndexed { i, n -> b0.paramTypes.getOrNull(i)?.let { resolve(it) } ?: ps?.getOrNull(i) ?: fail("cannot infer the type of lambda parameter '$n'") }
        // `context(C) R.(P) -> T` (Parser's CtxRecvFnTypes): context values, then `this`, then the declared parameters.
        val recvAt = if (ps == null || receiver || asRecvFn) -1 else CtxRecvFnTypes.all.firstOrNull { (args, k) ->
            args.size == ps.size + 1 && declared.size <= ps.size - k - 1 && args.withIndex().all { (i, a) ->
                val want = if (i < ps.size) ps[i] else ret
                want == null || (try { resolve(a) } catch (x: CompileError) { null }).let { r -> r == want || (r == Ty.UnitV && want == Ty.Unit) || (r == Ty.Unit && want == Ty.UnitV) }
            } }?.second ?: -1
        val ptys = if (recvAt >= 0) ps!! else ptys0
        if (recvAt < 0 && ps != null && ps.size != ptys.size) fail("lambda expects ${ps.size} parameters, has ${ptys.size}")
        // Several implicit parameters only come from context function types (`context(A, B) () -> R`).
        val pnames = if (recvAt >= 0) {
            val rest = ps!!.size - recvAt - 1
            val dn = if (declared.isEmpty()) (if (rest == 1) listOf("it") else if (rest == 0) emptyList() else fail("lambda needs $rest parameters")) else declared.mapIndexed { i, n -> if (n == "_") "\$_$i" else n }
            if (dn.size != rest) fail("lambda expects $rest parameters, has ${dn.size}")
            (0 until recvAt).map { "\$ctxp$it" } + "this" + dn
        } else if (declared.isEmpty()) (if (ptys.size == 1) listOf("it") else ptys.indices.map { "\$ctxp$it" }) else declared.mapIndexed { i, n -> if (n == "_") "\$_$i" else n }
        // The body's type, found by a dry run in the current context; the run's IR is rolled back.
        fun dryRun(): Ty {
            val sb = body.length; val sa = allocas.length; val sc = cur; val st = term; val moves = Moves()
            val sco = inCoroutine; inCoroutine = susp
            val spl = probedLambda; probedLambda = b0
            val around = inDryRun; inDryRun = true
            scopes.add(Scope())
            pnames.forEachIndexed { i, n -> val l = declare(n, ptys[i], false, false); if ((declared.isEmpty() && !asRecvFn && recvAt < 0) || i < recvAt) scopes.last().vars["\$ctx\$p${tmpN++}"] = l }
            return try { genBlockBody(b0, true).t } finally {
                inDryRun = around
                scopes.removeAt(scopes.size - 1); inCoroutine = sco; probedLambda = spl
                body.setLength(sb); allocas.setLength(sa); cur = sc; term = st; moves.restore()
            }
        }
        val usedAround = usedReceivers; val used = HashSet<Any>()
        usedReceivers = used
        val rt = try { ret ?: dryRun().let { if (it == Ty.Nothing) Ty.Unit else it } } finally { usedReceivers = usedAround }
        val free = LinkedHashSet<String>()
        val named = HashSet<String>()  // without the `f` of `x.f()`
        for (s in b0.stmts) for (u in Uses.ofStmt(s)) { free.add(u.node.n); if (!u.recvCall) named.add(u.node.n) }
        // `x.f()` uses a member `f` of [c] only if that holds a function with a receiver: with a method of that name the
        // lambda would keep the object for nothing (a cycle when the object holds the lambda).
        fun uses(c: ClassInfo, n: String): Boolean = if (n in named) c.has(n) else "\$prop\$$n" in c.methods || c.index(n).let { it >= 0 && isRecvFn(c.fields[it].second) }
        // `x.f()` with `f` a local value of a receiver function type (`A.() -> Unit`): uses `f`.
        Subst(emptyMap(), rw = { y -> if (y is CallE && y.callee is MemberE && scopes.any { sc -> sc.vars[y.callee.n]?.let { isRecvFn(it.t) } == true }) free.add(y.callee.n); null }).block(b0)
        val caps = ArrayList<Pair<String, Ty>>()
        var outer = false
        val o = owner
        // Inside a receiver lambda, unqualified members of its receiver (`this` parameter) are captured through `$recv`.
        val recvL = scopes.reversed().firstNotNullOfOrNull { it.vars["this"] }
        val rc = (recvL?.t as? Ty.Cls)?.let { classes[it.name] }
        val recvNames = HashSet<String>()
        // A receiver lambda's own receiver wins over the enclosing one.
        val ownRc = if ("this" in pnames) (ptys.getOrNull(pnames.indexOf("this")) as? Ty.Cls)?.let { classes[it.name] } else null
        if (rc != null && rc !== o) for (n in free) {
            if (n in pnames || n == "this" || scopes.any { n in it.vars }) continue
            if ("this" in pnames && (ownRc == null || ownRc.index(n) >= 0 || n in ownRc.methods || "\$prop\$$n" in ownRc.methods)) continue
            if (uses(rc, n)) recvNames.add(n)
        }
        for (n in free) {
            if (n in pnames || n in recvNames) continue
            val l = scopes.reversed().firstNotNullOfOrNull { it.vars[n] }
            if (l != null) {
                if (l.t == Ty.Args || l.t == Ty.Pinned) fail("cannot capture '$n' in a lambda")
                if (l.isVar && n in compilationContext.unboxedVars) compilationContext.missingBoxes.add(n)
                caps.add(n to l.t); continue
            }
            if (ownRc?.has(n) == true) continue
            if (o != null && (n == "this" || n == "\$self" || uses(o, n))) outer = true
        }
        if (o != null && !outer) outer = callsMemberExt(o, b0)
        // Names that are neither declared nor members may be the standard library's for a receiver around the lambda
        // (`fun String.f() = { uppercase() }`): which ones, a dry run tells.
        if (ret != null && (recvL != null || o != null)) {
            val bound = boundNames(b0)
            val receivers = recvL != null || around(o!!).isNotEmpty()
            fun mayNeedReceiver(n: String): Boolean {
                if (n in bound || n in pnames || n in recvNames || isDeclared(n) || ownRc?.has(n) == true) return false
                // A function with receiver called without one gets the implicit one.
                val value = lookup(n)?.t ?: o?.fields?.firstOrNull { it.first == n }?.second
                return if (value != null) isRecvFn(value) else o?.has(n) != true && (receivers || n in extFuns)
            }
            if (named.any(::mayNeedReceiver)) {
                usedReceivers = used
                try { probe { dryRun() } } finally { usedReceivers = usedAround }
            }
        }
        usedAround?.addAll(used)
        val usesRecv = recvL != null && recvL in used
        if (usesRecv && "this" !in pnames && caps.none { it.first == "this" }) caps.add("this" to recvL.t)
        if (OUTER in used) outer = true
        val capNames = caps.map { it.first }.toSet()
        val lamBody0 = if (!outer) b0 else b0.rewritten ?: run {
            val oc = o!!
            // A receiver lambda's own `this` and its receiver's members are not the enclosing object's.
            ScopedNames { x ->
                when {
                    x is NameE && ownRc?.has(x.n) == true -> null
                    x is NameE && ((x.n == "this" && "this" !in pnames && "this" !in capNames) || x.n == "\$self") -> NameE("\$outer")
                    x is NameE && x.n !in pnames && x.n !in capNames && (oc.index(x.n) >= 0 || "\$prop\$${x.n}" in oc.methods) -> MemberE(NameE("\$outer"), x.n, false, implicit = true)
                    x is NameE && x.n !in pnames && x.n !in capNames && x.n in oc.methods -> MemberE(NameE("\$outer"), x.n, false, implicit = true)
                    else -> null
                }?.also { it.line = x.line; it.outerThis = x.outerThis || x is NameE && x.n == "this" }
            }.block(b0)
        }.also { b0.rewritten = it }
        if (outer) caps.add("\$outer" to Ty.Cls(o!!.name))
        val lamBody = if (recvNames.isEmpty()) lamBody0 else RecvCaps.map.getOrPut(lamBody0) {
            ScopedNames { x -> if (x is NameE && x.n in recvNames) MemberE(NameE("\$recv"), x.n, false, implicit = true, line = x.line) else null }.block(lamBody0)
        }
        if (recvNames.isNotEmpty() || usesRecv && "this" in pnames || rc != null && rc !== o && callsMemberExt(rc, b0)) caps.add("\$recv" to recvL!!.t)
        // `this` of an enclosing extension / receiver lambda used in a plain lambda: captured as `$thisCap`
        // (inside the lambda's own code `this` is the closure object).
        val ti = if ("this" in pnames) -1 else caps.indexOfFirst { it.first == "this" }
        val lamBodyT = if (ti < 0) lamBody else {
            caps[ti] = "\$thisCap" to caps[ti].second
            ThisCaps.map.getOrPut(lamBody) { Subst(emptyMap(), { x -> if (x is NameE && x.n == "this") NameE("\$thisCap", line = x.line).also { it.outerThis = true } else null }).block(lamBody) }
        }
        val fnT = fnTy(ptys, rt, asRecvFn, susp)
        // Its class would differ from the one made when the lambda around it is a class: with a class for every
        // combination, their number would double with each level of nesting.
        if (inDryRun) return Val("null", fnT, false)
        // Inside a generic function instance, a body naming its type parameters (`it as T`) is compiled as its own
        // class with them substituted (the class is generated outside the instance's type bindings).
        val usedTps = if (tenv.isEmpty()) emptyList() else typeNamesIn(lamBodyT).filter { it in tenv }.distinct().sorted()
        val body1 = if (usedTps.isEmpty()) lamBodyT else Subst(usedTps.associateWith { tyRef(tenv.getValue(it)) }).block(lamBodyT)
        // A captured `Int?` stays nullable in its field ([tyRef] drops nullability, which would unbox a captured null).
        fun capRef(t: Ty) = if (t is Ty.NBox) tyRef(t.inner).let { TypeRef(it.name, it.args, true) } else tyRef(t)
        val name = mangle((if (susp) "\$LamS" else "\$Lam") + LamIds.id(b0), caps.map { capRef(it.second) } + (ptys + rt + usedTps.map { tenv.getValue(it) }).map { tyRef(it) })
        if (compilingLibrary) compilationContext.libClasses.add(name)
        compilationContext.lambdaBlocks[name] = b0
        if (name !in classes) {
            // Implicit parameters are also context values (a lambda of a `context(A) () -> R` type).
            val m = FunD("invoke", pnames.mapIndexed { i, n -> Param(n, tyRef(ptys[i]), ctx = declared.isEmpty() && !asRecvFn) }, tyRef(rt), null,
                WhenE(null, listOf(WhenBranch(null, body1)), line = line), line)
            val cd = ClassD(name, caps.map { (n, t) -> FieldD(n, capRef(t), false) }, listOf(fnT.name) + listOfNotNull(twinFn(ptys, rt, asRecvFn, susp)?.name), listOf(m), line)
            // Recorded, and a placeholder of the lambda's type goes on (this pass's output is discarded, see generate).
            touchedMissing = true
            if (!degraded) missing.getOrPut(name) { NeedClass(cd) }
            return Val("null", fnT, false)
        }
        if (caps.isEmpty() && statelessClosure(classes.getValue(name)))
            return Val(emitT("load ptr, ptr @closure.$name"), fnT)
        val v = genNamedCall(name, CallE(NameE(name), emptyList(), caps.map { (n, _) -> NameE(if (n == "\$outer") "\$self" else if (n == "\$recv" || n == "\$thisCap") "this" else n, line = line) }, null))
        return Val(v.v, fnT, v.owned)
    }

    /** Names used as types anywhere in [b] (declarations, casts, type arguments). */
    internal fun typeNamesIn(b: Block): Set<String> {
        val out = HashSet<String>()
        val probe = object : AbstractMap<String, TypeRef>() {
            override val entries: Set<Map.Entry<String, TypeRef>> get() = emptySet()
            override fun get(key: String): TypeRef? { out.add(key); return null }
        }
        Subst(probe).block(b)
        return out
    }

    internal fun finishCall(call: String, ret: Ty, args: List<Val>, recv: Val? = null, susp: Boolean = false): Val {
        val res = if (susp) awaitCall(call, ret)
            else if (ret == Ty.Unit || ret == Ty.Nothing) { emit(call); Val("", Ty.Unit) } else Val(emitT(call), ret, ret.isRef)
        args.forEach { releaseIfOwned(it) }
        afterCall(listOfNotNull(recv))
        return if (ret == Ty.Nothing) neverReturns() else res
    }

    /** After a call to a function returning `Nothing`: the rest of the block is unreachable. */
    internal fun neverReturns(): Val {
        if (!term) { emit("unreachable"); term = true }
        return Val("undef", Ty.Nothing)
    }

    /**
     * Suspend call on the dotnet target. Each arm is the same initial-call-plus-resume loop as [awaitCall]:
     * the callee returns a heap frame, and this coroutine suspends whenever the callee does. This is not a
     * CLR task. An empty table is discarded with the rest of that pass, matching [clrDispatch].
     */
    internal fun clrSuspendDispatch(recv: Val, sig: FunSig, args: List<Val>, targets: List<Pair<Long, String>>): Val {
        if (targets.isEmpty()) {
            emit("call void @rt_panic(ptr ${cstr(ClrObj.PANIC_DISPATCH)})")
            emit("unreachable"); term = true
            startBlock(label("disp.none"))
            val defined = if (sig.ret == Ty.Unit || sig.ret == Ty.Nothing) Val("", Ty.Unit) else Val("undef", sig.ret, sig.ret.isRef)
            args.forEach { releaseIfOwned(it) }
            afterCall(listOf(recv))
            return if (sig.ret == Ty.Nothing) neverReturns() else defined
        }
        val id = emitT("load i64, ptr ${emitT("getelementptr i8, ptr ${recv.v}, i64 ${ClrObj.OFF_ID}")}")
        val join = label("disp.end")
        val incoming = ArrayList<Pair<String, String>>()
        for ((cid, callee) in targets) {
            val yes = label("disp.hit"); val no = label("disp.miss")
            condBr(emitT("icmp eq i64 $id, $cid"), yes, no)
            startBlock(yes)
            val call = "call ${sig.ret.llvm} @$callee(ptr ${recv.v}${args.joinToString("") { ", ${it.t.llvm} ${it.v}" }})"
            val v = awaitCall(call, sig.ret)
            val from = cur
            if (sig.ret != Ty.Unit && sig.ret != Ty.Nothing && !term) incoming.add(v.v to from)
            if (!term) br(join)
            startBlock(no)
        }
        emit("call void @rt_panic(ptr ${cstr(ClrObj.PANIC_DISPATCH)})")
        emit("unreachable"); term = true
        startBlock(join)
        val defined = when {
            sig.ret == Ty.Unit || sig.ret == Ty.Nothing -> Val("", Ty.Unit)
            incoming.isEmpty() -> Val("undef", sig.ret, sig.ret.isRef)
            else -> Val(emitT("phi ${sig.ret.llvm} " + incoming.joinToString(", ") { "[ ${it.first}, %${it.second} ]" }), sig.ret, sig.ret.isRef)
        }
        args.forEach { releaseIfOwned(it) }
        afterCall(listOf(recv))
        return if (sig.ret == Ty.Nothing) neverReturns() else defined
    }

    /**
     * Virtual or interface call on the dotnet target: compare the receiver's class id and call the
     * concrete method directly. An unknown id is a compiler bug and aborts through [ClrObj.PANIC_DISPATCH].
     * An empty table is not a compile error: a function type's closures, SAM wrappers and callable
     * references are discovered later in the same pass, and that pass is discarded. The finished
     * program panics if the call is reached and nothing implements it.
     */
    internal fun clrDispatch(recv: Val, sig: FunSig, n: String, args: List<Val>, targets: List<Pair<Long, String>>): Val {
        if (targets.isEmpty()) {
            emit("call void @rt_panic(ptr ${cstr(ClrObj.PANIC_DISPATCH)})")
            emit("unreachable"); term = true
            startBlock(label("disp.none"))
            val defined = if (sig.ret == Ty.Unit || sig.ret == Ty.Nothing) Val("", Ty.Unit) else Val("undef", sig.ret, sig.ret.isRef)
            args.forEach { releaseIfOwned(it) }
            afterCall(listOf(recv))
            return if (sig.ret == Ty.Nothing) neverReturns() else defined
        }
        val id = emitT("load i64, ptr ${emitT("getelementptr i8, ptr ${recv.v}, i64 ${ClrObj.OFF_ID}")}")
        val join = label("disp.end")
        val incoming = ArrayList<Pair<String, String>>()
        for ((cid, callee) in targets) {
            val yes = label("disp.hit"); val no = label("disp.miss")
            condBr(emitT("icmp eq i64 $id, $cid"), yes, no)
            startBlock(yes)
            val call = "call ${sig.ret.llvm} @$callee(ptr ${recv.v}${args.joinToString("") { ", ${it.t.llvm} ${it.v}" }})"
            if (sig.ret == Ty.Unit || sig.ret == Ty.Nothing) {
                emit(call)
                if (!term) br(join)
            } else {
                val v = emitT(call)
                val from = cur
                if (!term) { br(join); incoming.add(v to from) }
            }
            startBlock(no)
        }
        emit("call void @rt_panic(ptr ${cstr(ClrObj.PANIC_DISPATCH)})")
        emit("unreachable"); term = true
        startBlock(join)
        val defined = when {
            sig.ret == Ty.Unit || sig.ret == Ty.Nothing -> Val("", Ty.Unit)
            incoming.isEmpty() -> Val("undef", sig.ret)
            else -> Val(emitT("phi ${sig.ret.llvm} " + incoming.joinToString(", ") { "[ ${it.first}, %${it.second} ]" }), sig.ret, sig.ret.isRef)
        }
        args.forEach { releaseIfOwned(it) }
        afterCall(listOf(recv))
        return if (sig.ret == Ty.Nothing) neverReturns() else defined
    }

    /** Statically bound call of a class's own method. */
    internal fun callMethod(r: Val, ci: ClassInfo, n0: String, e00: CallE): Val {
        val n = methodName(Ty.Cls(ci.name), n0, e00)
        val ps = methodParams(ci, n)
        val e0 = withCtx(ps, e00) ?: e00
        if (ps != null && (e0.args.any { it is NamedE } || allArgs(e0).size < ps.size || ps.any { it.vararg })) {
            if (r.v == "%this") return callMethod0(r, ci, n, normalize(ps, e0, NameE("this", line = line), ci))
            // The receiver is visible to default arguments as `$callee` (a fixed name keeps [normalize]'s memo valid; not `$recv`,
            // which a lambda argument captures as the receiver of the lambda around the call).
            scopes.add(Scope())
            val l = declare("\$callee", r.t, false, false)
            emit("store ptr ${r.v}, ptr ${l.slot}")
            try { return callMethod0(r, ci, n, normalize(ps, e0, NameE("\$callee", line = line), ci)) } finally { scopes.removeAt(scopes.size - 1) }
        }
        return callMethod0(r, ci, n, e0)
    }

    internal fun callMethod0(r: Val, ci: ClassInfo, n: String, e: CallE): Val {
        ci.methods[n]?.takeIf { it.typeParams.isNotEmpty() }?.let { f ->
            if (overridable(ci, n)) return genGenericCall(f, e, recv = r, virtual = Ty.Cls(ci.name))
            val impl = ci.impl[n] ?: fail("abstract method ${ci.name}.$n() cannot be called")
            return genGenericCall(f, e, classes.getValue(impl), r)
        }
        val sig = methodSigs["${ci.name}.$n"] ?: fail("unknown method ${ci.name}.$n()")
        if (ci.name !in poly) ci.impl[n]?.let { impl -> classDecls[impl]?.methods?.firstOrNull { it.name == n }?.let { suspendingCopy(it, e) }?.let { return genGenericCall(it, e, classes.getValue(impl), r) } }
        return callMethod(r, ci, n, sig, methodArgs(sig, e, r))
    }

    /** Calls the method [n] of [ci] with evaluated arguments. */
    private fun callMethod(r: Val, ci: ClassInfo, n: String, sig: FunSig, args: List<Val>): Val {
        val virtual = ci.name in poly && !takesOwnArgs(ci.name, n)
        if (virtual) callNothingImpls(r, Ty.Cls(ci.name), n, sig, args)
        if (virtual && compilationContext.clrObjects) {
            val targets = subclassesOf(ci.name).mapNotNull { sub -> classes[sub]?.impl?.get(n)?.let { clrObjectId(sub) to "m.$it.$n" } }
            return if (sig.suspend) clrSuspendDispatch(r, sig, args, targets) else clrDispatch(r, sig, n, args, targets)
        }
        if (virtual) {
            val vt = emitT("load ptr, ptr ${emitT("getelementptr i8, ptr ${r.v}, i64 8")}")
            val slot = listOf("$n$NARROW:${sig.ret}", n + NARROW).firstOrNull { it in slots } ?: n
            val fp = emitT("load ptr, ptr ${emitT("getelementptr ptr, ptr $vt, i64 ${slots.indexOf(slot) + VT_HEADER}")}")
            return finishCall("call ${sig.ret.llvm} $fp(ptr ${r.v}${args.joinToString("") { ", ${it.t.llvm} ${it.v}" }})", sig.ret, args, r, susp = sig.suspend)
        }
        val impl = ci.impl[n] ?: fail("abstract method ${ci.name}.$n() cannot be called")
        return finishCall("call ${sig.ret.llvm} @m.$impl.$n(ptr ${r.v}${args.joinToString("") { ", ${it.t.llvm} ${it.v}" }})", sig.ret, args, r, susp = sig.suspend)
    }

    /**
     * The virtual call of [n] on [r] for the classes below [t] whose implementation returns `Nothing` where [sig] has a
     * result. They are called apart: a call through the vtable must have the signature of the implementation on the JVM and
     * in WebAssembly.
     */
    private fun callNothingImpls(r: Val, t: Ty, n: String, sig: FunSig, args: List<Val>) {
        if (sig.ret == Ty.Nothing || sig.ret == Ty.Unit || sig.suspend) return
        for (c in classes.values.filter { it.impl[n] == it.name && methodSigs["${it.name}.$n"]?.ret == Ty.Nothing && statically(Ty.Cls(it.name), t) }) {
            val here = label("nothing.call"); val next = label("nothing.next")
            condBr(isInstance(r.v, c.name), here, next)
            startBlock(here)
            finishCall("call void @m.${c.name}.$n(ptr ${r.v}${args.joinToString("") { ", ${it.t.llvm} ${it.v}" }})", Ty.Nothing, args, r)
            startBlock(next)
        }
    }

    /** Interface call through the object's vtable (slot = global interface-method index + VT_HEADER). */
    internal fun callIface(r: Val, ii: IfaceInfo, n0: String, e0: CallE): Val {
        // A property reference (`A::x`, `a::x`) is a function value; `get(...)` on it reads the property like `invoke`.
        val n = if (n0 == "get" && ii.name.startsWith("\$Fn") && "get" !in ii.methods) "invoke" else methodName(Ty.Iface(ii.name), n0, e0)
        val idecl = ifaceDecls[ii.name]?.methods?.firstOrNull { it.name == n }
        val e1 = withCtx(idecl?.params, e0) ?: e0
        val e = idecl?.let { normalize(it.params, e1, typeParams = it.typeParams) } ?: e1
        if (idecl != null && idecl.typeParams.isNotEmpty()) return genGenericCall(idecl, e, recv = r, virtual = Ty.Iface(ii.name))
        val sig = ii.methods[n] ?: fail("unknown method ${ii.name}.$n()")
        return callIface(r, ii, n, sig, methodArgs(sig, e, r))
    }

    /** Calls the method [n] of [ii] with evaluated arguments. */
    private fun callIface(r: Val, ii: IfaceInfo, n: String, sig: FunSig, args: List<Val>): Val {
        callNothingImpls(r, Ty.Iface(ii.name), n, sig, args)
        if (compilationContext.clrObjects) {
            val targets = classes.values.mapNotNull { c ->
                if (ii.name !in c.supers) null else c.impl[n]?.let { impl ->
                    val key = "${c.name}.$n"
                    clrObjectId(c.name) to if (key in bridged) "br.$key" else "m.$impl.$n"
                }
            }.sortedBy { it.first }
            return if (sig.suspend) clrSuspendDispatch(r, sig, args, targets) else clrDispatch(r, sig, n, args, targets)
        }
        val vt = emitT("load ptr, ptr ${emitT("getelementptr i8, ptr ${r.v}, i64 8")}")
        val fp = emitT("load ptr, ptr ${emitT("getelementptr ptr, ptr $vt, i64 ${slots.indexOf(n) + VT_HEADER}")}")
        return finishCall("call ${sig.ret.llvm} $fp(ptr ${r.v}${args.joinToString("") { ", ${it.t.llvm} ${it.v}" }})", sig.ret, args, r, susp = sig.suspend)
    }

    /** Synthetic call node for an operator method with at most one argument. */
    internal fun opCall(n: String, arg: E?): CallE = CallE(NameE(n), emptyList(), listOfNotNull(arg), null)

    internal fun genBin(e: BinE): Val {
        when (e.op) {
            BinOp.AND, BinOp.OR -> {
                val a = coerce(genExpr(e.l), Ty.I1)
                val from = cur
                val lr = label("logic.rhs"); val le = label("logic.end")
                if (e.op == BinOp.AND) condBr(a.v, lr, le) else condBr(a.v, le, lr)
                startBlock(lr)
                scopes.add(Scope()); applyCasts(smartCasts(e.l, e.op == BinOp.AND))
                val b = try { coerce(genExpr(e.r), Ty.I1) } finally { scopes.removeAt(scopes.size - 1) }
                val bFrom = cur
                if (term) { startBlock(le); return Val(if (e.op == BinOp.AND) "false" else "true", Ty.I1) } // rhs never completes
                br(le)
                startBlock(le)
                return Val(emitT("phi i1 [ ${if (e.op == BinOp.AND) "false" else "true"}, %$from ], [ ${b.v}, %$bFrom ]"), Ty.I1)
            }
            BinOp.ELVIS -> {
                mapElvis(e)?.let { return it }
                val a = genExpr(e.l)
                if (a.t.llvm != "ptr") return a
                if (a.t is Ty.NBox && probeType(e.r) !is Ty.NBox) elvisBox(a, e.r)?.let { return it }
                val lr = label("elvis.rhs"); val ln = label("elvis.lhs"); val le = label("elvis.end")
                condBr(emitT("icmp ne ptr ${a.v}, null"), ln, lr)
                startBlock(lr)
                val b0 = if (a.t is Ty.NBox) genExpr(e.r) else withExpected(e.r, a.t) { genExpr(e.r) }
                var b: Val? = null
                if (!term) {
                    // `ok() ?: Failed()`: neither side has the type of the other one, the result has a common supertype.
                    if (a.t !is Ty.NBox && a.t != Ty.RawPtr && b0.t != a.t && b0.v != "null" && b0.t != Ty.Unit && b0.t != Ty.RawPtr && fnSig(a.t) == null &&
                        (try { probe { coerce(b0, a.t).t } } catch (_: CompileError) { null }) == null) {
                        val rv = consume(b0); val rEnd = cur
                        br(le); startBlock(ln)
                        val lv = consume(a); val lEnd = cur
                        br(le); startBlock(le)
                        val sides = listOf(lv to lEnd, rv to rEnd)
                        return expectedTails.lastOrNull { it.first === e }?.second?.takeIf { it is Ty.Cls || it is Ty.Iface }?.let { t -> mergeAs(sides, t) { coerce(it, t) } } ?: merge(sides, true)
                    }
                    b = coerce(b0, a.t)
                    // Both arms must agree on ownership: the result is owned if either side is.
                    if (a.owned && !b.owned && b.v != "null" && a.t.isRef) retain(b.v, a.t)
                    b = Val(b.v, b.t, b.owned)
                }
                val rhsEnd = cur
                if (b != null) br(le)
                startBlock(ln)
                val owned = a.owned || (b?.owned == true && a.t.isRef)
                if (owned && !a.owned) retain(a.v, a.t)
                val lhsEnd = cur
                br(le)
                startBlock(le)
                return if (b == null) Val(a.v, a.t, a.owned) else Val(emitT("phi ptr [ ${a.v}, %$lhsEnd ], [ ${b.v}, %$rhsEnd ]"), a.t, owned)
            }
            BinOp.RANGE, BinOp.UNTIL, BinOp.DOWN_TO, BinOp.STEP -> return rangeValue(e)
            BinOp.IN, BinOp.NOT_IN -> {
                val v = inRange(e.l, e.r)
                return if (e.op == BinOp.IN) v else Val(emitT("xor i1 ${v.v}, true"), Ty.I1)
            }
            else -> {}
        }
        if ((e.op == BinOp.EQ || e.op == BinOp.NE) && e.r is NullL) primitiveGet(e.l)?.let { (m, k) ->
            val has = genExpr(CallE(MemberE(m, "containsKey", false, line = line), emptyList(), listOf(k), null, line = line))
            return if (e.op == BinOp.NE) has else Val(emitT("xor i1 ${has.v}, true"), Ty.I1)
        }
        if (e.op == BinOp.IDENT || e.op == BinOp.NOT_IDENT) return identity(e)
        val a = genExpr(e.l)
        if ((e.op == BinOp.EQ || e.op == BinOp.NE) && a.t is Ty.NBox && isSafeCall(e.l) && e.r !is NullL) {
            // `a?.x == f()`: when `a` is null the right side is not evaluated (as Kotlin/Native does).
            val from = cur; val lv = label("seq.val"); val le = label("seq.end")
            condBr(emitT("icmp eq ptr ${a.v}, null"), le, lv)
            startBlock(lv)
            val c = nboxEq(e.op, a, genExpr(e.r)); val vEnd = cur
            br(le); startBlock(le)
            return Val(emitT("phi i1 [ ${e.op == BinOp.NE}, %$from ], [ ${c.v}, %$vEnd ]"), Ty.I1)
        }
        if (a.t is Ty.Cls || a.t is Ty.Iface) {
            // Operator overloading: `a + b` -> a.plus(b); `a < b` -> a.compareTo(b) < 0. `==` stays identity.
            OP_FUNS[e.op]?.let { return method(a, it, opCall(it, e.r)) }
            if (e.op in ORDER_OPS) return compare(e.op, method(a, "compareTo", opCall("compareTo", e.r)), Val("0", Ty.I32))
        }
        if (a.t is Ty.MapTy) OP_FUNS[e.op]?.let { return method(a, it, opCall(it, e.r)) }
        if (a.t is Ty.Arr && e.op == BinOp.PLUS) return method(a, "plus", opCall("plus", e.r))
        if (a.t is Ty.ListTy && (e.op == BinOp.PLUS || e.op == BinOp.MINUS)) return OP_FUNS.getValue(e.op).let { method(a, it, opCall(it, e.r)) }
        (OP_FUNS[e.op] ?: "compareTo".takeIf { e.op in ORDER_OPS })?.takeIf { operatorExtensions(a.t, it, e.r).isNotEmpty() || hasMext(it, a.t) && !isBuiltInOperator(a.t, it, e.r) }?.let { n ->
            val v = method(a, n, opCall(n, e.r))
            return if (n == "compareTo") compare(e.op, v, Val("0", Ty.I32)) else v
        }
        // A nullable primitive has no built-in arithmetic, so an operator extension on it (`Int?.plus`) is the only candidate.
        if (a.t is Ty.NBox) OP_FUNS[e.op]?.let { n ->
            if (extFuns[n]?.any { it.params[0].type.nullable && extMatches(a.t, it.params[0].type, it.typeParams) } == true) return method(a, n, opCall(n, e.r))
        }
        // `operator fun String?.plus` applies to nullable receivers, whose nullability is not tracked here.
        if (e.op == BinOp.PLUS && a.t == Ty.Str && extFuns["plus"]?.any { it.params[0].type.name == "String" && it.params[0].type.nullable } == true)
            fail("operator extension 'plus' on String? is not supported")
        // If the right side throws, an owned left one gets released on the way out.
        val holder = if (excMode && a.owned && a.t.isRef && !isQuiet(e.r)) { scopes.add(Scope()); declare("\$tmp${tmpN++}", a.t, false, true) } else null
        if (holder != null) emit("store ptr ${a.v}, ptr ${holder.slot}")
        // A null argument cannot determine which specialization of a value class to
        // compare. Infer it from the matching left operand as for Pair(null, null).
        val ctor = (e.r as? CallE)?.takeIf { it.typeArgs.isEmpty() && it.args.any { x -> x is NullL } }
        val valueCtor = (ctor?.callee as? NameE)?.n?.let { name ->
            genericClasses[name]?.isValue == true && instOrigin[(a.t as? Ty.Cls)?.name]?.first == name
        } == true
        val b = if ((e.op == BinOp.EQ || e.op == BinOp.NE) && (isPairCall(e.r) || valueCtor)) withExpected(e.r, a.t) { genExpr(e.r) } else genExpr(e.r)
        if (holder != null) { emit("store ptr null, ptr ${holder.slot}"); releaseScope(scopes.last()); scopes.removeAt(scopes.size - 1) }
        val nullableEq = (e.op == BinOp.EQ || e.op == BinOp.NE) && (a.t is Ty.NBox || b.t is Ty.NBox)
        if (!nullableEq && (a.t == Ty.Char || b.t == Ty.Char || a.t == Ty.NBox(Ty.Char))) {
            // Only a variable that Kotlin smart-casts can be nullable here: `c != null && c > 'a'`.
            fun char(x: Val) = if (x.t == Ty.NBox(Ty.Char)) coerce(x, Ty.Char) else x
            return charOp(e.op, char(a), char(b))
        }
        // `Double? == Int?` after nullable smart casts: null handling plus numeric promotion is not modelled yet.
        if ((e.op == BinOp.EQ || e.op == BinOp.NE) && a.t != b.t && a.t.isNum && b.t.isNum && (nullableAlias(e.l) || nullableAlias(e.r)))
            fail("equality of smart-cast nullable ${a.t} and ${b.t} is not supported")
        // Preserve generic equals semantics through the null checks as well as for scalar operands.
        if (nullableEq && a.t == b.t && a.t is Ty.NBox && a.t.inner.isFp && comparesAsObjects(e))
            return nboxEq(e.op, a, b, boxedFp = true)
        if (a.t.isFp && b.t.isFp && comparesAsObjects(e)) {
            val key = if (e.op == BinOp.EQ || e.op == BinOp.NE) ::doubleBits else ::doubleOrder
            return compare(e.op, Val(key(a), Ty.I64), Val(key(b), Ty.I64))
        }
        return when (e.op) {
            BinOp.EQ, BinOp.NE, BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE -> compare(e.op, a, b)
            BinOp.PLUS -> if (a.t == Ty.Str) concat(a, b) else arith(e.op, a, b)
            BinOp.MINUS, BinOp.TIMES, BinOp.DIV, BinOp.REM -> arith(e.op, a, b)
            BinOp.BIT_AND, BinOp.BIT_OR, BinOp.XOR -> {
                if (a.t == Ty.I1 && b.t == Ty.I1) return Val(emitT("${e.op} i1 ${a.v}, ${b.v}"), Ty.I1)
                if (!a.t.isInt || !b.t.isInt || a.t != b.t && (a.t.rank < 2 || b.t.rank < 2)) fail("'${e.op}' needs matching Int/Long operands")
                val t = if (a.t.rank >= b.t.rank) a.t else b.t
                Val(emitT("${e.op} ${t.llvm} ${coerce(a, t).v}, ${coerce(b, t).v}"), t)
            }
            BinOp.SHL, BinOp.SHR, BinOp.USHR -> {
                if (!a.t.isInt) fail("'${e.op}' on ${a.t}")
                // ULong used to be shifted as a 32-bit signed value, and UInt.shr as an arithmetic shift.
                val wide = a.t == Ty.I64 || a.t == Ty.U64
                val t = when (a.t) {
                    Ty.U64 -> Ty.U64
                    Ty.I64 -> Ty.I64
                    Ty.U32 -> Ty.U32
                    else -> Ty.I32
                }
                val x = coerce(a, t)
                val cnt = emitT("and ${t.llvm} ${coerce(b, t).v}, ${if (wide) LONG_SHIFT_MASK else INT_SHIFT_MASK}")
                val logical = e.op == BinOp.USHR || t.isUnsigned
                val op = when {
                    e.op == BinOp.SHL -> "shl"
                    logical -> "lshr"
                    else -> "ashr"
                }
                Val(emitT("$op ${t.llvm} ${x.v}, $cnt"), t)
            }
            BinOp.AND, BinOp.OR, BinOp.ELVIS, BinOp.RANGE, BinOp.UNTIL, BinOp.DOWN_TO, BinOp.STEP, BinOp.IN, BinOp.NOT_IN,
            BinOp.IDENT, BinOp.NOT_IDENT -> fail("internal: operator ${e.op} handled above")
        }
    }

    /**
     * `Array(n) { i -> init }` / `IntArray(n) { ... }`: creates the container with [mk] (element type [hint] or the
     * init block's type, probed with rollback), then runs the block inline for each index and stores with [put].
     */
    internal fun isSpread(x: E) = x is UnE && x.op == UnOp.SPREAD

    /**
     * `listOf(*a, x, *b)` / `intArrayOf(*xs)` / a vararg mixing spreads and items: `{ val l = ...; l.add(x); l.addAll(b.toList()); <end(l)> }`.
     * The list is fresh and built in source order; spread arrays and lists are copied in, as Kotlin copies them.
     * Without [typeArgs] the element type comes from the first item.
     */
    internal fun spreadBlock(items: List<E>, typeArgs: List<TypeRef>, l: Int, end: (String) -> E): E {
        fun <T : E> T.l(): T = also { it.line = l }
        fun call(r: E?, n: String, ta: List<TypeRef>, a: List<E>) = CallE((if (r == null) NameE(n) else MemberE(r, n, false)).l(), ta, a, null).l()
        fun part(x: E): E = if (isSpread(x)) call((x as UnE).e, "toList", emptyList(), emptyList()) else call(null, "arrayListOf", typeArgs, listOf(x))
        val v = "\$spr${tmpN++}"
        val first = if (typeArgs.isNotEmpty() || items.isEmpty()) call(null, "arrayListOf", typeArgs, emptyList()) else part(items[0])
        val rest = if (typeArgs.isNotEmpty()) items else items.drop(1)
        val ss = listOf(VarS(v, false, null, first)) +
            rest.map { x -> ExprS(if (isSpread(x)) call(NameE(v).l(), "addAll", emptyList(), listOf(part(x))) else call(NameE(v).l(), "add", emptyList(), listOf(x))) } +
            ExprS(end(v))
        ss.forEach { it.line = l }
        return WhenE(null, listOf(WhenBranch(null, Block(ss)))).l()
    }

    /**
     * `CharArray(n, ::f)` / `Array(n, { ... })`: the initializer passed as the second argument instead of a trailing
     * lambda. A lambda literal is inlined like a trailing one ([initLambda]). Any other function value becomes
     * `{ val n = size; val f = value; CharArray(n) { f(it) } }`: evaluated once, in source order (a bound reference's
     * receiver must not be re-evaluated per element), in a block of its own so code-generation probes leave no locals.
     */
    internal fun initByValue(e: CallE): E? {
        val f = e.args.getOrNull(1)?.takeIf { e.args.size == 2 && e.lambda == null && it !is LambdaE } ?: return null
        fun <T : E> T.l(): T = also { it.line = e.line }
        val sz = "\$isz${tmpN++}"; val fn = "\$ifn${tmpN++}"
        val call = CallE(NameE(fn).l(), emptyList(), listOf(NameE("it").l()), null).l()
        val arr = CallE(e.callee, e.typeArgs, listOf(NameE(sz).l()), Block(listOf(ExprS(call, line = e.line)))).l()
        val stmts = listOf(VarS(sz, false, null, e.args[0]), VarS(fn, false, null, f), ExprS(arr)).onEach { it.line = e.line }
        return WhenE(null, listOf(WhenBranch(null, Block(stmts)))).l()
    }

    internal fun initLambda(e: CallE): Block? = e.lambda ?: (e.args.getOrNull(1) as? LambdaE)?.takeIf { e.args.size == 2 }?.body

    internal fun initLoop(sizeE: E, lam: Block, hint: Ty?, mk: (Val, Ty) -> Val, put: (Val, String, Val) -> Unit): Val {
        val n = coerce(genExpr(sizeE), Ty.I32)
        val pn = lam.params.firstOrNull() ?: "it"
        val et = hint ?: run {
            val sb = body.length; val sa = allocas.length; val sc = cur; val st = term; val moves = Moves()
            scopes.add(Scope()); declare(pn, Ty.I32, false, false)
            val t = try { genBlockBody(lam, true).t } finally {
                scopes.removeAt(scopes.size - 1)
                body.setLength(sb); allocas.setLength(sa); cur = sc; term = st; moves.restore()
            }
            if (t == Ty.Unit || t == Ty.Nothing) fail("array initializer must yield a value")
            t
        }
        val c = mk(n, et)
        // A `return` or an exception in the initializer leaves with the array: a hidden local owns it until the loop ends.
        scopes.add(Scope())
        val held = declare("\$tmp${tmpN++}", c.t, false, true)
        emit("store ptr ${c.v}, ptr ${held.slot}")
        val idx = "%l.ai.${tmpN++}"
        allocas.append("  $idx = alloca i32\n")
        emit("store i32 0, ptr $idx")
        val lc = label("ainit.cond"); val lb = label("ainit.body"); val le = label("ainit.end")
        startBlock(lc)
        val i = emitT("load i32, ptr $idx")
        condBr(emitT("icmp slt i32 $i, ${n.v}"), lb, le)
        startBlock(lb)
        scopes.add(Scope())
        val pl = declare(pn, Ty.I32, false, false)
        emit("store i32 $i, ptr ${pl.slot}")
        val v = coerce(genBlockBody(lam, true), et)
        scopes.removeAt(scopes.size - 1)
        put(c, i, v)
        emit("store i32 ${emitT("add i32 $i, 1")}, ptr $idx")
        br(lc)
        scopes.removeAt(scopes.size - 1)
        startBlock(le)
        return c
    }

    /** Binds already computed values to fresh hidden locals for the duration of [f] (owned references are released after). */
    /** Underlying type of a (possibly nested) value class, with the field path to it. */
    internal fun unwrapValue(t: Ty, path: List<String>): Pair<Ty, List<String>> {
        if (t !is Ty.Cls || classDecls[t.name]?.isValue != true) return t to path
        val (fn, ft) = classes.getValue(t.name).fields.single()
        return unwrapValue(ft, path + fn)
    }

    /**
     * `x.collectReferenceFieldValues()` (kotlin.native.internal): the non-null reference values stored in the object's
     * fields as a `List<Any>`, with value classes inlined (as Kotlin/Native lays them out). Primitives, strings and
     * primitive arrays have none; a value class over a reference yields that reference.
     */
    internal fun collectRefFields(r: Val): Val {
        val t = r.t
        val leaves: List<List<String>> = when {
            t is Ty.Cls && classDecls[t.name]?.isValue == true -> unwrapValue(t, emptyList()).let { (u, p) -> if (u.isRef) listOf(p) else emptyList() }
            t is Ty.Cls && classDecls[t.name] != null -> classes.getValue(t.name).fields.mapNotNull { (fn, ft) ->
                unwrapValue(ft, listOf(fn)).let { (u, p) -> if (u.isRef) p else null } }
            t.llvm != "ptr" || t == Ty.Str || t is Ty.Arr -> emptyList()
            else -> fail("collectReferenceFieldValues() on $t is not supported")
        }
        // Element type: the leaves' common class when there is one (no `Any` boxing needed), else `Any`.
        val leafTys = leaves.map { p -> p.fold(t) { acc, fn -> classes.getValue((acc as Ty.Cls).name).fields.first { it.first == fn }.second } }.toSet()
        val elem = (leafTys.singleOrNull() as? Ty.Cls)?.name ?: if ("Any" in ifaces) "Any" else if (leaves.isEmpty()) "String"
            else fail("collectReferenceFieldValues() on $t needs Any (fields of different reference types)")
        val list = genExpr(CallE(NameE("ArrayList", line = line), listOf(TypeRef(elem, emptyList(), false)), emptyList(), null, line = line))
        return withTemps(listOf(r, list)) { (x, l) ->
            for (p in leaves) {
                val v: E = p.fold(x) { acc, fn -> MemberE(acc, fn, false, line = line) }
                val add = CallE(MemberE(l, "add", false, line = line), emptyList(), listOf(if (elem == "Any") AsE(v, TypeRef("Any", emptyList(), false), false, line = line) else v), null, line = line)
                genStmt(ExprS(IfE(BinE(BinOp.NE, v, NullL(line = line), line = line), Block(listOf(ExprS(add, line = line))), null, line = line), line = line))
            }
            genExpr(l)
        }
    }

    internal fun withTemps(vals: List<Val>, f: (List<E>) -> Val): Val {
        scopes.add(Scope())
        val names = vals.map { v ->
            val n = "\$tmp${tmpN++}"
            val l = declare(n, v.t, false, v.owned && v.t.isRef)
            emit("store ${v.t.llvm} ${v.v}, ptr ${l.slot}")
            NameE(n, line = line) as E
        }
        val r = consume(f(names))
        releaseScope(scopes.last()); scopes.removeAt(scopes.size - 1)
        return r
    }

    /** Is [t] an enum class (or the class of an entry with a body)? */
    internal fun isEnumTy(t: Ty): Boolean = t is Ty.Cls && (listOf(t.name) + classes[t.name]?.ancestors.orEmpty()).any { classDecls[it]?.enumEntries != null }

    /** Functions of `kotlin.math` that are one LLVM intrinsic (`round` rounds half to even). */
    internal val MATH_FUNS = mapOf("floor" to "floor", "ceil" to "ceil", "round" to "rint", "truncate" to "trunc", "exp" to "exp", "ln" to "log", "log2" to "log2", "log10" to "log10",
        "sin" to "sin", "cos" to "cos", "tan" to "tan", "asin" to "asin", "acos" to "acos", "atan" to "atan", "sinh" to "sinh", "cosh" to "cosh", "tanh" to "tanh")

    /** Declarations of the math intrinsics used. */
    internal val mathDecls = LinkedHashSet<String>()

    /** Calls the LLVM intrinsic [f] on [args] as [t] (Double or Float). */
    internal fun mathCall(f: String, t: Ty, vararg args: Val): Val {
        val name = "@llvm.$f.${if (t == Ty.F32) "f32" else "f64"}"
        mathDecls.add("${t.llvm} $name(${args.joinToString(", ") { t.llvm }})")
        val vs = args.map { coerce(it, t).v }
        return Val(emitT("call ${t.llvm} $name(${vs.joinToString(", ") { "${t.llvm} $it" }})"), t)
    }

    internal fun numType(a: Val, b: Val): Ty {
        if (!a.t.isNum || !b.t.isNum) fail("operator on non-numeric types ${a.t}, ${b.t}")
        val r = maxOf(a.t.rank, b.t.rank, 2)
        val u = a.t.isUnsigned || b.t.isUnsigned
        return when (r) { 2 -> if (u) Ty.U32 else Ty.I32; 3 -> if (u) Ty.U64 else Ty.I64; 4 -> Ty.F32; else -> Ty.F64 }
    }

    /** A nullable primitive operand of arithmetic/ordering: Kotlin only allows it smart-cast, so a checked unbox. */
    internal fun nbArg(v: Val): Val = if (v.t is Ty.NBox) coerce(v, v.t.inner) else v

    /**
     * Integer `/` and `%` as in Kotlin: a zero divisor throws ArithmeticException("/ by zero") (LLVM's sdiv/udiv/srem/urem
     * by zero are undefined behaviour), and `MIN_VALUE / -1` wraps to MIN_VALUE with remainder 0 (sdiv/srem overflow
     * there, also undefined). A constant divisor needs neither check unless it is 0 or -1.
     */
    internal fun arith(op: BinOp, a0: Val, b0: Val): Val {
        val a = nbArg(a0); val b = nbArg(b0)
        val t = numType(a, b)
        val x = coerce(a, t).v; val y = coerce(b, t).v
        val ins = (if (t.isFp) FP_OPS else if (t.isUnsigned) UNSIGNED_OPS else SIGNED_OPS).getValue(op)
        if (t.isFp || (op != BinOp.DIV && op != BinOp.REM)) return Val(emitT("$ins ${t.llvm} $x, $y"), t)
        val c = y.toLongOrNull()
        if (c == null || c == 0L) {
            val bad = label("div.zero"); val ok = label("div.ok")
            emit("br i1 ${emitT("icmp eq ${t.llvm} $y, 0")}, label %$bad, label %$ok, !prof !1"); term = true
            startBlock(bad)
            if (excMode) throwNew("ArithmeticException", Val(cstr("/ by zero"), Ty.Str))
            else { emit("call void @rt_panic(ptr ${cstr("ArithmeticException: / by zero")})"); emit("unreachable"); term = true }
            startBlock(ok)
        }
        if (t.isUnsigned || (c != null && c != -1L)) return Val(emitT("$ins ${t.llvm} $x, $y"), t)
        if (c == -1L) return Val(if (op == BinOp.DIV) emitT("sub ${t.llvm} 0, $x") else "0", t)
        // y == -1: divide by 1 instead (no overflow), then pick -x (wrapping) or 0.
        val m1 = emitT("icmp eq ${t.llvm} $y, -1")
        val safe = emitT("select i1 $m1, ${t.llvm} 1, ${t.llvm} $y")
        val q = emitT("$ins ${t.llvm} $x, $safe")
        val alt = if (op == BinOp.DIV) emitT("sub ${t.llvm} 0, $x") else "0"
        return Val(emitT("select i1 $m1, ${t.llvm} $alt, ${t.llvm} $q"), t)
    }

    internal val NUMERIC = setOf(Ty.I8, Ty.I32, Ty.I64, Ty.U32, Ty.U64, Ty.F32, Ty.F64, Ty.Char)
    internal val CONST_RE = Regex("-?[0-9][0-9.eE+-]*|0x[0-9a-fA-F]+|true|false")
    /**
     * `a === b` / `a !== b`: reference identity for class, interface and array values (and against `null`); for primitives
     * it is value equality. Strings and boxed values (Any) are refused: interning and box caching differ from Kotlin/Native.
     */
    /** Standard classes by simple name -> qualified name, for `X::class`. */
    internal val STD_KCLASS = mapOf("Any" to "kotlin.Any", "String" to "kotlin.String", "CharSequence" to "kotlin.CharSequence",
        "Number" to "kotlin.Number", "Int" to "kotlin.Int", "Long" to "kotlin.Long", "Short" to "kotlin.Short", "Byte" to "kotlin.Byte",
        "Double" to "kotlin.Double", "Float" to "kotlin.Float", "Boolean" to "kotlin.Boolean", "Char" to "kotlin.Char", "Unit" to "kotlin.Unit",
        "UInt" to "kotlin.UInt", "ULong" to "kotlin.ULong", "Nothing" to "kotlin.Nothing") + PRELUDE_EXCEPTIONS.associateWith { "kotlin.$it" }

    internal fun identity(e: BinE): Val {
        val eq = if (e.op == BinOp.IDENT) BinOp.EQ else BinOp.NE
        if (e.l is NullL || e.r is NullL) return genExpr(BinE(if (e.op == BinOp.IDENT) BinOp.EQ else BinOp.NE, e.l, e.r, line = e.line))
        val a = genExpr(e.l); val b = genExpr(e.r)
        fun refOk(t: Ty) = (t is Ty.Cls && !t.name.startsWith("AnyBox")) || (t is Ty.Iface && !isAny(t)) || t is Ty.Arr || t is Ty.ListTy || t is Ty.MapTy || t == Ty.SB
        if (a.t.llvm != "ptr" && b.t.llvm != "ptr") return compare(eq, a, b)
        // An object against `Any`: objects are viewed as Any as is, so the pointers compare (a boxed primitive never
        // is that object). Two `Any`s stay refused: boxes of equal primitives are distinct here.
        fun objOk(t: Ty, o: Ty) = refOk(t) || (isAny(t) && (o is Ty.Cls || o is Ty.Iface) && refOk(o))
        if (!objOk(a.t, b.t) || !objOk(b.t, a.t)) fail("identity comparison of ${a.t} and ${b.t} is not supported")
        val r = Val(emitT("icmp ${if (eq == BinOp.EQ) "eq" else "ne"} ptr ${a.v}, ${b.v}"), Ty.I1)
        releaseIfOwned(a); releaseIfOwned(b)
        return r
    }

    /** A Char or a Boolean as an Int, for comparisons. */
    private fun Val.asInt(): Val = Val(if (t == Ty.I1) emitT("zext i1 $v to i32") else v, Ty.I32)

    /** Does the program contain a callable reference (`::f`)? Anonymous functions (`$af`) are written as one, too. */
    private val hasReferences by lazy {
        var found = false
        val find = Subst(emptyMap(), rw = { x -> if (x is UnE && x.op == UnOp.REF && x.ref?.startsWith("\$") != true) found = true; null })
        prog.funs.forEach { find.fn(it) }
        prog.globals.forEach { find.e(it.init) }
        for (c in prog.classes) {
            c.methods.forEach { find.fn(it) }; c.superArgs?.forEach { find.e(it) }
            c.fields.forEach { f -> f.init?.let { find.e(it) } }; c.inits.forEach { if (it is Block) find.block(it) }
        }
        found
    }

    internal fun compare(op: BinOp, a0: Val, b0: Val): Val {
        if (op == BinOp.EQ || op == BinOp.NE) needRangeEquality(a0.t)
        // Operands typed by a supertype compare with the equality of their dynamic types.
        fun dynamic(v: Val, other: Val) = if ((op == BinOp.EQ || op == BinOp.NE) && v.v != "null" && other.v != "null" && overriddenBelow(v.t, "equals")) Val(v.v, Ty.Iface("Any"), v.owned) else v
        val a = dynamic(a0, b0); val b = dynamic(b0, a0)
        if ((op == BinOp.EQ || op == BinOp.NE) && a.t == b.t && (a.t == Ty.Unit || a.t == Ty.UnitV)) return Val(if (op == BinOp.EQ) "true" else "false", Ty.I1)
        // Values of different primitive types are never equal (`equals` of boxed values). Kotlin rejects this for
        // non-literal operands outside generic code, so it only shows up through type parameters (`fun <A, B: Any> f(a: A, b: B) = a == b`).
        if ((op == BinOp.EQ || op == BinOp.NE) && tenv.isNotEmpty() && a.t != b.t && a.t in NUMERIC && b.t in NUMERIC && !CONST_RE.matches(a.v) && !CONST_RE.matches(b.v))
            return Val(if (op == BinOp.EQ) "false" else "true", Ty.I1)
        // A type parameter bound by a `null` argument (RawPtr) against a primitive: null is never equal to a number.
        if ((op == BinOp.EQ || op == BinOp.NE) && tenv.isNotEmpty() && ((a.t == Ty.RawPtr && b.t in NUMERIC) || (b.t == Ty.RawPtr && a.t in NUMERIC))) {
            releaseIfOwned(a); releaseIfOwned(b)
            return Val(if (op == BinOp.EQ) "false" else "true", Ty.I1)
        }
        if ((op == BinOp.EQ || op == BinOp.NE) && a.v != "null" && b.v != "null" && listOf(a.t, b.t).any { it is Ty.Iface && it.name.startsWith("\$Fn") }) {
            // A lambda equals only itself, but every evaluation of `::f` makes an object equal to the others.
            if (fnSig(a.t) == null || fnSig(b.t) == null || hasReferences) fail("equality of function values is not supported in a program with callable references")
            val same = emitT("icmp ${if (op == BinOp.EQ) "eq" else "ne"} ptr ${a.v}, ${b.v}")
            releaseIfOwned(a); releaseIfOwned(b)
            return Val(same, Ty.I1)
        }
        // A list used as an `Iterable` is wrapped ([toIterable]): comparing the objects would not compare the elements.
        if ((op == BinOp.EQ || op == BinOp.NE) && a.v != "null" && b.v != "null" && (iterableElem(a.t) != null || iterableElem(b.t) != null))
            fail("equality of Iterable values is not supported")
        if ((op == BinOp.EQ || op == BinOp.NE) && a.t is Ty.Cls && a.v != "null" && b.v != "null" && classes.getValue(a.t.name).methods["equals"]?.params?.size == 1) {
            // User-defined equals(other: Any?): same pointer -> true, null receiver -> other is null, else a.equals(b).
            val ls = label("ueq.same"); val lc = label("ueq.call"); val ln = label("ueq.null"); val le = label("ueq.end")
            val bb = if (b.t is Ty.Cls || b.t is Ty.Iface) b else coerce(b, Ty.Iface("Any"))
            condBr(emitT("icmp eq ptr ${a.v}, ${bb.v}"), ls, ln)
            startBlock(ls); br(le)
            startBlock(ln)
            val fromN = cur
            val lc2 = label("ueq.nn")
            condBr(emitT("icmp eq ptr ${a.v}, null"), le, lc2)
            startBlock(lc2); br(lc)
            startBlock(lc)
            val r = coerce(withTemps(listOf(Val(a.v, a.t, false), Val(bb.v, bb.t, false))) { (x, y) ->
                // `==` always means equals(Any?), also next to an overload that takes the static type of the operand.
                val other = if ("equals" in compilationContext.methodOverloads) AsE(y, TypeRef("Any", emptyList(), true), false, line) else y
                genExpr(CallE(MemberE(x, "equals", false, line = line), emptyList(), listOf(other), null, line = line))
            }, Ty.I1)
            val fromC = cur
            br(le)
            startBlock(le)
            val eq = emitT("phi i1 [ true, %$ls ], [ false, %$fromN ], [ ${r.v}, %$fromC ]")
            releaseIfOwned(a); releaseIfOwned(bb)
            return Val(if (op == BinOp.EQ) eq else emitT("xor i1 $eq, true"), Ty.I1)
        }
        if ((op == BinOp.EQ || op == BinOp.NE) && (isAny(a.t) || isAny(b.t)) && a.v != "null" && b.v != "null") {
            val anyT = if (isAny(a.t)) a.t else b.t
            val x = coerce(a, anyT); val y = coerce(b, anyT)
            val same = emitT("icmp eq ptr ${x.v}, ${y.v}")
            val r = coerce(anyCall("anyEquals__", listOf(x, y)), Ty.I1)
            val eq = emitT("or i1 $same, ${r.v}")
            return Val(if (op == BinOp.EQ) eq else emitT("xor i1 $eq, true"), Ty.I1)
        }
        if ((op == BinOp.EQ || op == BinOp.NE) && (a.t is Ty.Arr) != (b.t is Ty.Arr) && (a.t.isInt || b.t.isInt)) fail("cannot compare ${a.t} and ${b.t}")
        if (a.t == Ty.I1 && b.t == Ty.I1 && (op == BinOp.EQ || op == BinOp.NE)) return Val(emitT("icmp ${if (op == BinOp.EQ) "eq" else "ne"} i1 ${a.v}, ${b.v}"), Ty.I1)
        // `null` vs a non-nullable primitive never matches (kotlinc only warns).
        if ((a.v == "null" && b.t.llvm != "ptr") || (b.v == "null" && a.t.llvm != "ptr")) {
            if (op != BinOp.EQ && op != BinOp.NE) fail("cannot order null")
            return Val(if (op == BinOp.EQ) "false" else "true", Ty.I1)
        }
        if (a.t is Ty.Cls && a.t == b.t && a.v != "null" && b.v != "null" && (classDecls[a.t.name]?.isValue == true || isData(a.t)) && (op == BinOp.EQ || op == BinOp.NE)) {
            // Value classes compare by their single property (null-safe: same pointer -> equal, one null -> different).
            val ci = classes.getValue(a.t.name); val ft = ci.fields[0].second
            val same = emitT("icmp eq ptr ${a.v}, ${b.v}")
            val anyNull = emitT("or i1 ${emitT("icmp eq ptr ${a.v}, null")}, ${emitT("icmp eq ptr ${b.v}, null")}")
            val from = cur
            val lf = label("veq.fields"); val le = label("veq.end"); val lc = label("veq.chk")
            condBr(same, le, lc)
            startBlock(lc)
            val fromC = cur
            condBr(anyNull, le, lf)
            startBlock(lf)
            val eq = if (isData(a.t)) coerce(withTemps(listOf(Val(a.v, a.t, false), Val(b.v, b.t, false))) { (x, y) ->
                genExpr(CallE(MemberE(x, "\$equals", false, line = line), emptyList(), listOf(y), null, line = line))
            }, Ty.I1) else {
                val fa = Val(emitT("load ${ft.llvm}, ptr ${emitT("getelementptr ${ci.llType}, ptr ${a.v}, i32 0, i32 2")}"), ft)
                val fb = Val(emitT("load ${ft.llvm}, ptr ${emitT("getelementptr ${ci.llType}, ptr ${b.v}, i32 0, i32 2")}"), ft)
                Val(elementEquals(fa, fb), Ty.I1)
            }
            val fromF = cur
            br(le)
            startBlock(le)
            val r = emitT("phi i1 [ true, %$from ], [ false, %$fromC ], [ ${eq.v}, %$fromF ]")
            releaseIfOwned(a); releaseIfOwned(b)
            return Val(if (op == BinOp.EQ) r else emitT("xor i1 $r, true"), Ty.I1)
        }
        if (a.t is Ty.MapTy && a.t == b.t && a.v != "null" && b.v != "null" && (op == BinOp.EQ || op == BinOp.NE)) return mapEq(op, a, b, a.t)
        if (a.t is Ty.ListTy && b.t is Ty.ListTy && (op == BinOp.EQ || op == BinOp.NE)) {
            // Structural list equality: same size and pairwise-equal elements (null-safe).
            val res = "%l.leq.${tmpN++}"; val idx = "%l.leqi.${tmpN++}"
            allocas.append("  $res = alloca i1\n  $idx = alloca i64\n")
            emit("store i1 false, ptr $res"); emit("store i64 0, ptr $idx")
            val lt = label("leq.true"); val le = label("leq.end"); val ln = label("leq.nn"); val ls = label("leq.size")
            val lc = label("leq.cond"); val lb = label("leq.body")
            emit("store i1 true, ptr $res")
            condBr(emitT("icmp eq ptr ${a.v}, ${b.v}"), le, ln)
            startBlock(ln)
            emit("store i1 false, ptr $res")
            condBr(emitT("or i1 ${emitT("icmp eq ptr ${a.v}, null")}, ${emitT("icmp eq ptr ${b.v}, null")}"), le, ls)
            startBlock(ls)
            val n = emitT("call i64 @rt_list_size(ptr ${a.v})")
            condBr(emitT("icmp eq i64 $n, ${emitT("call i64 @rt_list_size(ptr ${b.v})")}"), lc, le)
            startBlock(lc)
            val i = emitT("load i64, ptr $idx")
            condBr(emitT("icmp slt i64 $i, $n"), lb, lt)
            startBlock(lb)
            val ea = Val(fromSlot(emitT("call i64 @rt_list_get(ptr ${a.v}, i64 $i)"), a.t.elem), a.t.elem)
            val eb = Val(fromSlot(emitT("call i64 @rt_list_get(ptr ${b.v}, i64 $i)"), b.t.elem), b.t.elem)
            val eq = elementEquals(ea, eb)
            emit("store i64 ${emitT("add i64 $i, 1")}, ptr $idx")
            condBr(eq, lc, le)
            startBlock(lt)
            emit("store i1 true, ptr $res")
            br(le)
            startBlock(le)
            val r = emitT("load i1, ptr $res")
            releaseIfOwned(a); releaseIfOwned(b)
            return Val(if (op == BinOp.EQ) r else emitT("xor i1 $r, true"), Ty.I1)
        }
        if (a.t == Ty.Str && b.t == Ty.Str && op in setOf(BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE)) {
            val c = emitT("call i32 @rt_str_cmp(ptr ${a.v}, ptr ${b.v})")
            releaseIfOwned(a); releaseIfOwned(b)
            return compare(op, Val(c, Ty.I32), Val("0", Ty.I32))
        }
        // false < true
        if (a.t == Ty.I1 && b.t == Ty.I1 && op in setOf(BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE))
            return compare(op, Val(emitT("zext i1 ${a.v} to i32"), Ty.I32), Val(emitT("zext i1 ${b.v} to i32"), Ty.I32))
        if (a.t is Ty.Cls && op in setOf(BinOp.LT, BinOp.GT, BinOp.LE, BinOp.GE) && (hasMethod(a.t, "compareTo") || isEnumTy(a.t))) {
            val c = withTemps(listOf(a, b)) { (x, y) -> genExpr(CallE(MemberE(x, "compareTo", false, line = line), emptyList(), listOf(y), null, line = line)) }
            return compare(op, c, Val("0", Ty.I32))
        }
        if ((op == BinOp.EQ || op == BinOp.NE) && (a.t is Ty.NBox || b.t is Ty.NBox) && a.v != "null" && b.v != "null" &&
            (a.t is Ty.NBox || boxName(a.t) != null) && (b.t is Ty.NBox || boxName(b.t) != null) && a.t != Ty.Str && b.t != Ty.Str) return nboxEq(op, a, b)
        if (op != BinOp.EQ && op != BinOp.NE && (a.t is Ty.NBox || b.t is Ty.NBox)) {
            // Without a user's `compareTo` on the nullable type the operand is a variable that Kotlin smart-casts: `b == null || x > b`.
            fun value(x: Val) = if (x.t is Ty.NBox) coerce(x, x.t.inner) else x
            if (extFuns["compareTo"].orEmpty().none { it.params[0].type.nullable }) return compare(op, value(a), value(b))
            fail("ordering of ${a.t} and ${b.t} is not supported")
        }
        if (a.t.llvm == "ptr" || b.t.llvm == "ptr") {
            // `x < v` in an instance for `Nothing` (`object Leaf : Tree<Nothing>()`): its values are pointers
            // here and do not exist, so this never runs.
            if (op != BinOp.EQ && op != BinOp.NE && a.t == Ty.RawPtr && b.t == Ty.RawPtr && instOrigin[owner?.name]?.second?.any { it.name == "Nothing" || it.name == "CPointer" } == true) return Val("false", Ty.I1)
            if (op != BinOp.EQ && op != BinOp.NE) fail("cannot order ${a.t} and ${b.t}")
            val res = if (a.t == Ty.Str && b.t == Ty.Str) {
                val c = emitT("call i32 @rt_str_eq(ptr ${a.v}, ptr ${b.v})") // null-safe
                Val(emitT("icmp ${if (op == BinOp.EQ) "ne" else "eq"} i32 $c, 0"), Ty.I1)
            } else Val(emitT("icmp ${if (op == BinOp.EQ) "eq" else "ne"} ptr ${a.v}, ${b.v}"), Ty.I1)
            releaseIfOwned(a); releaseIfOwned(b)
            return res
        }
        if (a.t == b.t && (a.t == Ty.Char || a.t == Ty.I1)) return compare(op, Val(a.v, a.t).asInt(), Val(b.v, b.t).asInt())
        val t = numType(a, b)
        val x = coerce(a, t).v; val y = coerce(b, t).v
        val res = if (t.isFp) {
            val c = when (op) { BinOp.EQ -> "oeq"; BinOp.NE -> "une"; BinOp.LT -> "olt"; BinOp.GT -> "ogt"; BinOp.LE -> "ole"; BinOp.GE -> "oge"; else -> error("internal: comparison $op") }
            emitT("fcmp $c ${t.llvm} $x, $y")
        } else {
            val c = if (t.isUnsigned) when (op) { BinOp.EQ -> "eq"; BinOp.NE -> "ne"; BinOp.LT -> "ult"; BinOp.GT -> "ugt"; BinOp.LE -> "ule"; BinOp.GE -> "uge"; else -> error("internal: comparison $op") }
            else when (op) { BinOp.EQ -> "eq"; BinOp.NE -> "ne"; BinOp.LT -> "slt"; BinOp.GT -> "sgt"; BinOp.LE -> "sle"; BinOp.GE -> "sge"; else -> error("internal: comparison $op") }
            emitT("icmp $c ${t.llvm} $x, $y")
        }
        return Val(res, Ty.I1)
    }
}
