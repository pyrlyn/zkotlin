package zkotlin

/*
 * kotlinx libraries written in Kotlin and merged into a program that uses them (like Prelude.kt):
 *
 * - kotlinx.coroutines subset: `runBlocking`, `coroutineScope`, `launch`, `async`/`await`, `Job` (join, cancel,
 *   isActive/isCompleted), `joinAll`, `awaitAll`, `yield`, `delay`, `Channel` (send/receive/trySend/close/cancel/consumeEach/
 *   iteration, all capacities, `SendChannel`/`ReceiveChannel`, `produce`)
 *   and cold `Flow` (`flow { emit(x) }`, `flowOf`, `asFlow`, `map`, `filter`, `collect`, `toList`). Coroutines are CPS:
 *   suspend functions and suspend lambdas are LLVM coroutines (NativeBackend.genCoroutine) driven by a
 *   single-threaded scheduler: `join`, `await`, `receive`, `send` (full or rendezvous channel), `yield` and
 *   `delay` really suspend the calling coroutine. `delay` uses virtual time (timers ordered by wake-up time).
 *   `runBlocking`, `coroutineScope` and `supervisorScope` return their block's value.
 * - kotlinx.serialization subset: `@Serializable` classes get a generated `KSerializer` (`X.serializer()`), `Json`
 *   with `encodeToString`/`decodeFromString(serializer, ...)`, `parseToJsonElement`, and the `JsonElement` tree
 *   (`JsonObject`, `JsonArray`, `JsonPrimitive`, `JsonNull`). Supported property types: Int, Long, Double, Boolean,
 *   String, other @Serializable classes, List<T> and Map<K, V> of those (keys: Int, Long, String), and nullable variants.
 *   Sealed classes and interfaces are written with a "type" key holding the subclass's serial name; objects are `{}`.
 */


val KOTLINX_SERIALIZATION = """
class SerializationException(message: String) : IllegalArgumentException(message)
interface JsonElement { fun render(sb: StringBuilder); override fun toString(): String }
fun kxJsonQuote(s: String, sb: StringBuilder) {
    sb.append('"')
    for (c in s) {
        if (c == '"') sb.append("\\\"") else if (c == '\\') sb.append("\\\\") else if (c == '\n') sb.append("\\n")
        else if (c == '\t') sb.append("\\t") else if (c == '\r') sb.append("\\r") else sb.append(c)
    }
    sb.append('"')
}
fun kxParseLong(s: String): Long {
    var i = 0; var neg = false
    if (s.length > 0 && s[0] == '-') { neg = true; i = 1 }
    if (i >= s.length) throw SerializationException("not a number: " + s)
    var v = 0L
    while (i < s.length) {
        val c = s[i]
        if (c < '0' || c > '9') throw SerializationException("not an integer: " + s)
        v = v * 10L + (c - '0').toLong(); i++
    }
    return if (neg) 0L - v else v
}
fun kxParseDouble(s: String): Double {
    var i = 0; var neg = false
    if (s.length > 0 && s[0] == '-') { neg = true; i = 1 }
    var v = 0.0; var digits = 0
    while (i < s.length && s[i] >= '0' && s[i] <= '9') { v = v * 10.0 + (s[i] - '0').toDouble(); i++; digits++ }
    if (i < s.length && s[i] == '.') {
        i++
        var scale = 0.1
        while (i < s.length && s[i] >= '0' && s[i] <= '9') { v += (s[i] - '0').toDouble() * scale; scale = scale / 10.0; i++; digits++ }
    }
    if (digits == 0) throw SerializationException("not a number: " + s)
    if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
        i++
        var eneg = false
        if (i < s.length && (s[i] == '-' || s[i] == '+')) { eneg = s[i] == '-'; i++ }
        var e = 0
        while (i < s.length && s[i] >= '0' && s[i] <= '9') { e = e * 10 + (s[i] - '0'); i++ }
        for (k in 0 until e) v = if (eneg) v / 10.0 else v * 10.0
    }
    if (i != s.length) throw SerializationException("not a number: " + s)
    return if (neg) 0.0 - v else v
}
class JsonPrimitive(val content: String, val isString: Boolean) : JsonElement {
    override fun render(sb: StringBuilder) { if (isString) { kxJsonQuote(content, sb); return }; sb.append(content) }
    override fun toString(): String { val sb = StringBuilder(); render(sb); return sb.toString() }
    val isNull: Boolean get() = !isString && content == "null"
    val int: Int get() { val v = kxParseLong(content); if (v < -2147483648L || v > 2147483647L) throw SerializationException("not an Int: " + content); return v.toInt() }
    val long: Long get() = kxParseLong(content)
    val double: Double get() = kxParseDouble(content)
    val boolean: Boolean get() = if (content == "true") true else if (content == "false") false else throw SerializationException("not a boolean: " + content)
}
val JsonNull: JsonPrimitive = JsonPrimitive("null", false)
class JsonArray(val items: List<JsonElement>) : JsonElement {
    val size: Int get() = items.size
    fun get(i: Int): JsonElement = items[i]
    override fun render(sb: StringBuilder) {
        sb.append('[')
        for (i in 0 until items.size) { if (i > 0) sb.append(','); items[i].render(sb) }
        sb.append(']')
    }
    override fun toString(): String { val sb = StringBuilder(); render(sb); return sb.toString() }
}
class JsonObject(val keys: List<String>, val values: List<JsonElement>) : JsonElement {
    val size: Int get() = keys.size
    fun get(key: String): JsonElement? {
        var i = keys.size - 1
        while (i >= 0) { if (keys[i] == key) return values[i]; i-- }
        return null
    }
    fun containsKey(key: String): Boolean = get(key) != null
    override fun render(sb: StringBuilder) {
        sb.append('{')
        for (i in 0 until keys.size) { if (i > 0) sb.append(','); kxJsonQuote(keys[i], sb); sb.append(':'); values[i].render(sb) }
        sb.append('}')
    }
    override fun toString(): String { val sb = StringBuilder(); render(sb); return sb.toString() }
}
class JsonObjectBuilder {
    val keys = ArrayList<String>()
    val values = ArrayList<JsonElement>()
    fun put(key: String, v: JsonElement) { keys.add(key); values.add(v) }
    fun build(): JsonObject = JsonObject(keys, values)
}
class KxJsonParser(val s: String) {
    var i = 0
    fun fail(msg: String): SerializationException = SerializationException("Unexpected JSON token at offset " + i + ": " + msg)
    fun ws() { while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\t' || s[i] == '\r')) i++ }
    fun expect(c: Char) { ws(); if (i >= s.length || s[i] != c) throw fail("expected '" + c + "'"); i++ }
    fun str(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            if (i >= s.length) throw fail("unterminated string")
            val c = s[i]; i++
            if (c == '"') break
            if (c == '\\') {
                if (i >= s.length) throw fail("bad escape")
                val e = s[i]; i++
                if (e == 'n') sb.append('\n') else if (e == 't') sb.append('\t') else if (e == 'r') sb.append('\r')
                else if (e == 'u') {
                    if (i + 4 > s.length) throw fail("bad unicode escape")
                    var code = 0
                    for (k in 0 until 4) {
                        val h = s[i + k]
                        val d = if (h >= '0' && h <= '9') h - '0' else if (h >= 'a' && h <= 'f') h - 'a' + 10 else if (h >= 'A' && h <= 'F') h - 'A' + 10 else throw fail("bad hex digit")
                        code = code * 16 + d
                    }
                    i += 4
                    sb.append(code.toChar())
                } else sb.append(e)
            } else sb.append(c)
        }
        return sb.toString()
    }
    fun value(): JsonElement {
        ws()
        if (i >= s.length) throw fail("unexpected end of input")
        val c = s[i]
        if (c == '{') {
            i++
            val b = JsonObjectBuilder()
            ws()
            if (i < s.length && s[i] == '}') { i++; return b.build() }
            while (true) {
                val k = str(); expect(':'); b.put(k, value()); ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                expect('}'); return b.build()
            }
        }
        if (c == '[') {
            i++
            val xs = ArrayList<JsonElement>()
            ws()
            if (i < s.length && s[i] == ']') { i++; return JsonArray(xs) }
            while (true) {
                xs.add(value()); ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                expect(']'); return JsonArray(xs)
            }
        }
        if (c == '"') return JsonPrimitive(str(), true)
        val lb = StringBuilder()
        while (i < s.length && (s[i] == '-' || s[i] == '+' || s[i] == '.' || (s[i] >= '0' && s[i] <= '9') || (s[i] >= 'a' && s[i] <= 'z') || s[i] == 'E')) { lb.append(s[i]); i++ }
        if (lb.length == 0) throw fail("unexpected character '" + c + "'")
        val lit = lb.toString()
        if (lit == "true" || lit == "false" || lit == "null") return JsonPrimitive(lit, false)
        if (lit[0] == '-' || (lit[0] >= '0' && lit[0] <= '9')) return JsonPrimitive(lit, false)
        throw fail("unexpected literal '" + lit + "'")
    }
    fun parse(): JsonElement { val v = value(); ws(); if (i != s.length) throw fail("trailing input"); return v }
}
interface KSerializer<T> {
    fun serialize(value: T): JsonElement
    fun deserialize(element: JsonElement): T
}
object Json {
    fun parseToJsonElement(s: String): JsonElement = KxJsonParser(s).parse()
    fun <T> encodeToString(serializer: KSerializer<T>, value: T): String = serializer.serialize(value).toString()
    fun <T> decodeFromString(serializer: KSerializer<T>, s: String): T { val e = KxJsonParser(s).parse(); return serializer.deserialize(e) }
    fun <T> encodeToJsonElement(serializer: KSerializer<T>, value: T): JsonElement = serializer.serialize(value)
    fun <T> decodeFromJsonElement(serializer: KSerializer<T>, e: JsonElement): T = serializer.deserialize(e)
}
fun kxPrim(e: JsonElement?, what: String): JsonPrimitive {
    if (e == null) throw SerializationException("Field '" + what + "' is required, but it was missing")
    if (e is JsonPrimitive) return e
    throw SerializationException("Field '" + what + "': expected a JSON primitive")
}
fun kxObj(e: JsonElement, what: String): JsonObject {
    if (e is JsonObject) return e
    throw SerializationException("Expected a JSON object for " + what)
}
fun kxReq(e: JsonElement?, what: String): JsonElement {
    if (e == null) throw SerializationException("Field '" + what + "' is required, but it was missing")
    return e
}
fun kxUnknownKey(k: String): SerializationException = SerializationException("Encountered an unknown key '" + k + "'")
fun kxTyped(type: String, e: JsonElement): JsonElement {
    val o = kxObj(e, type); val b = JsonObjectBuilder()
    b.put("type", JsonPrimitive(type, true))
    for (i in 0 until o.size) b.put(o.keys[i], o.values[i])
    return b.build()
}
fun kxUntyped(o: JsonObject): JsonElement {
    val b = JsonObjectBuilder()
    for (i in 0 until o.size) if (o.keys[i] != "type") b.put(o.keys[i], o.values[i])
    return b.build()
}
fun kxArr(e: JsonElement?, what: String): JsonArray {
    if (e == null) throw SerializationException("Field '" + what + "' is required, but it was missing")
    if (e is JsonArray) return e
    throw SerializationException("Field '" + what + "': expected a JSON array")
}
"""

val COROUTINES_USE = Regex("""\brunBlocking\b|\bcoroutineScope\b|\bChannel<|\bflow(Of)?\s*[<{(]|\bsuspend\b|\bkotlin\.coroutines\b|\bContinuation\b|\bsupervisorScope\b|\bCoroutineExceptionHandler\b|\bkotlinx\.coroutines\.sync\b""")
val SYNC_USE = Regex("""\bkotlinx\.coroutines\.sync\b""")
val CLOSEABLE_USE = Regex("""\bAutoCloseable\b""")
val SERIALIZATION_USE = Regex("""@Serializable|\bJson\.|\bKSerializer\b|\bJson(Element|Object|Array|Primitive|Null)\b""")
/** A declaration with annotations: the annotations, the modifiers, the keyword and the name. */
private val ANNOTATED_DECL = Regex("""((?:@\w+(?:\s*\([^()]*\))?\s+)+)((?:(?:public|internal|private|data|sealed|open|abstract|final|value|enum)\s+)*)(class|interface|object)\s+(\w+)""")
private val SERIALIZABLE_MARK = Regex("""@Serializable(?!\w|\s*\()""")
private val SERIAL_NAME = Regex("""@SerialName\(\s*"([^"]*)"\s*\)""")
private val PACKAGE_NAME = Regex("""(?m)^\s*package\s+([\w.]+)""")

/** `@SerialName`s of the entries of `enum class name` in [src], by entry name. */
private fun enumSerialNames(src: String, name: String, entries: List<String>): Map<String, String> {
    val at = Regex("""\benum\s+class\s+$name\b""").find(src)?.range?.last ?: return emptyMap()
    val open = src.indexOf("{", at); if (open < 0) return emptyMap()
    var d = 0; var i = open
    while (i < src.length) { when (src[i]) { '{' -> d++; '}' -> d--; '"' -> { i++; while (i < src.length && src[i] != '"') { if (src[i] == '\\') i++; i++ } } }; if (d == 0) break; i++ }
    return Regex("""@SerialName\(\s*"([^"]*)"\s*\)\s*(\w+)""").findAll(src.substring(open, minOf(i, src.length))).filter { it.groupValues[2] in entries }
        .associate { it.groupValues[2] to it.groupValues[1] }
}

