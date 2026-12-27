package zkotlin

/** The members of `Json` that take a serializer first and also work without one (`Json.encodeToString(x)`). */
private val SERIALIZER_ARG = setOf("encodeToString", "encodeToJsonElement", "decodeFromString", "decodeFromJsonElement")

private val SERIALIZER_FUNS = setOf("serializer", "kxSerializerOf")

/** In generated code: the serializer of the type of the argument, which is not evaluated. */
private const val SERIALIZER_FOR = "kxSerializerFor"

/**
 * `serializer<T>()`, or a call of `Json` that leaves the serializer out. The serializer comes from the type argument,
 * the type of the encoded value or the expected type. Null: [e] is something else.
 */
internal fun NativeBackend.serializationCall(e: CallE): Val? {
    val callee = e.callee
    if (callee is NameE && callee.n == SERIALIZER_FOR) {
        val x = e.args.single()
        val t = declaredRef(probeType(x) ?: fail("cannot infer the type to serialize"), x !is StrL)
        return coerce(genExpr(serializerOf(t)), resolve(TypeRef("KSerializer", listOf(t), false)))
    }
    if (callee is NameE) {
        if (callee.n !in SERIALIZER_FUNS || e.typeArgs.size != 1 || e.args.isNotEmpty() || callee.n in funDecls || "KSerializer" !in genericIfaces) return null
        val t = e.typeArgs.single()
        return coerce(genExpr(serializerOf(t)), resolve(TypeRef("KSerializer", listOf(t), false)))
    }
    if (callee !is MemberE || callee.n !in SERIALIZER_ARG || e.args.size != 1 || e.lambda != null || "KSerializer" !in genericIfaces) return null
    if ((probeType(callee.recv) as? Ty.Cls)?.name?.substringBefore('$') != "Json") return null
    val serializer = when {
        e.typeArgs.isNotEmpty() -> serializerOf(e.typeArgs.single())
        // A type found by inference does not tell `String?` from `String`, so null is always handled here.
        callee.n.startsWith("encode") -> serializerOf(declaredRef(probeType(e.args[0]) ?: fail("cannot infer the type to serialize"), true))
        else -> serializerOf(declaredRef(expected.lastOrNull { it.first === e }?.second ?: fail("not enough information to infer the type to deserialize"), false))
    }
    return genExpr(CallE(callee, emptyList(), listOf(serializer) + e.args, null, line = e.line))
}

/** [t] with the source names of generic classes instead of their instances'; references are nullable if [nullable]. */
private fun NativeBackend.declaredRef(t: Ty, nullable: Boolean): TypeRef {
    fun ref(r: TypeRef): TypeRef {
        val (name, args) = instOrigin[r.name] ?: (r.name to r.args)
        val orNull = r.nullable || nullable && resolveGlobal(r).llvm == "ptr"
        return TypeRef(name, args.map { ref(it) }, orNull)
    }
    return ref(tyRef(t))
}

/** The expression for the serializer of [t]. */
private fun NativeBackend.serializerOf(t: TypeRef): E {
    fun make(name: String, of: List<TypeRef>) = CallE(NameE(name, line = line), of, of.map { serializerOf(it) }, null, line = line)
    if (t.nullable) return make("NullableSerializer", listOf(TypeRef(t.name, t.args, false)))
    // An instance of a generic function is the same for `T = String` and `T = String?`, so its serializers take null.
    tenv[t.name]?.let { return serializerOf(declaredRef(it, true)) }
    return when (t.name) {
        "Boolean", "Byte", "Short", "Int", "Long", "Float", "Double", "Char", "String" -> NameE("Kx${t.name}Serializer", line = line)
        "List", "MutableList", "ArrayList", "Collection", "Array" -> make("ListSerializer", t.args)
        "Set", "MutableSet", "HashSet", "LinkedHashSet" -> make("SetSerializer", t.args)
        "Map", "MutableMap", "HashMap", "LinkedHashMap", OBJ_MAP -> make("MapSerializer", t.args)
        "Pair", "Triple" -> make("${t.name}Serializer", t.args)
        "JsonElement", "JsonObject", "JsonArray", "JsonPrimitive" -> NameE("Kx${t.name}Serializer", line = line)
        else -> {
            if ("${t.name}_kxSerializer" !in globalVars) fail("Serializer for class '${t.name}' is not found. Please ensure that class is marked as '@Serializable' and that it is not generic")
            NameE("${t.name}_kxSerializer", line = line)
        }
    }
}

/** The property with the elements of a `JsonArray` or a `JsonObject`, which are a `List` and a `Map` in Kotlin; null for another type. */
internal fun NativeBackend.jsonElements(t: Ty?): String? = when ((t as? Ty.Cls)?.name?.takeIf { it in compilationContext.libClasses }) {
    "JsonArray" -> "kxItems"
    "JsonObject" -> "kxMap"
    else -> null
}

/** The list or map of the `JsonArray` or `JsonObject` [v]. */
internal fun NativeBackend.jsonCollection(v: Val): Val? = jsonElements(v.t)?.let { p -> withTemps(listOf(v)) { (x) -> genExpr(MemberE(x, p, false, line = line)) } }