/** The primary-constructor parameter list text of `class name(...)` in [src] (null if none). */
private fun ctorText(src: String, name: String): String? {
    val m = Regex("""\bclass\s+$name\s*\(""").find(src) ?: return null
    var d = 1; var i = m.range.last + 1; val st = i
    while (i < src.length && d > 0) { when (src[i]) { '(' -> d++; ')' -> d-- ; '"' -> { i++; while (i < src.length && src[i] != '"') { if (src[i] == '\\') i++; i++ } } }; i++ }
    return src.substring(st, i - 1)
}
/** Splits [s] at top-level commas (outside (), <>, [], {} and strings). */
private fun splitTop(s: String): List<String> {
    val out = ArrayList<String>(); var d = 0; var st = 0; var i = 0
    while (i < s.length) {
        when (s[i]) { '(', '<', '[', '{' -> d++; ')', '>', ']', '}' -> d--; '"' -> { i++; while (i < s.length && s[i] != '"') { if (s[i] == '\\') i++; i++ } }; ',' -> if (d == 0) { out.add(s.substring(st, i)); st = i + 1 } }
        i++
    }
    if (s.substring(st).isNotBlank()) out.add(s.substring(st))
    return out
}

/**
 * The kotlinx.serialization plugin: for every `@Serializable class X` generates `class X_KxSerializer : KSerializer<X>`
 * with a singleton `X_kxSerializer` (JSON object with the primary-constructor properties in order), returned as source
 * text to append, and rewrites the program's tokens: `X.serializer()` -> `X_kxSerializer`, `decodeFromString<X>(` ->
 * `decodeFromString(X_kxSerializer, ` and the same for `encodeToString`. Token rewrites keep the line numbers of user
 * code and leave string literals alone. Null when the program declares no @Serializable class.
 *
 * As in kotlinx.serialization's default `Json`, a property equal to its default value is not written, and decoding
 * rejects keys the class does not have.
 */
fun withSerializable(src: String, toks: List<Tok>): Pair<List<Tok>, String>? {
    val decls = ANNOTATED_DECL.findAll(src).filter { SERIALIZABLE_MARK.containsMatchIn(it.groupValues[1]) }.toList()
    if (decls.isEmpty()) return null
    fun modified(m: MatchResult, mod: String) = Regex("""\b$mod\b""").containsMatchIn(m.groupValues[2])
    val prog = Parser(toks).program()
    // The annotation is found in the text; a match inside a string literal names no declared class and is ignored.
    val classOf = prog.classes.associateBy { it.name }; val ifaceOf = prog.ifaces.associateBy { it.name }
    val byName = decls.associateBy { it.groupValues[4] }.filterKeys { it in classOf || it in ifaceOf }
    if (byName.isEmpty()) return null
    val enums = byName.keys.filter { modified(byName.getValue(it), "enum") }
    val sealedNames = byName.keys.filter { modified(byName.getValue(it), "sealed") }
    val names = byName.keys.filter { it !in enums }
    val enumNames = enums.associateWith { n -> enumSerialNames(src, n, classOf.getValue(n).enumEntries.orEmpty().map { it.first }) }
    val pkg = PACKAGE_NAME.find(src)?.groupValues?.get(1)?.let { "$it." } ?: ""
    fun qualified(n: String): String = NestedClasses.outer[n]?.let { qualified(it) + "." + n } ?: n
    fun serialName(n: String) = byName[n]?.let { SERIAL_NAME.find(it.groupValues[1])?.groupValues?.get(1) } ?: (pkg + qualified(n))
    fun ancestors(n: String): Set<String> {
        val seen = LinkedHashSet<String>(); val todo = ArrayList(classOf[n]?.supers ?: ifaceOf[n]?.supers ?: emptyList())
        while (todo.isNotEmpty()) { val x = todo.removeAt(todo.size - 1); if (seen.add(x)) todo.addAll(classOf[x]?.supers ?: ifaceOf[x]?.supers ?: emptyList()) }
        return seen
    }
    val gen = StringBuilder()
    var n = 0
    fun ty(t: TypeRef): String = t.name + (if (t.args.isEmpty()) "" else t.args.joinToString(", ", "<", ">") { ty(it) }) + (if (t.nullable) "?" else "")
    fun nonNull(t: TypeRef) = TypeRef(t.name, t.args, false)
    // JSON object keys are strings, so other key types are written as their text.
    fun encKey(t: TypeRef): String = when {
        t.nullable -> throw CompileError("@Serializable: unsupported map key type ${ty(t)}")
        t.name == "String" -> "k"
        t.name == "Int" || t.name == "Long" -> "\"\" + k"
        else -> throw CompileError("@Serializable: unsupported map key type ${ty(t)}")
    }
    fun enc(t: TypeRef, v: String): String {
        if (t.nullable) {
            val f = "kxEnc_${n++}"
            gen.append("fun $f(v: ${ty(t)}): JsonElement { if (v == null) return JsonNull; return ${enc(nonNull(t), "v!!")} }\n")
            return "$f($v)"
        }
        return when (t.name) {
            "Int", "Long", "Double", "Boolean" -> "JsonPrimitive(\"\" + $v, false)"
            "String" -> "JsonPrimitive($v, true)"
            "List", "MutableList", "ArrayList" -> {
                val f = "kxEnc_${n++}"
                gen.append("fun $f(v: ${ty(t)}): JsonElement { val r = ArrayList<JsonElement>(); for (x in v) r.add(${enc(t.args.single(), "x")}); return JsonArray(r) }\n")
                "$f($v)"
            }
            "Map", "MutableMap", "HashMap", "LinkedHashMap" -> {
                val f = "kxEnc_${n++}"
                gen.append("fun $f(v: ${ty(t)}): JsonElement { val b = JsonObjectBuilder(); for ((k, x) in v) b.put(${encKey(t.args[0])}, ${enc(t.args[1], "x")}); return b.build() }\n")
                "$f($v)"
            }
            in names -> "${t.name}_kxSerializer.serialize($v)"
            in enums -> if (enumNames.getValue(t.name).isEmpty()) "JsonPrimitive($v.name, true)" else "JsonPrimitive(kxEnumName_${t.name}($v), true)"
            else -> throw CompileError("@Serializable: unsupported property type ${ty(t)}")
        }
    }
    fun dec(t: TypeRef, e: String, what: String): String {
        if (t.nullable) {
            val f = "kxDec_${n++}"
            gen.append("fun $f(e: JsonElement?): ${ty(t)} { if (e == null) return null; if (e is JsonPrimitive && e.isNull) return null; return ${dec(nonNull(t), "e", what)} }\n")
            return "$f($e)"
        }
        return when (t.name) {
            "Int" -> "kxPrim($e, \"$what\").int"
            "Long" -> "kxPrim($e, \"$what\").long"
            "Double" -> "kxPrim($e, \"$what\").double"
            "Boolean" -> "kxPrim($e, \"$what\").boolean"
            "String" -> "kxPrim($e, \"$what\").content"
            "List", "MutableList", "ArrayList" -> {
                val f = "kxDec_${n++}"
                val el = t.args.single()
                gen.append("fun $f(a: JsonArray): ArrayList<${ty(el)}> { val r = ArrayList<${ty(el)}>(); for (i in 0 until a.size) r.add(${dec(el, "a.get(i)", what)}); return r }\n")
                "$f(kxArr($e, \"$what\"))"
            }
            "Map", "MutableMap", "HashMap", "LinkedHashMap" -> {
                val f = "kxDec_${n++}"
                val key = dec(t.args[0], "JsonPrimitive(o.keys[i], true)", what)
                val made = "LinkedHashMap<${ty(t.args[0])}, ${ty(t.args[1])}>"
                gen.append("fun $f(o: JsonObject): $made { val r = $made(); for (i in 0 until o.size) r[$key] = ${dec(t.args[1], "o.values[i]", what)}; return r }\n")
                "$f(kxObj(kxReq($e, \"$what\"), \"$what\"))"
            }
            in names -> {
                val f = "kxDec_${n++}"
                gen.append("fun $f(e: JsonElement?): ${t.name} { val r = kxReq(e, \"$what\"); return ${t.name}_kxSerializer.deserialize(r) }\n")
                "$f($e)"
            }
            in enums -> {
                val f = "kxDec_${n++}"
                gen.append("fun $f(s: String): ${t.name} { for (x in ${t.name}.values()) if (${if (enumNames.getValue(t.name).isEmpty()) "x.name" else "kxEnumName_${t.name}(x)"} == s) return x; throw SerializationException(\"${t.name} does not contain element with name '\" + s + \"'\") }\n")
                "$f(kxPrim($e, \"$what\").content)"
            }
            else -> throw CompileError("@Serializable: unsupported property type ${ty(t)}")
        }
    }
    for ((e, renamed) in enumNames) if (renamed.isNotEmpty())
        gen.append("fun kxEnumName_$e(v: $e): String { " + renamed.entries.joinToString("") { (k, v) -> "if (v.name == \"$k\") return \"$v\"; " } + "return v.name }\n")
    fun serializer(name: String, encode: String, decode: String) {
        gen.append("class ${name}_KxSerializer : KSerializer<$name> {\n" +
            "    override fun serialize(value: $name): JsonElement { $encode }\n" +
            "    override fun deserialize(element: JsonElement): $name { $decode }\n}\n")
        gen.append("val ${name}_kxSerializer: KSerializer<$name> = ${name}_KxSerializer()\n")
    }
    for (name in names) {
        if (name in sealedNames) {
            // Subclasses before their superclasses, so that `is` finds the exact class.
            val subs = classOf.keys.filter { name in ancestors(it) && it !in sealedNames && !it.startsWith("\$") }.sortedByDescending { ancestors(it).size }
            subs.firstOrNull { it !in names }?.let { throw CompileError("@Serializable: subclass $it of sealed $name must be @Serializable too") }
            subs.groupBy { serialName(it) }.values.firstOrNull { it.size > 1 }?.let { throw CompileError("@Serializable: subclasses ${it.joinToString(", ")} of $name have the same serial name") }
            serializer(name,
                subs.joinToString("") { "if (value is $it) return kxTyped(\"${serialName(it)}\", ${it}_kxSerializer.serialize(value)); " } +
                    "throw SerializationException(\"unknown subclass of $name\")",
                "val o = kxObj(element, \"$name\"); val t = kxPrim(o.get(\"type\"), \"type\").content; " +
                    subs.joinToString("") { "if (t == \"${serialName(it)}\") return ${it}_kxSerializer.deserialize(kxUntyped(o)); " } +
                    "throw SerializationException(\"Serializer for subclass '\" + t + \"' is not found in the polymorphic scope of '$name'\")")
            continue
        }
        val c = classOf[name] ?: throw CompileError("@Serializable: interface $name must be sealed")
        val ps = c.ctorParams
        // State outside the constructor would be lost silently.
        for (k in listOf(name) + ancestors(name)) (classOf[k] ?: continue).let { d -> d.fields.firstOrNull { f -> !f.name.startsWith("\$") && (k != name || ps.none { it.name == f.name }) && !(byName[name]!!.groupValues[3] == "object" && k == name) }
            ?.let { throw CompileError("@Serializable class $name: property $k.${it.name} is not a primary constructor property of $name, which is not supported") } }
        // `@SerialName("x")` on a property and `= default` values, read from the constructor's source text.
        val texts = ctorText(src, name)?.let { splitTop(it) } ?: emptyList()
        fun textOf(pn: String) = texts.firstOrNull { Regex("""(?:\bva[lr]\s+)?\b$pn\s*:""").containsMatchIn(it) }
        fun key(pn: String) = textOf(pn)?.let { SERIAL_NAME.find(it)?.groupValues?.get(1) } ?: pn
        fun default(pn: String): String? = textOf(pn)?.let { t -> var d = 0; var at = -1
            for ((i, ch) in t.withIndex()) { when (ch) { '(', '<', '[', '{' -> d++; ')', '>', ']', '}' -> d--; '=' -> if (d == 0 && at < 0) at = i } }
            if (at < 0) null else t.substring(at + 1).trim() }
        val defaults = ps.map { default(it.name) }
        // A default may use the parameters before it: they are locals of the same names.
        val used = ps.indices.filter { i -> defaults.any { d -> d != null && Regex("""\b${ps[i].name}\b""").containsMatchIn(d) } }.toSet()
        val encs = ps.indices.joinToString("") { i ->
            val p = ps[i]; val put = "kxB.put(\"${key(p.name)}\", ${enc(p.type, "value." + p.name)}); "
            (if (i in used) "val ${p.name}: ${ty(p.type)} = value.${p.name}; " else "") +
                (defaults[i]?.let { "val kxD$i: ${ty(p.type)} = $it; if (value.${p.name} != kxD$i) $put" } ?: put) }
        // Decoded into locals first: a throwing decoder inside a constructor argument list would leak the
        // already evaluated arguments. A missing key takes the property's default.
        fun local(i: Int) = if (i in used) ps[i].name else "kxP$i"
        val decs = ps.indices.joinToString("") { i ->
            val p = ps[i]; val k = key(p.name); val d = defaults[i]; val v = dec(p.type, "kxO.get(\"$k\")", k)
            "val ${local(i)}: ${ty(p.type)} = " + (if (d == null) "$v; " else "if (kxO.get(\"$k\") == null) ($d) else $v; ") }
        val known = if (ps.isEmpty()) "throw kxUnknownKey(k)" else "if (" + ps.joinToString(" && ") { "k != \"${key(it.name)}\"" } + ") throw kxUnknownKey(k)"
        val made = if (byName.getValue(name).groupValues[3] == "object") name else "$name(${ps.indices.joinToString(", ") { local(it) }})"
        serializer(name, "val kxB = JsonObjectBuilder(); ${encs}return kxB.build()",
            "val kxO = kxObj(element, \"$name\"); for (k in kxO.keys) { $known }; ${decs}return $made")
    }
    return rewriteSerializerRefs(toks, names.toSet()) to gen.toString()
}

/**
 * `X.serializer()` -> `X_kxSerializer`; `decodeFromString<X>(` / `encodeToString<X>(` -> `...(X_kxSerializer, `.
 * `X` may be qualified (`Outer.X`): nested classes are known by their simple names.
 */
private fun rewriteSerializerRefs(toks: List<Tok>, names: Set<String>): List<Tok> {
    fun op(i: Int, s: String) = i < toks.size && toks[i].k == K.OP && toks[i].s == s
    fun id(i: Int, s: String) = i < toks.size && toks[i].k == K.ID && toks[i].s == s
    /** The index of the last name of the class reference `A.B.X` at [i], or -1 if it is not one of [names]. */
    fun classRef(i: Int): Int {
        if (i >= toks.size || toks[i].k != K.ID) return -1
        var j = i
        while (op(j + 1, ".") && j + 2 < toks.size && toks[j + 2].k == K.ID && toks[j + 2].s != "serializer") j += 2
        return if (toks[j].s in names) j else -1
    }
    val out = ArrayList<Tok>(toks.size)
    var i = 0
    while (i < toks.size) {
        val t = toks[i]
        val c = if (i > 0 && (op(i - 1, "::") || op(i - 1, "."))) -1 else classRef(i)
        if (c >= 0 && op(c + 1, ".") && id(c + 2, "serializer") && op(c + 3, "(") && op(c + 4, ")")) {
            out.add(Tok(K.ID, "${toks[c].s}_kxSerializer", t.line)); i = c + 5; continue
        }
        if ((id(i, "decodeFromString") || id(i, "encodeToString")) && op(i + 1, "<")) {
            val x = classRef(i + 2)
            if (x >= 0 && op(x + 1, ">") && op(x + 2, "(")) {
                val l = toks[x].line
                out.add(t); out.add(Tok(K.OP, "(", l)); out.add(Tok(K.ID, "${toks[x].s}_kxSerializer", l)); out.add(Tok(K.OP, ",", l))
                i = x + 3; continue
            }
        }
        out.add(t); i++
    }
    return out
}

/**
 * kotlinx.coroutines on CPS: every suspend function and suspend lambda is an LLVM coroutine (state machine with a
 * heap frame, NativeBackend.genCoroutine); `kxCoSuspend()` is the primitive suspension point, `kxCoStart` /
 * `kxCoResume` / `kxCoDestroy` drive a job's root coroutine from the single-threaded scheduler.
 */
val KOTLINX_COROUTINES = """
open class CancellationException(message: String) : IllegalStateException(message)
class TimeoutCancellationException(message: String) : CancellationException(message)
class ClosedReceiveChannelException(message: String) : IllegalStateException(message)
object KxSched {
    // For selectUnbiased: a linear congruential generator with a fixed seed, so runs are repeatable like the clock.
    var seed = 1L
    fun random(bound: Int): Int {
        seed = seed * 6364136223846793005L + 1442695040888963407L
        return ((seed ushr 33) % bound.toLong()).toInt()
    }
    // Ready queue: a ring buffer (capacity a power of two); Job.queued keeps a job in it at most once.
    var ready = ArrayList<Job?>()
    var readyHead = 0
    var readySize = 0
    // Timers: a binary min-heap on (wakeAt, seq), seq keeping equal wake times FIFO. An entry is live while its
    // job's timerSeq still equals the entry's seq; dropped timers are discarded lazily when they surface.
    val heapJob = ArrayList<Job>()
    val heapAt = ArrayList<Long>()
    val heapSeq = ArrayList<Long>()
    var timerCount = 0
    var timerSeq = 0L
    // Started, unfinished jobs (in start order): cancelled and drained when runBlocking cannot make progress.
    // A finished job leaves a null slot (Job.liveIdx); slots are compacted only when a job is added.
    val live = ArrayList<Job?>()
    var liveCount = 0
    var current: Job? = null
    var now = 0L
    fun wake(j: Job) {
        if (j.queued) return
        j.queued = true
        if (readySize == ready.size) {
            val cap = if (ready.size == 0) 16 else ready.size * 2
            val nr = ArrayList<Job?>(cap)
            var i = 0
            while (i < cap) { nr.add(if (i < readySize) ready[(readyHead + i) and (ready.size - 1)] else null); i++ }
            ready = nr
            readyHead = 0
        }
        ready[(readyHead + readySize) and (ready.size - 1)] = j
        readySize++
    }
    fun popReady(): Job {
        val j = ready[readyHead]!!
        ready[readyHead] = null
        readyHead = (readyHead + 1) and (ready.size - 1)
        readySize--
        j.queued = false
        return j
    }
    fun wakeAll(ws: ArrayList<Job>) {
        for (w in ws) wake(w)
        while (ws.size > 0) ws.removeAt(ws.size - 1)
    }
    private fun heapLess(a: Int, b: Int): Boolean =
        heapAt[a] < heapAt[b] || (heapAt[a] == heapAt[b] && heapSeq[a] < heapSeq[b])
    private fun heapSwap(a: Int, b: Int) {
        val j = heapJob[a]; heapJob[a] = heapJob[b]; heapJob[b] = j
        val t = heapAt[a]; heapAt[a] = heapAt[b]; heapAt[b] = t
        val q = heapSeq[a]; heapSeq[a] = heapSeq[b]; heapSeq[b] = q
    }
    private fun heapPush(j: Job, at: Long, seq: Long) {
        heapJob.add(j); heapAt.add(at); heapSeq.add(seq)
        var i = heapJob.size - 1
        while (i > 0) { val p = (i - 1) / 2; if (!heapLess(i, p)) break; heapSwap(i, p); i = p }
    }
    private fun heapPopMin() {
        val last = heapJob.size - 1
        heapSwap(0, last)
        heapJob.removeAt(last); heapAt.removeAt(last); heapSeq.removeAt(last)
        var i = 0
        val n = heapJob.size
        while (true) {
            val l = 2 * i + 1
            if (l >= n) break
            var m = l
            if (l + 1 < n && heapLess(l + 1, l)) m = l + 1
            if (!heapLess(m, i)) break
            heapSwap(i, m); i = m
        }
    }
    private fun heapClear() {
        while (heapJob.size > 0) { val last = heapJob.size - 1; heapJob.removeAt(last); heapAt.removeAt(last); heapSeq.removeAt(last) }
    }
    fun addTimer(j: Job) {
        if (j.timerSeq >= 0L) timerCount--
        j.timerSeq = timerSeq
        timerSeq++
        timerCount++
        heapPush(j, j.wakeAt, j.timerSeq)
        // Mostly dropped entries: rebuild from the live ones so the heap stays proportional to the pending timers.
        if (heapJob.size > 64 && heapJob.size > 4 * timerCount) {
            val js = ArrayList<Job>(); val ats = ArrayList<Long>(); val sqs = ArrayList<Long>()
            var i = 0
            while (i < heapJob.size) { if (heapJob[i].timerSeq == heapSeq[i]) { js.add(heapJob[i]); ats.add(heapAt[i]); sqs.add(heapSeq[i]) }; i++ }
            heapClear()
            i = 0
            while (i < js.size) { heapPush(js[i], ats[i], sqs[i]); i++ }
        }
    }
    fun dropTimer(j: Job) {
        if (j.timerSeq < 0L) return
        j.timerSeq = -1L
        timerCount--
        if (timerCount == 0) heapClear()
    }
    fun hasTimer(): Boolean = timerCount > 0
    // The earliest pending timer (removed from the heap); the caller checks hasTimer() first.
    fun popTimer(): Job {
        while (true) {
            val j = heapJob[0]
            val seq = heapSeq[0]
            heapPopMin()
            if (j.timerSeq == seq) {
                j.timerSeq = -1L
                timerCount--
                if (timerCount == 0) heapClear()
                return j
            }
        }
    }
    fun addLive(j: Job) {
        if (live.size >= 32 && live.size >= 2 * liveCount) {
            var w = 0
            var i = 0
            while (i < live.size) { val x = live[i]; if (x != null) { live[w] = x; x.liveIdx = w; w++ }; i++ }
            while (live.size > w) live.removeAt(live.size - 1)
        }
        j.liveIdx = live.size
        live.add(j)
        liveCount++
    }
    fun dropLive(j: Job) {
        val i = j.liveIdx
        if (i < 0) return
        live[i] = null
        j.liveIdx = -1
        liveCount--
        if (liveCount == 0) while (live.size > 0) live.removeAt(live.size - 1)
    }
    fun isReady(j: Job): Boolean = j.queued
    // Resumes a suspended job so its suspension point can observe a cancellation.
    fun poke(j: Job) {
        if (current === j || j.isCompleted) return
        dropTimer(j)
        wake(j)
    }
    // Cancels every live job that is not running (start order; jobs cancelled meanwhile only leave null slots).
    fun cancelLive() {
        var i = 0
        while (i < live.size) { val j = live[i]; if (j != null && !j.running) j.cancel(); i++ }
    }
    // A nested runBlocking runs this loop inside a running job; that job is parked until the inner loop returns.
    // On a deadlock every live job is cancelled (so suspended coroutines unwind and free their frames), then it throws.
    fun runUntil(root: Job) {
        val parked = ArrayList<Job>()
        var deadlock = false
        while (!root.isCompleted) {
            if (readySize > 0) { val j = popReady(); if (j.running) parked.add(j) else j.step() }
            else if (hasTimer()) { val j = popTimer(); if (j.wakeAt > now) now = j.wakeAt; if (j.running) parked.add(j) else j.step() }
            else if (!deadlock) {
                deadlock = true
                cancelLive()
                root.cancel()
            }
            else throw IllegalStateException("runBlocking: coroutines cannot be cancelled")
        }
        for (p in parked) wake(p)
        if (deadlock) throw IllegalStateException("runBlocking: deadlock, no coroutine can make progress")
    }
    // After the outermost runBlocking: detached jobs still pending are cancelled and unwound (frames freed).
    fun drainDetached() {
        var rounds = 0
        while (liveCount > 0 && rounds < 1000) {
            cancelLive()
            while (readySize > 0) popReady().step()
            while (hasTimer()) popTimer().step()
            rounds++
        }
    }
    fun me(): Job {
        val c = current
        if (c == null) throw IllegalStateException("suspend function called outside a coroutine")
        return c
    }
}
// Every suspension goes through here: a cancelled job (or one inside a failed scope) resumes with CancellationException.
suspend fun kxSuspend() {
    kxCoSuspend()
    val j = KxSched.me()
    if (j.cancelling()) throw CancellationException("Job was cancelled")
}
open class Job(body0: suspend () -> Unit) {
    var body: suspend () -> Unit = body0
    var handle = 0L
    var started = false
    var running = false
    var isCompleted = false
    var isCancelled = false
    var wakeAt = 0L
    // Scheduler bookkeeping: in the ready queue, the live timer entry (-1: none), the slot in KxSched.live
    // (-1: none), and the job this one is registered to join (so a re-suspension does not register it twice).
    var queued = false
    var timerSeq = -1L
    var liveIdx = -1
    var joinTarget: Job? = null
    var scope: CoroutineScope? = null
    // Scopes this job is executing (its own, then nested coroutineScope blocks).
    val scopes = ArrayList<CoroutineScope>()
    val waiters = ArrayList<Job>()
    // Jobs suspended in a select that waits for this one.
    val selectors = ArrayList<Job>()
    val isActive: Boolean get() = !isCompleted && !isCancelled
    fun cancelling(): Boolean {
        if (isCancelled) return true
        for (s in scopes) if (s.failure != null) return true
        return false
    }
    fun step() {
        if (isCompleted || running) return
        if (handle == 0L) { started = true; handle = kxCoStart(body); KxSched.addLive(this) }
        val prev = KxSched.current
        KxSched.current = this
        running = true
        val done = kxCoResume(handle)
        running = false
        KxSched.current = prev
        if (done) { kxCoDestroy(handle); handle = 0L; finish() }
    }
    fun finish() {
        isCompleted = true
        body = {}
        scope = null
        while (scopes.size > 0) scopes.removeAt(scopes.size - 1)
        KxSched.dropLive(this)
        // A waiter that gave up joining (cancelled) left a stale entry: only current joiners are woken.
        for (w in waiters) if (w.joinTarget === this) { w.joinTarget = null; KxSched.wake(w) }
        while (waiters.size > 0) waiters.removeAt(waiters.size - 1)
        KxSched.wakeAll(selectors)
    }
    fun cancel() {
        if (isCompleted || isCancelled) return
        isCancelled = true
        val sc = scope
        if (sc != null) for (c in sc.children) c.cancel()
        if (!started) { finish(); return }
        KxSched.poke(this)
    }
    // The joiner registers once per join (a spurious resume does not add it again) and unregisters when it leaves.
    suspend fun join() {
        val me = KxSched.me()
        try {
            while (!isCompleted) {
                if (me.joinTarget !== this) { waiters.add(me); me.joinTarget = this }
                kxSuspend()
            }
        } finally { if (me.joinTarget === this) me.joinTarget = null }
    }
    // Waits without observing cancellation (a cancelled parent still waits for its children to unwind).
    suspend fun joinQuiet() {
        val me = KxSched.me()
        while (!isCompleted) {
            if (me.joinTarget !== this) { waiters.add(me); me.joinTarget = this }
            kxCoSuspend()
        }
        if (me.joinTarget === this) me.joinTarget = null
    }
}
fun <T> kxUnchecked(x: T?): T = x as T
class Deferred<T>(val compute: suspend () -> T) {
    var result: T? = null
    var hasResult = false
    var failure: Throwable? = null
    val job: Job = Job { try { result = compute(); hasResult = true } catch (e: CancellationException) { } catch (e: Throwable) { failure = e } }
    val isCompleted: Boolean get() = job.isCompleted
    suspend fun await(): T {
        job.join()
        val f = failure
        if (f != null) throw f
        if (!hasResult) throw CancellationException("Deferred was cancelled")
        // hasResult, not `result != null`, says the value is there: T itself may be nullable (`async<String?> { null }`).
        // Generic instances do not track nullability (Deferred<String?> is Deferred${'$'}String), so the value goes through
        // an unchecked cast to an unbounded type parameter, which lets a null pass.
        return kxUnchecked(result)
    }
    fun cancel() { job.cancel() }
}
open class CoroutineScope {
    val children = ArrayList<Job>()
    var failure: Throwable? = null
    var owner: Job? = null
    // supervisorScope: a failed child does not fail the scope; its exception goes to the handler instead.
    var supervisor = false
    var handler: CoroutineExceptionHandler? = null
    suspend fun yield() { kxYield() }
    val isActive: Boolean get() { val c = KxSched.current; return c == null || !c.cancelling() }
    fun ensureActive() { val c = KxSched.current; if (c != null && c.cancelling()) throw CancellationException("Job was cancelled") }
    // A child failed (or the body threw): the first failure wins; siblings and the scope's body are cancelled.
    fun fail(e: Throwable) {
        if (failure == null) failure = e
        cancelChildren()
        val o = owner
        if (o != null) KxSched.poke(o)
    }
    fun launch(context: CoroutineContext = EmptyCoroutineContext, block: suspend CoroutineScope.() -> Unit): Job {
        val child = CoroutineScope()
        return kxLaunch(child, context) { block(child) }
    }
    // Starts body as a child job that runs in the given (new) scope.
    fun kxLaunch(child: CoroutineScope, context: CoroutineContext, body: suspend () -> Unit): Job {
        val parent = this
        val h = kxHandlerOf(context)
        child.handler = if (h != null) h else handler
        // launch(SupervisorJob()): not a child for failure purposes, its exception goes to the handler.
        val detached = kxIsSupervisor(context)
        val j = Job {
            kxRunScoped(child, body)
            val f = child.failure
            if (f != null) { if (detached) kxHandle(child.handler, f) else parent.childFailed(f, child.handler) }
        }
        j.scope = child; child.owner = j; j.scopes.add(child)
        // A detached job is not a child: the scope neither waits for it nor cancels it.
        if (!detached) children.add(j)
        KxSched.wake(j)
        return j
    }
    // A launched child failed: a supervisor hands the exception to the handler, a regular scope fails.
    fun childFailed(e: Throwable, h: CoroutineExceptionHandler?) {
        if (!supervisor) { fail(e); return }
        kxHandle(h, e)
    }
    // Like launch: the context's handler is inherited by the child scope, and async(SupervisorJob()) is detached
    // (its failure stays in the Deferred, for await, instead of failing this scope).
    fun <T> async(context: CoroutineContext = EmptyCoroutineContext, block: suspend CoroutineScope.() -> T): Deferred<T> {
        val child = CoroutineScope()
        val h = kxHandlerOf(context)
        child.handler = if (h != null) h else handler
        val detached = kxIsSupervisor(context)
        val parent = this
        val d = Deferred<T> {
            try { val r = block(child); child.joinChildren(); r }
            catch (e: CancellationException) {
                child.joinChildrenQuiet()
                val f = child.failure
                if (f != null) { if (!parent.supervisor && !detached) parent.fail(f); throw f }
                throw e
            }
            catch (e: Throwable) { child.fail(e); child.joinChildrenQuiet(); if (!parent.supervisor && !detached) parent.fail(e); throw e }
        }
        d.job.scope = child; child.owner = d.job; d.job.scopes.add(child)
        if (!detached) children.add(d.job)
        KxSched.wake(d.job)
        return d
    }
    fun cancelChildren() { for (c in children) c.cancel() }
    // The scope of a coroutine is cancelled with it; a nested one (coroutineScope, withContext) ends alone, by throwing.
    fun cancel() {
        val o = owner
        if (o != null && o.scope === this) o.cancel() else fail(CancellationException("Scope was cancelled"))
    }
    suspend fun joinChildren() {
        var i = 0
        while (i < children.size) { children[i].join(); i++ }
        while (children.size > 0) children.removeAt(children.size - 1)
    }
    suspend fun joinChildrenQuiet() {
        var i = 0
        while (i < children.size) { children[i].joinQuiet(); i++ }
        while (children.size > 0) children.removeAt(children.size - 1)
    }
}
// Runs a scope's body and waits for its children; a failure is recorded in the scope (not rethrown here).
suspend fun kxRunScoped(s: CoroutineScope, body: suspend () -> Unit) {
    try { body(); s.joinChildren() }
    catch (e: CancellationException) { }
    catch (e: Throwable) { s.fail(e) }
    s.joinChildrenQuiet()
}
// The block's value travels in a list: T may be nullable or Unit, so "no value yet" needs no sentinel.
fun <T> runBlocking(block: suspend CoroutineScope.() -> T): T {
    val s = CoroutineScope()
    val r = ArrayList<T>()
    val root = Job { kxRunScoped(s) { r.add(block(s)) } }
    s.owner = root; root.scope = s; root.scopes.add(s)
    KxSched.wake(root)
    KxSched.runUntil(root)
    if (KxSched.current == null) KxSched.drainDetached()
    val f = s.failure
    if (f != null) throw f
    if (r.size == 0) throw CancellationException("Job was cancelled")
    return r[0]
}
suspend fun <T> coroutineScope(block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    j.scopes.add(s)
    val r = ArrayList<T>()
    var cancelled: CancellationException? = null
    try { r.add(block(s)); s.joinChildren() }
    catch (e: CancellationException) { cancelled = e; s.cancelChildren() }
    catch (e: Throwable) { s.fail(e) }
    s.joinChildrenQuiet()
    j.scopes.removeAt(j.scopes.size - 1)
    val f = s.failure
    if (f != null) throw f
    val c = cancelled
    if (c != null) throw c
    return r[0]
}
suspend fun <T> supervisorScope(block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    s.supervisor = true
    if (j.scopes.size > 0) s.handler = j.scopes[j.scopes.size - 1].handler
    j.scopes.add(s)
    val r = ArrayList<T>()
    var cancelled: CancellationException? = null
    try { r.add(block(s)); s.joinChildren() }
    catch (e: CancellationException) { cancelled = e; s.cancelChildren() }
    catch (e: Throwable) { s.fail(e) }
    s.joinChildrenQuiet()
    j.scopes.removeAt(j.scopes.size - 1)
    val f = s.failure
    if (f != null) throw f
    val c = cancelled
    if (c != null) throw c
    return r[0]
}
class CoroutineExceptionHandler(val handler: (CoroutineContext, Throwable) -> Unit) : CoroutineContext
class KxSupervisorJob : CoroutineContext
fun SupervisorJob(): CoroutineContext = KxSupervisorJob()
class KxCtx(val a: CoroutineContext, val b: CoroutineContext) : CoroutineContext
operator fun CoroutineContext.plus(other: CoroutineContext): CoroutineContext = KxCtx(this, other)
fun kxHandlerOf(c: CoroutineContext): CoroutineExceptionHandler? {
    if (c is CoroutineExceptionHandler) return c
    if (c is KxCtx) { val r = kxHandlerOf(c.b); if (r != null) return r; return kxHandlerOf(c.a) }
    return null
}
fun kxHandle(h: CoroutineExceptionHandler?, e: Throwable) { if (h != null) h.handler(EmptyCoroutineContext, e) }
fun kxIsSupervisor(c: CoroutineContext): Boolean {
    if (c is KxSupervisorJob) return true
    if (c is KxCtx) return kxIsSupervisor(c.a) || kxIsSupervisor(c.b)
    return false
}
suspend fun kxYield() { KxSched.wake(KxSched.me()); kxSuspend() }
suspend fun yield() { kxYield() }
suspend fun delay(ms: Long) {
    val j = KxSched.me()
    val until = KxSched.now + ms
    j.wakeAt = until
    KxSched.addTimer(j)
    kxSuspend()
    // A wait that was given up (a receive() cut off by withTimeout) leaves the job registered, so something else may
    // resume it before the time is up.
    while (KxSched.now < until) kxSuspend()
    KxSched.dropTimer(j)
}
fun currentTimeVirtual(): Long = KxSched.now
suspend fun joinAll(jobs: List<Job>) { for (j in jobs) j.join() }
suspend fun <T> awaitAll(ds: List<Deferred<T>>): List<T> { val r = ArrayList<T>(); for (d in ds) r.add(d.await()); return r }
suspend fun List<Job>.joinAll() { for (j in this) j.join() }
suspend fun <T> List<Deferred<T>>.awaitAll(): List<T> { val r = ArrayList<T>(); for (d in this) r.add(d.await()); return r }
// What receiveCatching() or trySend() got: the element, or the reason the channel was closed for, or neither when trySend() found no room.
class ChannelResult<T>(val held: ArrayList<T>, val isClosed: Boolean, val cause: Throwable?) {
    val isSuccess: Boolean get() = held.size > 0
    val isFailure: Boolean get() = held.size == 0
    fun getOrNull(): T? = if (held.size > 0) held[0] else null
    fun exceptionOrNull(): Throwable? = cause
    fun getOrThrow(): T {
        if (held.size > 0) return held[0]
        val c = cause
        if (c != null) throw c
        throw IllegalStateException(if (isClosed) "Trying to call 'getOrThrow' on a channel closed without a cause" else "Trying to call 'getOrThrow' on a failed result of a non-closed channel")
    }
    fun kxReceived(): T {
        if (held.size == 0 && cause == null) throw ClosedReceiveChannelException("Channel was closed")
        return getOrThrow()
    }
    override fun toString(): String = if (held.size > 0) "Value(" + held[0] + ")" else if (isClosed) "Closed(" + cause + ")" else "Failed"
}
interface SendChannel<T> {
    val isClosedForSend: Boolean
    suspend fun send(x: T)
    fun trySend(x: T): ChannelResult<Unit>
    fun close(cause: Throwable? = null): Boolean
    fun kxChannel(): Channel<T>
}
interface ReceiveChannel<T> {
    val isEmpty: Boolean
    val isClosedForReceive: Boolean
    suspend fun receive(): T
    suspend fun receiveCatching(): ChannelResult<T>
    fun tryReceive(): ChannelResult<T>
    suspend fun consumeEach(f: suspend (T) -> Unit)
    suspend fun kxEach(f: suspend (T) -> Unit)
    fun cancel()
    operator fun iterator(): ChannelIterator<T>
}
class Channel<T>(requested: Int = RENDEZVOUS) : SendChannel<T>, ReceiveChannel<T> {
    companion object {
        const val RENDEZVOUS = 0
        const val CONFLATED = -1
        const val BUFFERED = -2
        const val UNLIMITED = 2147483647
    }
    val capacity: Int = if (requested == BUFFERED) 64 else requested
    val buf = ArrayList<T>()
    // Coroutines suspended in a receive, in the order they came; an element goes straight to the first one.
    val takers = ArrayList<KxTaker<T>>()
    val senders = ArrayList<Job>()
    // Selects suspended with an onReceive or onSend clause for this channel.
    val receivers = ArrayList<Job>()
    val offers = ArrayList<KxOffer<T>>()
    val sendSelectors = ArrayList<Job>()
    var sent = 0L
    var received = 0L
    var closed = false
    var closeCause: Throwable? = null
    var cancelled = false
    // The coroutine of `produce`, cancelled together with the channel.
    var producer: Job? = null
    override val isClosedForSend: Boolean get() = closed
    override val isEmpty: Boolean get() = buf.size == 0
    override val isClosedForReceive: Boolean get() = closed && buf.size == 0
    // Whether a receiver waits; one that was cancelled is still in the list until it runs, and gets nothing.
    private fun awaited(): Boolean {
        while (takers.size > 0 && takers[0].job.cancelling()) takers.removeAt(0)
        return takers.size > 0
    }
    private fun put(x: T) {
        sent++
        if (awaited()) {
            val t = takers.removeAt(0)
            t.held.add(x)
            received++
            KxSched.wake(t.job)
            return
        }
        // Conflated: an element nobody received yet is replaced by the newer one.
        if (capacity == CONFLATED && buf.size > 0) buf[0] = x else buf.add(x)
        KxSched.wakeAll(receivers)
    }
    private fun closedError(message: String): Throwable {
        val c = closeCause
        return if (c != null) c else IllegalStateException(message)
    }
    override suspend fun send(x: T) {
        if (closed) throw closedError("Channel was closed")
        if (kxTrySend(x, null)) return
        while (capacity > 0 && buf.size >= capacity) {
            senders.add(KxSched.me()); kxSuspend()
            if (cancelled) throw closedError("Channel was closed")
        }
        val ticket = sent
        put(x)
        // Rendezvous (capacity 0): the sender resumes once a receiver took its element.
        while (capacity == 0 && received <= ticket) {
            senders.add(KxSched.me()); kxSuspend()
            if (cancelled) throw closedError("Channel was closed")
        }
    }
    override fun trySend(x: T): ChannelResult<Unit> {
        val held = ArrayList<Unit>()
        if (kxTrySend(x, null)) held.add(Unit)
        return ChannelResult<Unit>(held, held.size == 0 && closed, if (held.size == 0) closeCause else null)
    }
    override fun kxChannel(): Channel<T> = this
    private fun offerFor(sel: KxSelect?): KxOffer<T>? {
        for (o in offers) if (o.sel !== sel && o.sel.chosen < 0) return o
        return null
    }
    // Whether an element can go through without suspending: into the buffer, or to a receiver that already waits.
    fun kxCanSend(sel: KxSelect?): Boolean =
        !closed && (capacity < 0 || buf.size < capacity || (capacity == 0 && (awaited() || (buf.size == 0 && offerFor(sel) != null))))
    fun kxTrySend(x: T, sel: KxSelect?): Boolean {
        if (!kxCanSend(sel)) return false
        val o = if (capacity == 0 && !awaited()) offerFor(sel) else null
        if (o == null) { put(x); return true }
        // The waiting select is decided here, so none of its other clauses can win once the element is sent.
        o.held.add(x)
        o.sel.chosen = o.clause
        sent++
        received++
        KxSched.wake(o.sel.job)
        return true
    }
    // Waits for an element and puts it into held; false when the channel is closed and drained, or its close cause is thrown.
    suspend fun kxNext(held: ArrayList<T>): Boolean {
        if (kxNextOrClosed(held)) return true
        val c = closeCause
        if (c != null) throw c
        return false
    }
    suspend fun kxNextOrClosed(held: ArrayList<T>): Boolean {
        if (buf.size > 0) { held.add(kxTake()); return true }
        if (closed) return false
        val t = KxTaker<T>(KxSched.me(), held)
        takers.add(t)
        KxSched.wakeAll(sendSelectors)
        try { while (held.size == 0 && !closed) kxSuspend() }
        finally {
            var i = takers.size - 1
            while (i >= 0) { if (takers[i] === t) takers.removeAt(i); i-- }
        }
        return held.size > 0
    }
    private fun wakeTakers() { for (t in takers) KxSched.wake(t.job) }
    fun kxTake(): T {
        received++
        KxSched.wakeAll(senders)
        KxSched.wakeAll(sendSelectors)
        return buf.removeAt(0)
    }
    override suspend fun receive(): T {
        val held = ArrayList<T>()
        if (!kxNext(held)) throw ClosedReceiveChannelException("Channel was closed")
        return held[0]
    }
    // Only a closed channel gives a failed result: cancelling the receiver still throws.
    override suspend fun receiveCatching(): ChannelResult<T> {
        val held = ArrayList<T>()
        if (!kxNextOrClosed(held)) return ChannelResult<T>(held, true, closeCause)
        return ChannelResult<T>(held, false, null)
    }
    override fun tryReceive(): ChannelResult<T> {
        val held = ArrayList<T>()
        if (buf.size == 0) return ChannelResult<T>(held, closed, if (closed) closeCause else null)
        held.add(kxTake())
        return ChannelResult<T>(held, false, null)
    }
    override fun close(cause: Throwable?): Boolean {
        if (closed) return false
        closed = true
        closeCause = cause
        wakeTakers()
        KxSched.wakeAll(receivers)
        KxSched.wakeAll(sendSelectors)
        return true
    }
    // Drops the buffered elements and fails every pending and later operation.
    override fun cancel() {
        if (cancelled) return
        cancelled = true
        if (!closed) closeCause = CancellationException(if (producer != null) "ProducerCoroutine was cancelled" else "Channel was cancelled")
        closed = true
        while (buf.size > 0) buf.removeAt(buf.size - 1)
        wakeTakers()
        KxSched.wakeAll(receivers)
        KxSched.wakeAll(senders)
        KxSched.wakeAll(sendSelectors)
        val p = producer
        producer = null
        if (p != null) p.cancel()
    }
    override suspend fun kxEach(f: suspend (T) -> Unit) { val held = ArrayList<T>(); while (kxNext(held)) f(held.removeAt(0)) }
    // A failing action cancels the channel, so its producer does not wait for a receiver that is gone.
    override suspend fun consumeEach(f: suspend (T) -> Unit) {
        try { kxEach(f) } catch (e: Throwable) { cancel(); throw e }
    }
    override operator fun iterator(): ChannelIterator<T> = ChannelIterator<T>(this)
}
class KxTaker<T>(val job: Job, val held: ArrayList<T>)
// `for (x in channel)`: hasNext() suspends until there is an element and holds it for next().
class ChannelIterator<T>(val channel: Channel<T>) {
    val held = ArrayList<T>()
    suspend operator fun hasNext(): Boolean {
        return held.size > 0 || channel.kxNext(held)
    }
    operator fun next(): T = held.removeAt(0)
}
class ProducerScope<T>(val channel: Channel<T>) : CoroutineScope(), SendChannel<T> {
    override val isClosedForSend: Boolean get() = channel.isClosedForSend
    override suspend fun send(x: T) { channel.send(x) }
    override fun trySend(x: T): ChannelResult<Unit> = channel.trySend(x)
    override fun close(cause: Throwable?): Boolean = channel.close(cause)
    override fun kxChannel(): Channel<T> = channel
}
// The channel closes when the block and its children are done, with their failure if there was one.
fun <T> CoroutineScope.produce(context: CoroutineContext = EmptyCoroutineContext, capacity: Int = 0, block: suspend ProducerScope<T>.() -> Unit): ReceiveChannel<T> {
    val ch = Channel<T>(capacity)
    val p = ProducerScope<T>(ch)
    ch.producer = kxLaunch(p, context) {
        try { block(p); p.joinChildren(); ch.close() }
        catch (e: Throwable) { val f = p.failure; ch.close(if (f != null) f else e); throw e }
    }
    return ch
}
// ---- select: waits for several operations at once and runs the block of the first one that can proceed ----
// chosen: the clause a sender decided on while the select was suspended (-1: none).
class KxSelect(val job: Job) { var chosen = -1 }
// An onReceive clause of a suspended select; a sender may hand it an element.
class KxOffer<T>(val sel: KxSelect, val clause: Int) { val held = ArrayList<T>() }
fun kxForget(jobs: ArrayList<Job>, j: Job) {
    var i = jobs.size - 1
    while (i >= 0) { if (jobs[i] === j) jobs.removeAt(i); i-- }
}
abstract class KxClause<R> {
    abstract fun ready(sel: KxSelect): Boolean
    abstract fun register(sel: KxSelect, index: Int)
    abstract fun unregister(sel: KxSelect)
    abstract suspend fun run(sel: KxSelect): R
}
class KxReceiveClause<T, R>(val ch: Channel<T>, val f: suspend (ChannelResult<T>) -> R) : KxClause<R>() {
    var offer: KxOffer<T>? = null
    override fun ready(sel: KxSelect): Boolean = !ch.isEmpty || ch.closed
    override fun register(sel: KxSelect, index: Int) {
        val o = KxOffer<T>(sel, index)
        offer = o
        ch.offers.add(o)
        ch.receivers.add(sel.job)
        KxSched.wakeAll(ch.sendSelectors)
    }
    override fun unregister(sel: KxSelect) {
        var i = ch.offers.size - 1
        while (i >= 0) { if (ch.offers[i] === offer) ch.offers.removeAt(i); i-- }
        kxForget(ch.receivers, sel.job)
    }
    override suspend fun run(sel: KxSelect): R {
        val o = offer
        if (o != null && o.held.size > 0) return f(ChannelResult<T>(o.held, false, null))
        return f(ch.receiveCatching())
    }
}
class KxSendClause<T, R>(val ch: Channel<T>, val x: T, val f: suspend (SendChannel<T>) -> R) : KxClause<R>() {
    override fun ready(sel: KxSelect): Boolean = ch.closed || ch.kxCanSend(sel)
    override fun register(sel: KxSelect, index: Int) { ch.sendSelectors.add(sel.job) }
    override fun unregister(sel: KxSelect) { kxForget(ch.sendSelectors, sel.job) }
    // On a closed channel send() throws the reason.
    override suspend fun run(sel: KxSelect): R { if (!ch.kxTrySend(x, sel)) ch.send(x); return f(ch) }
}
class KxJobClause<R>(val job: Job, val f: suspend () -> R) : KxClause<R>() {
    override fun ready(sel: KxSelect): Boolean = job.isCompleted
    override fun register(sel: KxSelect, index: Int) { job.selectors.add(sel.job) }
    override fun unregister(sel: KxSelect) { kxForget(job.selectors, sel.job) }
    override suspend fun run(sel: KxSelect): R = f()
}
class KxTimeoutClause<R>(val at: Long, val f: suspend () -> R) : KxClause<R>() {
    override fun ready(sel: KxSelect): Boolean = KxSched.now >= at
    // Of several timeouts the earliest one sets the job's timer.
    override fun register(sel: KxSelect, index: Int) {
        val j = sel.job
        if (j.timerSeq >= 0L && j.wakeAt <= at) return
        j.wakeAt = at
        KxSched.addTimer(j)
    }
    override fun unregister(sel: KxSelect) { KxSched.dropTimer(sel.job) }
    override suspend fun run(sel: KxSelect): R = f()
}
class SelectBuilder<R> {
    val clauses = ArrayList<KxClause<R>>()
    fun <T> ReceiveChannel<T>.onReceive(f: suspend (T) -> R) { clauses.add(KxReceiveClause<T, R>(iterator().channel) { r -> f(r.kxReceived()) }) }
    fun <T> ReceiveChannel<T>.onReceiveCatching(f: suspend (ChannelResult<T>) -> R) { clauses.add(KxReceiveClause<T, R>(iterator().channel, f)) }
    fun <T> SendChannel<T>.onSend(x: T, f: suspend (SendChannel<T>) -> R) { clauses.add(KxSendClause<T, R>(kxChannel(), x, f)) }
    fun <T> Deferred<T>.onAwait(f: suspend (T) -> R) { val d = this; clauses.add(KxJobClause<R>(job) { f(d.await()) }) }
    fun Job.onJoin(f: suspend () -> R) { clauses.add(KxJobClause<R>(this, f)) }
    fun onTimeout(timeMillis: Long, f: suspend () -> R) { clauses.add(KxTimeoutClause<R>(KxSched.now + timeMillis, f)) }
}
// Biased to the first clause: when several can proceed, the one written first wins.
suspend fun <R> select(builder: SelectBuilder<R>.() -> Unit): R {
    val b = SelectBuilder<R>()
    builder(b)
    return kxSelect(b)
}
// Fair: the clauses are tried in random order.
suspend fun <R> selectUnbiased(builder: SelectBuilder<R>.() -> Unit): R {
    val b = SelectBuilder<R>()
    builder(b)
    var i = b.clauses.size - 1
    while (i > 0) {
        val k = KxSched.random(i + 1)
        val c = b.clauses[i]
        b.clauses[i] = b.clauses[k]
        b.clauses[k] = c
        i--
    }
    return kxSelect(b)
}
suspend fun <R> kxSelect(b: SelectBuilder<R>): R {
    val sel = KxSelect(KxSched.me())
    while (true) {
        var i = 0
        while (i < b.clauses.size && sel.chosen < 0) { if (b.clauses[i].ready(sel)) sel.chosen = i; i++ }
        if (sel.chosen >= 0) return b.clauses[sel.chosen].run(sel)
        i = 0
        while (i < b.clauses.size) { b.clauses[i].register(sel, i); i++ }
        try { kxSuspend() } finally { for (c in b.clauses) c.unregister(sel) }
    }
}
class FlowCollector<T>(val sink: suspend (T) -> Unit) { suspend fun emit(x: T) { sink(x) } }
open class Flow<T>(val run: suspend (FlowCollector<T>) -> Unit) {
    suspend fun collect(f: suspend (T) -> Unit) { run(FlowCollector<T>(f)) }
    suspend fun toList(): List<T> { val r = ArrayList<T>(); collect { r.add(it) }; return r }
}
fun <T> flow(block: suspend FlowCollector<T>.() -> Unit): Flow<T> = Flow<T> { c -> block(c) }
fun <T> flowOf(vararg xs: T): Flow<T> = Flow<T> { c -> for (x in xs) c.emit(x) }
fun <T> List<T>.asFlow(): Flow<T> { val xs = this; return Flow<T> { c -> for (x in xs) c.emit(x) } }
fun <T, R> Flow<T>.map(f: suspend (T) -> R): Flow<R> { val src = this; return Flow<R> { out -> src.collect { out.emit(f(it)) } } }
fun <T> Flow<T>.filter(p: suspend (T) -> Boolean): Flow<T> { val src = this; return Flow<T> { out -> src.collect { if (p(it)) out.emit(it) } } }
fun <T> Flow<T>.onEach(f: suspend (T) -> Unit): Flow<T> { val src = this; return Flow<T> { out -> src.collect { f(it); out.emit(it) } } }
fun <T> Flow<T>.drop(n: Int): Flow<T> { val src = this; return Flow<T> { out -> var i = 0; src.collect { if (i >= n) out.emit(it); i++ } } }
fun <T, R> Flow<T>.transform(f: suspend FlowCollector<R>.(T) -> Unit): Flow<R> { val src = this; return Flow<R> { out -> src.collect { f(out, it) } } }
// take(n): the upstream is stopped with a private exception once n values went through.
class KxTag
class KxFlowAbort(val owner: KxTag) : CancellationException("Flow was aborted")
fun <T> Flow<T>.take(n: Int): Flow<T> {
    val src = this
    return Flow<T> { out ->
        if (n > 0) {
            var i = 0
            val tag = KxTag()
            try { src.collect { out.emit(it); i++; if (i >= n) throw KxFlowAbort(tag) } }
            catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
        }
    }
}
suspend fun <T, R> Flow<T>.fold(initial: R, f: suspend (R, T) -> R): R { var acc = initial; collect { acc = f(acc, it) }; return acc }
suspend fun <T> Flow<T>.count(): Int { var n = 0; collect { n++ }; return n }
suspend fun <T> Flow<T>.first(): T {
    val r = ArrayList<T>()
    val tag = KxTag()
    try { collect { r.add(it); throw KxFlowAbort(tag) } } catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
    if (r.size == 0) throw NoSuchElementException("Expected at least one element")
    return r[0]
}
fun <T, R> Flow<T>.flatMapConcat(f: suspend (T) -> Flow<R>): Flow<R> { val src = this; return Flow<R> { out -> src.collect { f(it).collect { out.emit(it) } } } }
// Up to concurrency inner flows run at once; a channel brings their elements back to the collecting coroutine.
fun <T, R> Flow<T>.flatMapMerge(concurrency: Int = 16, f: suspend (T) -> Flow<R>): Flow<R> {
    if (concurrency <= 0) throw IllegalArgumentException("Expected positive concurrency level, but had " + concurrency)
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val permits = Channel<Int>(concurrency)
            val merged = produce<R> {
                src.collect { x ->
                    permits.send(0)
                    launch { f(x).collect { send(it) }; permits.receive() }
                }
            }
            merged.consumeEach { out.emit(it) }
        }
    }
}
// A new upstream element cancels the inner flow of the previous one.
fun <T, R> Flow<T>.flatMapLatest(f: suspend (T) -> Flow<R>): Flow<R> {
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val latest = produce<R> {
                var previous: Job? = null
                src.collect { x ->
                    val p = previous
                    if (p != null) { p.cancel(); p.join() }
                    previous = launch { f(x).collect { send(it) } }
                }
            }
            latest.consumeEach { out.emit(it) }
        }
    }
}
// Pairs elements by position; the result ends, and the longer flow is cancelled, when the shorter one ends.
fun <A, B, R> Flow<A>.zip(other: Flow<B>, f: suspend (A, B) -> R): Flow<R> {
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val second = produce<B> { other.collect { send(it) } }
            val it2 = second.iterator()
            val tag = KxTag()
            try { src.collect { a -> if (!it2.hasNext()) throw KxFlowAbort(tag); out.emit(f(a, it2.next())) } }
            catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
            second.cancel()
        }
    }
}
// Emits for every new element of either flow, with the latest element of the other, once both have one.
fun <A, B, R> Flow<A>.combine(other: Flow<B>, f: suspend (A, B) -> R): Flow<R> {
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val lastA = ArrayList<A>()
            val lastB = ArrayList<B>()
            val newA = ArrayList<A>()
            val newB = ArrayList<B>()
            val changes = produce<Int>(capacity = 2) {
                launch { src.collect { newA.add(it); send(0); yield() } }
                launch { other.collect { newB.add(it); send(1); yield() } }
            }
            // As kotlinx.coroutines does: changes that arrive together, at most one of each flow, make one value.
            var change = changes.receiveCatching()
            while (change.isSuccess) {
                var a = false
                var b = false
                while (change.isSuccess) {
                    val first = change.getOrThrow() == 0
                    if (first) { val x = newA.removeAt(0); if (lastA.size == 0) lastA.add(x) else lastA[0] = x }
                    else { val x = newB.removeAt(0); if (lastB.size == 0) lastB.add(x) else lastB[0] = x }
                    if (if (first) a else b) break
                    if (first) a = true else b = true
                    change = changes.tryReceive()
                }
                if (lastA.size > 0 && lastB.size > 0) out.emit(f(lastA[0], lastB[0]))
                change = changes.receiveCatching()
            }
        }
    }
}
fun <T> ReceiveChannel<T>.receiveAsFlow(): Flow<T> { val ch = this; return Flow<T> { out -> ch.kxEach { out.emit(it) } } }
// ---- withTimeout / withContext / Dispatchers (single-threaded: dispatchers only name the context) ----
object Dispatchers {
    val Default: CoroutineContext = EmptyCoroutineContext
    val IO: CoroutineContext = EmptyCoroutineContext
    val Main: CoroutineContext = EmptyCoroutineContext
    val Unconfined: CoroutineContext = EmptyCoroutineContext
}
suspend fun <T> withContext(context: CoroutineContext, block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    if (j.scopes.size > 0) s.handler = j.scopes[j.scopes.size - 1].handler
    j.scopes.add(s)
    val r = ArrayList<T>()
    var err: Throwable? = null
    try { r.add(block(s)); s.joinChildren() } catch (e: Throwable) { err = e; s.fail(e) }
    if (err != null) s.joinChildrenQuiet()
    j.scopes.removeAt(j.scopes.size - 1)
    val f = s.failure
    if (f != null) throw f
    return r[0]
}
// The block runs in a scope of the calling job; a timer job fails that scope after ms (virtual time), so the
// block's next suspension throws and the timeout surfaces as TimeoutCancellationException.
class KxTimeout { var fired = false; var done = false }
suspend fun <T> withTimeout(ms: Long, block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    j.scopes.add(s)
    val t = KxTimeout()
    val timer = Job { try { delay(ms); if (!t.done) { t.fired = true; s.fail(TimeoutCancellationException("Timed out waiting for " + ms + " ms")) } } catch (e: CancellationException) { } }
    KxSched.wake(timer)
    val r = ArrayList<T>()
    var err: Throwable? = null
    try { r.add(block(s)); s.joinChildren() } catch (e: Throwable) { err = e }
    if (err != null) s.joinChildrenQuiet()
    t.done = true; timer.cancel(); j.scopes.removeAt(j.scopes.size - 1)
    if (t.fired) throw TimeoutCancellationException("Timed out waiting for " + ms + " ms")
    val e = err
    if (e != null) throw e
    return r[0]
}
suspend fun <T> withTimeoutOrNull(ms: Long, block: suspend CoroutineScope.() -> T): T? {
    try { return withTimeout(ms, block) } catch (e: TimeoutCancellationException) { return null }
}
// ---- kotlin.coroutines (low level): Continuation, startCoroutine, createCoroutine, suspendCoroutine ----
interface CoroutineContext
object EmptyCoroutineContext : CoroutineContext
interface Continuation<T> {
    val context: CoroutineContext
    fun resumeWith(result: Result<T>)
}
class KcLambdaContinuation<T>(override val context: CoroutineContext, val f: (Result<T>) -> Unit) : Continuation<T> {
    override fun resumeWith(result: Result<T>) { f(result) }
}
fun <T> Continuation(context: CoroutineContext, resumeWith: (Result<T>) -> Unit): Continuation<T> = KcLambdaContinuation<T>(context, resumeWith)
// `c as Continuation<B>` for a `Continuation<A>` (unchecked in Kotlin): resumes c with the value cast back to A.
class KcCastCont<A, B>(val c: Continuation<A>) : Continuation<B> {
    override val context: CoroutineContext get() = c.context
    override fun resumeWith(result: Result<B>) {
        val e = result.exceptionOrNull()
        if (e != null) c.resumeWith(Result.failure<A>(e)) else c.resumeWith(Result.success<A>(result.getOrNull() as A))
    }
}
fun <T> Continuation<T>.resume(value: T) { resumeWith(Result.success(value)) }
fun <T> Continuation<T>.resumeWithException(exception: Throwable) { resumeWith(Result.failure<T>(exception)) }
// Drives one started coroutine (the root of a chain of awaiting LLVM coroutines); resuming any continuation of the
// chain resumes the root, whose awaits resume down to the suspended leaf.
class KcDriver(val body: suspend () -> Unit) {
    var handle = 0L
    var running = false
    var again = false
    var done = false
    fun pump() {
        if (done) return
        if (running) { again = true; return }
        if (handle == 0L) handle = kxCoStart(body)
        val prev = KcCur.driver
        KcCur.driver = this
        running = true
        var fin = kxCoResume(handle)
        while (!fin && again) { again = false; fin = kxCoResume(handle) }
        again = false
        running = false
        KcCur.driver = prev
        if (fin) { kxCoDestroy(handle); handle = 0L; done = true; body = {} }
    }
}
object KcCur { var driver: KcDriver? = null }
class KcSafeContinuation<T>(override val context: CoroutineContext, val driver: KcDriver) : Continuation<T> {
    var result: Result<T>? = null
    override fun resumeWith(result: Result<T>) {
        if (this.result != null) throw IllegalStateException("Already resumed")
        this.result = result
        driver.pump()
    }
}
suspend fun <T> suspendCoroutine(block: (Continuation<T>) -> Unit): T {
    val d = KcCur.driver
    if (d == null) throw IllegalStateException("suspendCoroutine outside startCoroutine")
    val c = KcSafeContinuation<T>(EmptyCoroutineContext, d)
    block(c)
    while (c.result == null) kxCoSuspend()
    return c.result!!.getOrThrow()
}
class KcStarter<T>(val f: suspend () -> T, val completion: Continuation<T>) : Continuation<Unit> {
    override val context: CoroutineContext get() = completion.context
    var started = false
    val driver: KcDriver = KcDriver {
        var res: Result<T>? = null
        try { res = Result.success(f()) } catch (e: Throwable) { res = Result.failure<T>(e) }
        completion.resumeWith(res!!)
    }
    override fun resumeWith(result: Result<Unit>) {
        if (started) throw IllegalStateException("Already resumed")
        started = true
        driver.pump()
    }
}
fun <T> (suspend () -> T).createCoroutine(completion: Continuation<T>): Continuation<Unit> = KcStarter<T>(this, completion)
fun <T> (suspend () -> T).startCoroutine(completion: Continuation<T>) { createCoroutine(completion).resume(Unit) }
fun <R, T> (suspend R.() -> T).startCoroutine(receiver: R, completion: Continuation<T>) {
    val f = this
    val g: suspend () -> T = { f(receiver) }
    g.startCoroutine(completion)
}
fun <R, T> (suspend (R) -> T).startCoroutine(receiver: R, completion: Continuation<T>) {
    val f = this
    val g: suspend () -> T = { f(receiver) }
    g.startCoroutine(completion)
}
fun <R, T> (suspend R.() -> T).createCoroutine(receiver: R, completion: Continuation<T>): Continuation<Unit> {
    val f = this
    val g: suspend () -> T = { f(receiver) }
    return g.createCoroutine(completion)
}
"""

/** Flow operators beyond the core ones above, `SharedFlow` and `StateFlow`: only for programs that import `kotlinx.coroutines.flow`. */
val FLOW_USE = Regex("""\bkotlinx\.coroutines\.flow\b""")
val KOTLINX_FLOW = """
suspend fun Job.cancelAndJoin() { cancel(); join() }
fun <T> emptyFlow(): Flow<T> = Flow<T> { }
fun <T> channelFlow(block: suspend ProducerScope<T>.() -> Unit): Flow<T> = Flow<T> { out -> coroutineScope { produce<T>(block = block).consumeEach { out.emit(it) } } }
suspend fun <T> FlowCollector<T>.emitAll(flow: Flow<T>) { flow.collect { emit(it) } }
fun <T> Flow<T>.launchIn(scope: CoroutineScope): Job { val src = this; return scope.launch { src.collect { } } }
// Handles what the flow above it throws: not what the collector below throws, nor the cancellation of the job itself.
fun <T> Flow<T>.catch(action: suspend FlowCollector<T>.(Throwable) -> Unit): Flow<T> {
    val src = this
    return Flow<T> { out ->
        var below: Throwable? = null
        var caught: Throwable? = null
        try { src.collect { try { out.emit(it) } catch (e: Throwable) { below = e; throw e } } }
        catch (e: Throwable) { if (e === below || KxSched.me().cancelling()) throw e; caught = e }
        val c = caught
        if (c != null) action(out, c)
    }
}
fun <T> Flow<T>.onStart(action: suspend FlowCollector<T>.() -> Unit): Flow<T> { val src = this; return Flow<T> { out -> action(out); src.collect { out.emit(it) } } }
fun <T> Flow<T>.onCompletion(action: suspend FlowCollector<T>.(Throwable?) -> Unit): Flow<T> {
    val src = this
    return Flow<T> { out ->
        try { src.collect { out.emit(it) } } catch (e: Throwable) { action(FlowCollector<T> { throw e }, e); throw e }
        action(out, null)
    }
}
fun <T> Flow<T>.onEmpty(action: suspend FlowCollector<T>.() -> Unit): Flow<T> { val src = this; return Flow<T> { out -> var empty = true; src.collect { empty = false; out.emit(it) }; if (empty) action(out) } }
fun <T> Flow<T>.retry(retries: Long = 9223372036854775807L, predicate: suspend (Throwable) -> Boolean = { true }): Flow<T> {
    val src = this
    return Flow<T> { out ->
        var left = retries
        var again = true
        while (again) {
            again = false
            var below: Throwable? = null
            try { src.collect { try { out.emit(it) } catch (e: Throwable) { below = e; throw e } } }
            catch (e: Throwable) { if (e === below || left <= 0L || KxSched.me().cancelling() || !predicate(e)) throw e; left--; again = true }
        }
    }
}
fun <T> Flow<T>.filterNot(predicate: suspend (T) -> Boolean): Flow<T> { val src = this; return Flow<T> { out -> src.collect { if (!predicate(it)) out.emit(it) } } }
fun <T, R> Flow<T>.mapNotNull(transform: suspend (T) -> R?): Flow<R> { val src = this; return Flow<R> { out -> src.collect { val r = transform(it); if (r != null) out.emit(r) } } }
fun <T> Flow<T>.takeWhile(predicate: suspend (T) -> Boolean): Flow<T> {
    val src = this
    return Flow<T> { out ->
        val tag = KxTag()
        try { src.collect { if (predicate(it)) out.emit(it) else throw KxFlowAbort(tag) } } catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
    }
}
fun <T> Flow<T>.dropWhile(predicate: suspend (T) -> Boolean): Flow<T> { val src = this; return Flow<T> { out -> var on = false; src.collect { if (!on && !predicate(it)) on = true; if (on) out.emit(it) } } }
fun <T> Flow<T>.withIndex(): Flow<IndexedValue<T>> { val src = this; return Flow<IndexedValue<T>> { out -> var i = 0; src.collect { out.emit(IndexedValue<T>(i, it)); i++ } } }
fun <T, R> Flow<T>.scan(initial: R, operation: suspend (R, T) -> R): Flow<R> { val src = this; return Flow<R> { out -> var acc = initial; out.emit(acc); src.collect { acc = operation(acc, it); out.emit(acc) } } }
fun <T, R> Flow<T>.runningFold(initial: R, operation: suspend (R, T) -> R): Flow<R> = scan(initial, operation)
fun <T> Flow<T>.distinctUntilChanged(): Flow<T> { val src = this; return Flow<T> { out -> val last = ArrayList<T>(); src.collect { if (last.size == 0) { last.add(it); out.emit(it) } else if (last[0] != it) { last[0] = it; out.emit(it) } } } }
fun <T, K> Flow<T>.distinctUntilChangedBy(keySelector: (T) -> K): Flow<T> { val src = this; return Flow<T> { out -> val last = ArrayList<K>(); src.collect { val k = keySelector(it); if (last.size == 0) { last.add(k); out.emit(it) } else if (last[0] != k) { last[0] = k; out.emit(it) } } } }
// Everything runs on one thread: a dispatcher changes nothing.
fun <T> Flow<T>.flowOn(context: CoroutineContext): Flow<T> = this
// The flow runs in a coroutine of its own, up to capacity elements ahead of the collector.
fun <T> Flow<T>.buffer(capacity: Int = 64): Flow<T> { val src = this; return Flow<T> { out -> coroutineScope { produce<T>(capacity = capacity) { src.collect { send(it) } }.consumeEach { out.emit(it) } } } }
fun <T> Flow<T>.conflate(): Flow<T> = buffer(-1)
fun <T, R> Flow<T>.mapLatest(transform: suspend (T) -> R): Flow<R> = flatMapLatest { x -> flow<R> { emit(transform(x)) } }
suspend fun <T> Flow<T>.collectLatest(action: suspend (T) -> Unit) { flatMapLatest { x -> flow<Int> { action(x) } }.collect { } }
suspend fun <T> Flow<T>.collectIndexed(action: suspend (Int, T) -> Unit) { var i = 0; collect { action(i, it); i++ } }
suspend fun <T> Flow<T>.reduce(operation: suspend (T, T) -> T): T {
    val acc = ArrayList<T>()
    collect { if (acc.size == 0) acc.add(it) else acc[0] = operation(acc[0], it) }
    if (acc.size == 0) throw NoSuchElementException("Empty flow can't be reduced")
    return acc[0]
}
suspend fun <T> Flow<T>.kxa1_first(predicate: suspend (T) -> Boolean): T = filter(predicate).first()
suspend fun <T> Flow<T>.kxa1_firstOrNull(predicate: suspend (T) -> Boolean): T? = filter(predicate).firstOrNull()
suspend fun <T> Flow<T>.kxa1_count(predicate: suspend (T) -> Boolean): Int = filter(predicate).count()
suspend fun <T> Flow<T>.firstOrNull(): T? { val r = take(1).toList(); return if (r.size == 0) null else r[0] }
suspend fun <T> Flow<T>.last(): T { val r = ArrayList<T>(); collect { if (r.size == 0) r.add(it) else r[0] = it }; if (r.size == 0) throw NoSuchElementException("Expected at least one element"); return r[0] }
suspend fun <T> Flow<T>.lastOrNull(): T? { val r = ArrayList<T>(); collect { if (r.size == 0) r.add(it) else r[0] = it }; return if (r.size == 0) null else r[0] }
suspend fun <T> Flow<T>.single(): T {
    val r = ArrayList<T>()
    collect { if (r.size > 0) throw IllegalArgumentException("Flow has more than one element"); r.add(it) }
    if (r.size == 0) throw NoSuchElementException("Flow is empty")
    return r[0]
}
fun <A, B, R> combine(flow: Flow<A>, flow2: Flow<B>, transform: suspend (A, B) -> R): Flow<R> = flow.combine(flow2, transform)
fun <A, B, C, R> combine(flow: Flow<A>, flow2: Flow<B>, flow3: Flow<C>, transform: suspend (A, B, C) -> R): Flow<R> =
    flow.combine(flow2) { a, b -> KxBoth<A, B>(a, b) }.combine(flow3) { p, c -> transform(p.a, p.b, c) }
class KxBoth<A, B>(val a: A, val b: B)
// Emits an element once the flow was quiet for the timeout; the last element does not wait when the flow ends.
fun <T> Flow<T>.debounce(timeoutMillis: Long): Flow<T> {
    if (timeoutMillis < 0L) throw IllegalArgumentException("Debounce timeout should not be negative")
    return kxDebounce { timeoutMillis }
}
fun <T> Flow<T>.kxp_debounce(timeoutMillis: (T) -> Long): Flow<T> = kxDebounce { x ->
    val ms = timeoutMillis(x)
    if (ms < 0L) throw IllegalArgumentException("Debounce timeout should not be negative")
    ms
}
fun <T> Flow<T>.kxDebounce(timeout: (T) -> Long): Flow<T> {
    val src = this
    return Flow<T> { out ->
        coroutineScope {
            val values = produce<T> { src.collect { send(it) } }
            val last = ArrayList<T>()
            var open = true
            while (open) {
                val ms = if (last.size > 0) timeout(last[0]) else 0L
                if (last.size > 0 && ms == 0L) out.emit(last.removeAt(0))
                select<Unit> {
                    if (last.size > 0) onTimeout(ms) { out.emit(last.removeAt(0)) }
                    values.onReceiveCatching { r ->
                        if (r.isSuccess) { last.clear(); last.add(r.getOrThrow()) }
                        else {
                            val c = r.exceptionOrNull()
                            if (c != null) throw c
                            if (last.size > 0) out.emit(last.removeAt(0))
                            open = false
                        }
                    }
                }
            }
        }
    }
}
// Emits the latest element of every period that brought one; what came after the last tick is lost, as in kotlinx.coroutines.
fun <T> Flow<T>.sample(periodMillis: Long): Flow<T> {
    if (periodMillis <= 0L) throw IllegalArgumentException("Sample period should be positive")
    val src = this
    return Flow<T> { out ->
        coroutineScope {
            val values = produce<T>(capacity = -1) { src.collect { send(it) } }
            val ticks = produce<Int> { while (true) { delay(periodMillis); send(0) } }
            val last = ArrayList<T>()
            var open = true
            while (open) {
                select<Unit> {
                    values.onReceiveCatching { r ->
                        if (r.isSuccess) { last.clear(); last.add(r.getOrThrow()) }
                        else {
                            val c = r.exceptionOrNull()
                            if (c != null) throw c
                            ticks.cancel()
                            open = false
                        }
                    }
                    ticks.onReceive { if (last.size > 0) out.emit(last.removeAt(0)) }
                }
            }
        }
    }
}
// ---- SharedFlow: a log of elements, and for each collector the index of the one it takes next ----
enum class BufferOverflow { SUSPEND, DROP_OLDEST, DROP_LATEST }
// emitter: the coroutine whose emit() waits until there is room for the element (null: the element is in the buffer).
class KxShared<T>(val value: T, var emitter: Job?)
class KxSubscriber(val job: Job, var next: Long) { var waits = false }
class KxSharedLog<T>(val replay: Int, val capacity: Int, val overflow: BufferOverflow) {
    // The elements from index head on: first the buffered ones, up to end, then those of waiting emitters.
    val log = ArrayList<KxShared<T>>()
    var head = 0L
    var end = 0L
    // Where a new collector starts.
    var replayFrom = 0L
    val subscribers = ArrayList<KxSubscriber>()
    val count = KxState<Int>(0)
    private fun slowest(): Long {
        var m = -1L
        for (s in subscribers) if (m < 0L || s.next < m) m = s.next
        return m
    }
    private fun canTake(s: KxSubscriber): Boolean = s.next < end || (capacity == 0 && s.next == end && head + log.size > end)
    // Brings the log up to date after an emission or a step of a collector: takes in the elements of waiting emitters
    // there is room for, drops what nobody will read, and resumes the coroutines this concerns.
    private fun settle() {
        while (head + log.size > end) {
            val low = slowest()
            // Without a buffer an emitter waits until every collector took its element.
            if (low >= 0L && low <= end && end - low >= capacity) break
            val x = log[(end - head).toInt()]
            val e = x.emitter
            x.emitter = null
            end++
            if (e != null) KxSched.wake(e)
        }
        if (end - replay > replayFrom) replayFrom = end - replay
        val low = slowest()
        val keep = if (low >= 0L && low < replayFrom) low else replayFrom
        while (head < keep && log.size > 0) { log.removeAt(0); head++ }
        for (s in subscribers) if (s.waits && canTake(s)) { s.waits = false; KxSched.wake(s.job) }
    }
    fun offer(x: T): Boolean {
        val low = slowest()
        if (low >= 0L && end - low >= capacity) {
            if (overflow == BufferOverflow.SUSPEND) return false
            if (overflow == BufferOverflow.DROP_LATEST) return true
            for (s in subscribers) if (s.next <= end - capacity) s.next = end - capacity + 1
        }
        log.add(KxShared<T>(x, null))
        end++
        settle()
        return true
    }
    suspend fun put(x: T) {
        if (offer(x)) return
        val item = KxShared<T>(x, KxSched.me())
        log.add(item)
        settle()
        try { while (item.emitter != null) kxSuspend() }
        finally { if (item.emitter != null) withdraw(item) }
    }
    // The emitter was cancelled: collectors that did not take its element yet do not get it.
    private fun withdraw(item: KxShared<T>) {
        var i = 0
        while (log[i] !== item) i++
        log.removeAt(i)
        for (s in subscribers) if (s.next > head + i) s.next--
        settle()
    }
    suspend fun follow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) {
        val me = KxSched.me()
        val s = KxSubscriber(me, replayFrom)
        subscribers.add(s)
        count.put(subscribers.size)
        try {
            subscribed(out)
            while (true) {
                while (!canTake(s)) { s.waits = true; kxSuspend() }
                if (me.cancelling()) throw CancellationException("Job was cancelled")
                val x = log[(s.next - head).toInt()].value
                s.next++
                settle()
                out.emit(x)
            }
        } finally {
            var i = subscribers.size - 1
            while (i >= 0) { if (subscribers[i] === s) subscribers.removeAt(i); i-- }
            count.put(subscribers.size)
            settle()
        }
    }
    fun cache(): List<T> { val r = ArrayList<T>(); var i = replayFrom; while (i < end) { r.add(log[(i - head).toInt()].value); i++ }; return r }
    fun forget() { replayFrom = end; settle() }
}
abstract class SharedFlow<T>(run: suspend (FlowCollector<T>) -> Unit) : Flow<T>(run) {
    abstract val replayCache: List<T>
    // Collects like the flow itself, with an action between the subscription and the first element.
    abstract suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit)
}
class KxSubscribing<T>(val src: SharedFlow<T>, val action: suspend (FlowCollector<T>) -> Unit) : SharedFlow<T>({ out: FlowCollector<T> -> src.kxFollow(out, action) }) {
    override val replayCache: List<T> get() = src.replayCache
    override suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) { src.kxFollow(out) { subscribed(it); action(it) } }
}
fun <T> SharedFlow<T>.onSubscription(action: suspend FlowCollector<T>.() -> Unit): SharedFlow<T> = KxSubscribing<T>(this) { out -> action(out) }
open class KxSharedFlow<T>(val kxLog: KxSharedLog<T>) : SharedFlow<T>({ out: FlowCollector<T> -> kxLog.follow(out) { } }) {
    override val replayCache: List<T> get() = kxLog.cache()
    override suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) { kxLog.follow(out, subscribed) }
}
fun <T> kxSharedLog(replay: Int, extra: Int, overflow: BufferOverflow): KxSharedLog<T> {
    if (replay < 0) throw IllegalArgumentException("replay cannot be negative, but was " + replay)
    if (extra < 0) throw IllegalArgumentException("extraBufferCapacity cannot be negative, but was " + extra)
    if (replay == 0 && extra == 0 && overflow != BufferOverflow.SUSPEND) throw IllegalArgumentException("replay or extraBufferCapacity must be positive with non-default onBufferOverflow strategy " + overflow)
    val total = replay + extra
    return KxSharedLog<T>(replay, if (total < 0) 2147483647 else total, overflow)
}
class MutableSharedFlow<T>(replay: Int = 0, extraBufferCapacity: Int = 0, onBufferOverflow: BufferOverflow = BufferOverflow.SUSPEND) : KxSharedFlow<T>(kxSharedLog<T>(replay, extraBufferCapacity, onBufferOverflow)) {
    val subscriptionCount: StateFlow<Int> get() = StateFlow<Int>(kxLog.count)
    suspend fun emit(value: T) { kxLog.put(value) }
    fun tryEmit(value: T): Boolean = kxLog.offer(value)
    fun resetReplayCache() { kxLog.forget() }
    fun asSharedFlow(): SharedFlow<T> = this
}
// ---- StateFlow: a value and the collectors waiting for another one ----
class KxState<T>(var value: T) {
    val waiting = ArrayList<Job>()
    // The number of collectors, for those who ask for it: itself a state, so made on demand.
    var collectors = 0
    var count: KxState<Int>? = null
    fun put(x: T) { if (x != value) { value = x; KxSched.wakeAll(waiting) } }
    private fun add(n: Int) { collectors += n; val c = count; if (c != null) c.put(collectors) }
    fun counted(): KxState<Int> {
        val c = count
        if (c != null) return c
        val made = KxState<Int>(collectors)
        count = made
        return made
    }
    // A slow collector sees the latest value only, and never the same one twice in a row.
    suspend fun follow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) {
        val seen = ArrayList<T>()
        val me = KxSched.me()
        add(1)
        try {
            subscribed(out)
            while (true) {
                val x = value
                if (seen.size == 0) { seen.add(x); out.emit(x) }
                else if (seen[0] != x) { seen[0] = x; out.emit(x) }
                else { waiting.add(me); try { kxSuspend() } finally { kxForget(waiting, me) } }
            }
        } finally { add(-1) }
    }
}
open class StateFlow<T>(val kxState: KxState<T>) : SharedFlow<T>({ out: FlowCollector<T> -> kxState.follow(out) { } }) {
    open val value: T get() = kxState.value
    override val replayCache: List<T> get() { val r = ArrayList<T>(); r.add(kxState.value); return r }
    override suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) { kxState.follow(out, subscribed) }
}
class MutableStateFlow<T>(initial: T) : StateFlow<T>(KxState<T>(initial)) {
    override var value: T
        get() = kxState.value
        set(x) { kxState.put(x) }
    val subscriptionCount: StateFlow<Int> get() = StateFlow<Int>(kxState.counted())
    fun compareAndSet(expect: T, update: T): Boolean { if (kxState.value != expect) return false; kxState.put(update); return true }
    suspend fun emit(value: T) { kxState.put(value) }
    fun tryEmit(value: T): Boolean { kxState.put(value); return true }
    fun update(function: (T) -> T) { kxState.put(function(kxState.value)) }
    fun updateAndGet(function: (T) -> T): T { kxState.put(function(kxState.value)); return kxState.value }
    fun getAndUpdate(function: (T) -> T): T { val old = kxState.value; kxState.put(function(old)); return old }
    fun asStateFlow(): StateFlow<T> = this
}
// ---- shareIn, stateIn: one collector of a cold flow serves many ----
class SharingStarted(val kind: Int, val stopTimeout: Long, val replayExpiration: Long) {
    companion object {
        val Eagerly = SharingStarted(0, 0L, 0L)
        val Lazily = SharingStarted(1, 0L, 0L)
        fun WhileSubscribed(stopTimeoutMillis: Long = 0L, replayExpirationMillis: Long = 9223372036854775807L): SharingStarted {
            if (stopTimeoutMillis < 0L) throw IllegalArgumentException("stopTimeout(" + stopTimeoutMillis + " ms) cannot be negative")
            if (replayExpirationMillis < 0L) throw IllegalArgumentException("replayExpiration(" + replayExpirationMillis + " ms) cannot be negative")
            return SharingStarted(2, stopTimeoutMillis, replayExpirationMillis)
        }
    }
}
// Runs collect while the policy wants it; reset is for the end of the replay expiration.
suspend fun SharingStarted.kxShare(count: KxState<Int>, collect: suspend () -> Unit, reset: () -> Unit) {
    val policy = this
    val subscribers = StateFlow<Int>(count)
    if (policy.kind == 1) subscribers.filter { it > 0 }.first()
    if (policy.kind < 2) { collect(); return }
    coroutineScope {
        var job: Job? = null
        var stopping: Job? = null
        subscribers.map { it > 0 }.dropWhile { !it }.distinctUntilChanged().collectLatest { on ->
            // A collector that came back within the timeout finds the upstream still running.
            if (on) {
                val old = stopping
                if (old != null) old.join()
                if (job == null) job = launch { collect() }
            } else {
                delay(policy.stopTimeout)
                val old = job
                job = null
                stopping = old
                if (old != null) old.cancelAndJoin()
                if (policy.replayExpiration < 9223372036854775807L) { delay(policy.replayExpiration); reset() }
            }
        }
    }
}
fun <T> Flow<T>.shareIn(scope: CoroutineScope, started: SharingStarted, replay: Int = 0): SharedFlow<T> {
    val src = this
    val shared = MutableSharedFlow<T>(replay, if (replay < 64) 64 - replay else 0)
    scope.launch { started.kxShare(shared.kxLog.count, { src.collect { shared.emit(it) } }, { shared.resetReplayCache() }) }
    return shared
}
fun <T> Flow<T>.stateIn(scope: CoroutineScope, started: SharingStarted, initialValue: T): StateFlow<T> {
    val src = this
    val state = KxState<T>(initialValue)
    scope.launch { started.kxShare(state.counted(), { src.collect { state.put(it) } }, { state.put(initialValue) }) }
    return StateFlow<T>(state)
}
// Waits for the first element, which is the initial value.
suspend fun <T> Flow<T>.kxa1_stateIn(scope: CoroutineScope): StateFlow<T> {
    val src = this
    val made = ArrayList<KxState<T>>()
    val ready = Channel<Int>(1)
    scope.launch {
        try { src.collect { if (made.size == 0) { made.add(KxState<T>(it)); ready.send(0) } else made[0].put(it) } }
        catch (e: Throwable) { ready.close(e); throw e }
        ready.close(NoSuchElementException("Expected at least one element"))
    }
    ready.receive()
    return StateFlow<T>(made[0])
}
"""

/** Apart from [KOTLINX_FLOW]: it needs the sets of the library. */
val KOTLINX_FLOW_SET = """
suspend fun <T> Flow<T>.toSet(): Set<T> = toList().toSet()
"""

/** `kotlinx.coroutines.sync`, on the scheduler of [KOTLINX_COROUTINES]. */
val KOTLINX_SYNC = """
class KxPermitWaiter(val job: Job) { var granted = false }
interface Semaphore {
    val availablePermits: Int
    suspend fun acquire()
    fun tryAcquire(): Boolean
    fun release()
}
class KxSemaphore(val permits: Int, acquired: Int) : Semaphore {
    var free = permits - acquired
    val waiters = ArrayList<KxPermitWaiter>()
    override val availablePermits: Int get() = free
    override fun tryAcquire(): Boolean {
        if (free == 0) return false
        free--
        return true
    }
    override suspend fun acquire() {
        if (tryAcquire()) return
        val w = KxPermitWaiter(KxSched.me())
        waiters.add(w)
        try {
            // Something else may resume the job first (a timer left by an earlier wait that was given up).
            while (!w.granted) kxSuspend()
        } catch (e: Throwable) {
            // Cancelled after the permit was handed over: it goes to the next waiter.
            if (w.granted) release() else waiters.remove(w)
            throw e
        }
    }
    // A permit goes straight to the first waiter, so that nobody can take it before that waiter runs.
    override fun release() {
        if (waiters.size > 0) {
            val w = waiters.removeAt(0)
            w.granted = true
            KxSched.wake(w.job)
            return
        }
        if (free == permits) throw IllegalStateException("The number of released permits cannot be greater than " + permits)
        free++
    }
}
fun Semaphore(permits: Int, acquiredPermits: Int = 0): Semaphore {
    if (permits <= 0) throw IllegalArgumentException("Semaphore should have at least 1 permit, but had " + permits)
    if (acquiredPermits < 0 || acquiredPermits > permits) throw IllegalArgumentException("The number of acquired permits should be in 0.." + permits)
    return KxSemaphore(permits, acquiredPermits)
}
suspend fun <T> Semaphore.withPermit(action: suspend () -> T): T {
    acquire()
    try { return action() } finally { release() }
}
interface Mutex {
    val isLocked: Boolean
    suspend fun lock(owner: Any? = null)
    fun tryLock(owner: Any? = null): Boolean
    fun holdsLock(owner: Any): Boolean
    fun unlock(owner: Any? = null)
}
class KxMutex(locked: Boolean) : Mutex {
    val permit = KxSemaphore(1, if (locked) 1 else 0)
    var holder: Any? = null
    override val isLocked: Boolean get() = permit.free == 0
    // Owners are compared by identity. Strings and numbers have none here: two boxes of one value are the same owner.
    private fun isHolder(owner: Any): Boolean {
        val h = holder
        if (h == null) return false
        return kxSame(h, owner) || ((owner is String || owner is Int || owner is Long || owner is Char) && h == owner)
    }
    private fun checkOwner(owner: Any?) {
        if (owner != null && isLocked && isHolder(owner)) throw IllegalStateException("This mutex is already locked by the specified owner: " + owner)
    }
    override suspend fun lock(owner: Any?) {
        checkOwner(owner)
        permit.acquire()
        holder = owner
    }
    override fun tryLock(owner: Any?): Boolean {
        checkOwner(owner)
        if (!permit.tryAcquire()) return false
        holder = owner
        return true
    }
    override fun holdsLock(owner: Any): Boolean = isLocked && isHolder(owner)
    override fun unlock(owner: Any?) {
        if (!isLocked) throw IllegalStateException("This mutex is not locked")
        if (owner != null && !isHolder(owner)) throw IllegalStateException("This mutex is locked by " + holder + ", but " + owner + " is expected")
        holder = null
        permit.release()
    }
}
fun Mutex(locked: Boolean = false): Mutex = KxMutex(locked)
suspend fun <T> Mutex.withLock(owner: Any? = null, action: suspend () -> T): T {
    lock(owner)
    try { return action() } finally { unlock(owner) }
}
"""

/** `AutoCloseable` and `use`. */
val CLOSEABLE = """
interface AutoCloseable { fun close() }
class KxCloseable(val action: () -> Unit) : AutoCloseable { override fun close() { action() } }
fun AutoCloseable(closeAction: () -> Unit): AutoCloseable = KxCloseable(closeAction)
fun <T : AutoCloseable?, R> T.use(block: (T) -> R): R {
    var failure: Throwable? = null
    try { return block(this) } catch (e: Throwable) { failure = e; throw e } finally {
        val f = failure
        if (this != null) {
            if (f == null) close() else try { close() } catch (e: Throwable) { f.addSuppressed(e) }
        }
    }
}
"""
