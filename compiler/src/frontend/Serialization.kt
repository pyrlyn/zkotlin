package zkotlin

/*
 * kotlinx.serialization: the library part, written in Kotlin and merged into a program that uses it (like Prelude.kt),
 * and the counterpart of the compiler plugin, which writes the serializers.
 *
 * `@Serializable` classes, objects, enums and sealed hierarchies get a generated `KSerializer`; `Json` encodes and
 * decodes with one, with the settings of `Json { ... }`; `JsonElement` is the tree. The serializer of a type
 * (`serializer<T>()`, `Json.encodeToString(x)`) is put together by the backend, see `serializerOf`.
 *
 * JSON is the only format, so an [Encoder] and a [Decoder] work on the tree: encoding a value leaves its element in
 * `kxOut`, and decoding reads the element in `kxEl`. One of each is enough for a whole document.
 */
val KOTLINX_SERIALIZATION = """
open class SerializationException(message: String) : IllegalArgumentException(message)
class MissingFieldException(message: String) : SerializationException(message)
fun kxJsonQuote(s: String, sb: StringBuilder) {
    sb.append('"')
    for (c in s) {
        if (c == '"') sb.append("\\\"") else if (c == '\\') sb.append("\\\\") else if (c == '\n') sb.append("\\n")
        else if (c == '\t') sb.append("\\t") else if (c == '\r') sb.append("\\r") else if (c == '\b') sb.append("\\b")
        else if (c == '\u000c') sb.append("\\f") else if (c < ' ') { sb.append("\\u00"); sb.append(if (c.code < 16) "0" else "1"); sb.append("0123456789abcdef"[c.code % 16]) }
        else sb.append(c)
    }
    sb.append('"')
}
sealed interface JsonElement {
    // `indent` is null for compact output.
    fun kxWrite(sb: StringBuilder, indent: String?, depth: Int)
    override fun toString(): String
}
fun kxJsonLine(sb: StringBuilder, indent: String?, depth: Int) { if (indent != null) { sb.append('\n'); for (i in 0 until depth) sb.append(indent) } }
open class JsonPrimitive(val content: String, val isString: Boolean) : JsonElement {
    constructor(value: String) : this(value, true)
    constructor(value: Int) : this("" + value, false)
    constructor(value: Long) : this("" + value, false)
    constructor(value: Double) : this("" + value, false)
    constructor(value: Boolean) : this("" + value, false)
    override fun kxWrite(sb: StringBuilder, indent: String?, depth: Int) { if (isString) kxJsonQuote(content, sb) else sb.append(content) }
    override fun toString(): String { val sb = StringBuilder(); kxWrite(sb, null, 0); return sb.toString() }
    override fun equals(other: Any?): Boolean = other is JsonPrimitive && other.isString == isString && other.content == content
    override fun hashCode(): Int = content.hashCode()
}
object JsonNull : JsonPrimitive("null", false)
fun kxBadLiteral(what: String, s: String): NumberFormatException {
    if (what == "int" || what == "long") for (c in s) if (c != '-' && (c < '0' || c > '9')) return NumberFormatException("Unexpected symbol '" + c + "' in numeric literal at path: $")
    return NumberFormatException("Failed to parse " + what + " for input '" + s + "'")
}
val JsonPrimitive.intOrNull: Int? get() = content.toIntOrNull()
val JsonPrimitive.longOrNull: Long? get() = content.toLongOrNull()
val JsonPrimitive.doubleOrNull: Double? get() = content.toDoubleOrNull()
val JsonPrimitive.floatOrNull: Float? get() = content.toFloatOrNull()
val JsonPrimitive.booleanOrNull: Boolean? get() = if (content.lowercase() == "true") true else if (content.lowercase() == "false") false else null
val JsonPrimitive.contentOrNull: String? get() = if (this is JsonNull) null else content
val JsonPrimitive.int: Int get() = content.toIntOrNull() ?: throw kxBadLiteral("int", content)
val JsonPrimitive.long: Long get() = content.toLongOrNull() ?: throw kxBadLiteral("long", content)
val JsonPrimitive.double: Double get() = content.toDoubleOrNull() ?: throw kxBadLiteral("double", content)
val JsonPrimitive.float: Float get() = content.toFloatOrNull() ?: throw kxBadLiteral("float", content)
val JsonPrimitive.boolean: Boolean get() = booleanOrNull ?: throw IllegalStateException(content + " does not represent a Boolean")
class JsonArray(val kxItems: List<JsonElement>) : JsonElement {
    val size: Int get() = kxItems.size
    fun isEmpty(): Boolean = kxItems.isEmpty()
    operator fun get(index: Int): JsonElement = kxItems[index]
    override fun kxWrite(sb: StringBuilder, indent: String?, depth: Int) {
        sb.append('[')
        for (i in 0 until kxItems.size) { if (i > 0) sb.append(','); kxJsonLine(sb, indent, depth + 1); kxItems[i].kxWrite(sb, indent, depth + 1) }
        if (kxItems.size > 0) kxJsonLine(sb, indent, depth)
        sb.append(']')
    }
    override fun toString(): String { val sb = StringBuilder(); kxWrite(sb, null, 0); return sb.toString() }
    override fun equals(other: Any?): Boolean {
        if (other !is JsonArray || other.size != size) return false
        for (i in 0 until size) if (other.kxItems[i] != kxItems[i]) return false
        return true
    }
    override fun hashCode(): Int { var h = 1; for (x in kxItems) h = 31 * h + x.hashCode(); return h }
}
class JsonObject(val kxMap: Map<String, JsonElement>) : JsonElement {
    val size: Int get() = kxMap.size
    val keys: Set<String> get() = kxMap.keys.toSet()
    val values: List<JsonElement> get() = kxMap.values.toList()
    val entries: List<Map.Entry<String, JsonElement>> get() = kxMap.entries
    fun isEmpty(): Boolean = kxMap.isEmpty()
    operator fun get(key: String): JsonElement? = kxMap[key]
    fun getValue(key: String): JsonElement = kxMap[key] ?: throw NoSuchElementException("Key " + key + " is missing in the map.")
    fun containsKey(key: String): Boolean = kxMap.containsKey(key)
    operator fun contains(key: String): Boolean = kxMap.containsKey(key)
    override fun kxWrite(sb: StringBuilder, indent: String?, depth: Int) {
        sb.append('{')
        var first = true
        for ((k, v) in kxMap) {
            if (first) first = false else sb.append(',')
            kxJsonLine(sb, indent, depth + 1); kxJsonQuote(k, sb); sb.append(if (indent == null) ":" else ": "); v.kxWrite(sb, indent, depth + 1)
        }
        if (!first) kxJsonLine(sb, indent, depth)
        sb.append('}')
    }
    override fun toString(): String { val sb = StringBuilder(); kxWrite(sb, null, 0); return sb.toString() }
    override fun equals(other: Any?): Boolean {
        if (other !is JsonObject || other.size != size) return false
        for ((k, v) in kxMap) { val o = other.kxMap[k]; if (o == null || o != v) return false }
        return true
    }
    override fun hashCode(): Int { var h = 0; for ((k, v) in kxMap) h += k.hashCode() xor v.hashCode(); return h }
}
fun kxElementName(e: JsonElement): String = "kotlinx.serialization.json." + (if (e is JsonObject) "JsonObject" else if (e is JsonArray) "JsonArray" else if (e is JsonNull) "JsonNull" else "JsonLiteral")
fun kxNotA(e: JsonElement, what: String): IllegalArgumentException = IllegalArgumentException("Element class " + kxElementName(e) + " is not a " + what)
val JsonElement.jsonPrimitive: JsonPrimitive get() { if (this is JsonPrimitive) return this; throw kxNotA(this, "JsonPrimitive") }
val JsonElement.jsonArray: JsonArray get() { if (this is JsonArray) return this; throw kxNotA(this, "JsonArray") }
val JsonElement.jsonObject: JsonObject get() { if (this is JsonObject) return this; throw kxNotA(this, "JsonObject") }
class JsonObjectBuilder {
    val kxMap = LinkedHashMap<String, JsonElement>()
    fun put(key: String, element: JsonElement) { kxMap[key] = element }
    fun put(key: String, value: String?) { kxMap[key] = if (value == null) JsonNull else JsonPrimitive(value, true) }
    fun put(key: String, value: Int) { kxMap[key] = JsonPrimitive(value) }
    fun put(key: String, value: Long) { kxMap[key] = JsonPrimitive(value) }
    fun put(key: String, value: Double) { kxMap[key] = JsonPrimitive(value) }
    fun put(key: String, value: Boolean) { kxMap[key] = JsonPrimitive(value) }
    fun putJsonObject(key: String, builderAction: JsonObjectBuilder.() -> Unit) { kxMap[key] = buildJsonObject(builderAction) }
    fun putJsonArray(key: String, builderAction: JsonArrayBuilder.() -> Unit) { kxMap[key] = buildJsonArray(builderAction) }
}
class JsonArrayBuilder {
    val kxItems = ArrayList<JsonElement>()
    fun add(element: JsonElement) { kxItems.add(element) }
    fun add(value: String?) { kxItems.add(if (value == null) JsonNull else JsonPrimitive(value, true)) }
    fun add(value: Int) { kxItems.add(JsonPrimitive(value)) }
    fun add(value: Long) { kxItems.add(JsonPrimitive(value)) }
    fun add(value: Double) { kxItems.add(JsonPrimitive(value)) }
    fun add(value: Boolean) { kxItems.add(JsonPrimitive(value)) }
    fun addJsonObject(builderAction: JsonObjectBuilder.() -> Unit) { kxItems.add(buildJsonObject(builderAction)) }
    fun addJsonArray(builderAction: JsonArrayBuilder.() -> Unit) { kxItems.add(buildJsonArray(builderAction)) }
}
fun buildJsonObject(builderAction: JsonObjectBuilder.() -> Unit): JsonObject { val b = JsonObjectBuilder(); b.builderAction(); return JsonObject(b.kxMap) }
fun buildJsonArray(builderAction: JsonArrayBuilder.() -> Unit): JsonArray { val b = JsonArrayBuilder(); b.builderAction(); return JsonArray(b.kxItems) }
// Which subclasses an open hierarchy knows. Their serializers are in the generated code, so names are enough here.
class SerializersModule(builderAction: SerializersModuleBuilder.() -> Unit) {
    val kxKnown: Set<String>
    init { val b = SerializersModuleBuilder(); b.builderAction(); kxKnown = b.kxKnown }
    fun kxHas(base: String, sub: String): Boolean = kxKnown.contains(base + "/" + sub)
    operator fun plus(other: SerializersModule): SerializersModule { val a = this; return SerializersModule { include(a); include(other) } }
}
class SerializersModuleBuilder {
    val kxKnown = mutableSetOf<String>()
    fun include(module: SerializersModule) { for (k in module.kxKnown) kxKnown.add(k) }
    fun kxPolymorphic(base: String, builderAction: PolymorphicModuleBuilder.() -> Unit) { val b = PolymorphicModuleBuilder(base, kxKnown); b.builderAction() }
}
class PolymorphicModuleBuilder(val kxBase: String, val kxKnown: MutableSet<String>) {
    fun kxSubclass(name: String) { kxKnown.add(kxBase + "/" + name) }
}
fun EmptySerializersModule(): SerializersModule = SerializersModule { }
fun kxUnregistered(sub: String, base: String): String = "Serializer for subclass '" + sub + "' is not found in the polymorphic scope of '" + base + "'"
fun kxRegisterHint(sub: String, base: String): String = "\nCheck if class with serial name '" + sub + "' exists and serializer is registered in a corresponding SerializersModule." +
    "\nTo be registered automatically, class '" + sub + "' has to be '@Serializable', and the base class '" + base + "' has to be sealed and '@Serializable'."
class JsonBuilder {
    var encodeDefaults = false
    var explicitNulls = true
    var ignoreUnknownKeys = false
    var isLenient = false
    var prettyPrint = false
    var prettyPrintIndent = "    "
    var coerceInputValues = false
    var classDiscriminator = "type"
    var allowSpecialFloatingPointValues = false
    var allowTrailingComma = false
    var allowComments = false
    var decodeEnumsCaseInsensitive = false
    var serializersModule = SerializersModule { }
    fun kxCopy(o: JsonBuilder) {
        encodeDefaults = o.encodeDefaults; explicitNulls = o.explicitNulls; ignoreUnknownKeys = o.ignoreUnknownKeys; isLenient = o.isLenient
        prettyPrint = o.prettyPrint; prettyPrintIndent = o.prettyPrintIndent; coerceInputValues = o.coerceInputValues
        classDiscriminator = o.classDiscriminator; allowSpecialFloatingPointValues = o.allowSpecialFloatingPointValues
        allowTrailingComma = o.allowTrailingComma; allowComments = o.allowComments; decodeEnumsCaseInsensitive = o.decodeEnumsCaseInsensitive; serializersModule = o.serializersModule
    }
}
class KxJsonParser(val s: String, val conf: JsonBuilder) {
    var i = 0
    fun fail(msg: String, hint: String = ""): SerializationException = SerializationException("Unexpected JSON token at offset " + i + ": " + msg + " at path: $" + hint + "\nJSON input: " + s)
    fun trailing(what: String): SerializationException = fail("Trailing comma before the end of JSON " + what, "\nTrailing commas are non-complaint JSON and not allowed by default. Use 'allowTrailingComma = true' in 'Json {}' builder to support them.")
    fun ws() {
        while (i < s.length) {
            if (s[i] == ' ' || s[i] == '\n' || s[i] == '\t' || s[i] == '\r') { i++; continue }
            if (!conf.allowComments || s[i] != '/' || i + 1 >= s.length) return
            if (s[i + 1] == '/') { while (i < s.length && s[i] != '\n') i++; continue }
            if (s[i + 1] != '*') return
            val end = s.indexOf("*/", i + 2)
            if (end < 0) throw fail("Expected end of the block comment: \"*/\", but had EOF instead")
            i = end + 2
        }
    }
    fun at(c: Char): Boolean = i < s.length && s[i] == c
    fun expect(c: Char, what: String) { ws(); if (!at(c)) throw fail("Expected " + what + " '" + c + "', but had '" + (if (i < s.length) s[i].toString() else "EOF") + "' instead"); i++ }
    // Only these end an unquoted literal.
    fun ends(c: Char): Boolean = c == ',' || c == ':' || c == '{' || c == '}' || c == '[' || c == ']' || c == '"' || c == ' ' || c == '\n' || c == '\t' || c == '\r'
    fun literal(): String {
        val st = i
        while (i < s.length && !ends(s[i])) i++
        if (st == i) throw fail("Expected beginning of the string, but got " + s[i])
        return s.substring(st, i)
    }
    fun str(): String {
        expect('"', "quotation mark")
        // Text without escapes is taken in one piece.
        val st = i
        while (i < s.length && s[i] != '"' && s[i] != '\\') i++
        if (at('"')) { i++; return s.substring(st, i - 1) }
        val sb = StringBuilder(); sb.append(s.substring(st, i))
        while (true) {
            if (i >= s.length) throw fail("Expected quotation mark '\"', but had 'EOF' instead")
            val c = s[i]; i++
            if (c == '"') break
            if (c != '\\') { sb.append(c); continue }
            if (i >= s.length) throw fail("Expected escape sequence to continue, got EOF")
            val e = s[i]; i++
            if (e == 'n') sb.append('\n') else if (e == 't') sb.append('\t') else if (e == 'r') sb.append('\r') else if (e == 'b') sb.append('\b') else if (e == 'f') sb.append('\u000c')
            else if (e == '"' || e == '\\' || e == '/') sb.append(e)
            else if (e == 'u') {
                val hi = hex()
                // Two escaped surrogates are one character.
                if (hi in 0xD800..0xDBFF && i + 1 < s.length && s[i] == '\\' && s[i + 1] == 'u') {
                    i += 2
                    val code = 0x10000 + ((hi - 0xD800) shl 10) + (hex() - 0xDC00)
                    for (b in listOf(0xF0 or (code shr 18), 0x80 or ((code shr 12) and 63), 0x80 or ((code shr 6) and 63), 0x80 or (code and 63))) sb.append((0xDC00 + b).toChar())
                } else sb.append(hi.toChar())
            } else throw fail("Invalid escaped char '" + e + "'")
        }
        return sb.toString()
    }
    fun hex(): Int {
        if (i + 4 > s.length) throw fail("Unexpected EOF during unicode escape")
        var code = 0
        for (k in 0 until 4) {
            val h = s[i + k]
            val d = if (h >= '0' && h <= '9') h - '0' else if (h >= 'a' && h <= 'f') h - 'a' + 10 else if (h >= 'A' && h <= 'F') h - 'A' + 10 else throw fail("Invalid toHexChar char '" + h + "' in unicode escape")
            code = code * 16 + d
        }
        i += 4
        return code
    }
    // After an element: true if another one follows.
    fun more(end: Char, what: String): Boolean {
        ws()
        if (!at(',')) { if (at(end)) { i++; return false }; throw fail("Expected end of the " + what + " or comma") }
        val comma = i
        i++; ws()
        if (!at(end)) return true
        if (!conf.allowTrailingComma) { i = comma; throw trailing(what) }
        i++
        return false
    }
    fun value(): JsonElement {
        ws()
        if (i >= s.length) throw SerializationException("Cannot read Json element because of unexpected end of the input at path: $\nJSON input: " + s)
        if (at('{')) {
            i++; ws()
            val m = LinkedHashMap<String, JsonElement>()
            if (at('}')) { i++; return JsonObject(m) }
            do { ws(); val k = if (conf.isLenient && !at('"')) literal() else str(); expect(':', "colon"); m[k] = value() } while (more('}', "object"))
            return JsonObject(m)
        }
        if (at('[')) {
            i++; ws()
            val xs = ArrayList<JsonElement>()
            if (at(']')) { i++; return JsonArray(xs) }
            do { xs.add(value()) } while (more(']', "array"))
            return JsonArray(xs)
        }
        if (at('"')) return JsonPrimitive(str(), true)
        val lit = literal()
        return if (lit == "null") JsonNull else JsonPrimitive(lit, false)
    }
    fun parse(): JsonElement { val v = value(); ws(); if (i != s.length) throw fail("Expected EOF after parsing, but had " + s[i] + " instead"); return v }
}
class SerialDescriptor(val serialName: String, val kind: String, val kxNames: List<String>) {
    val elementsCount: Int get() = kxNames.size
    fun getElementName(index: Int): String = kxNames[index]
    fun getElementIndex(name: String): Int { val i = kxNames.indexOf(name); return if (i < 0) CompositeDecoder.UNKNOWN_NAME else i }
}
object SerialKind { val ENUM = "ENUM" }
object PrimitiveKind {
    val BOOLEAN = "BOOLEAN"; val BYTE = "BYTE"; val CHAR = "CHAR"; val SHORT = "SHORT"; val INT = "INT"; val LONG = "LONG"; val FLOAT = "FLOAT"; val DOUBLE = "DOUBLE"; val STRING = "STRING"
}
fun PrimitiveSerialDescriptor(serialName: String, kind: String): SerialDescriptor = SerialDescriptor(serialName, kind, emptyList<String>())
class ClassSerialDescriptorBuilder {
    val kxNames = ArrayList<String>()
    fun element(elementName: String, descriptor: SerialDescriptor) { kxNames.add(elementName) }
    fun <T> element(elementName: String) { kxNames.add(elementName) }
}
fun buildClassSerialDescriptor(serialName: String, builderAction: ClassSerialDescriptorBuilder.() -> Unit): SerialDescriptor {
    val b = ClassSerialDescriptorBuilder(); b.builderAction()
    return SerialDescriptor(serialName, "CLASS", b.kxNames)
}
interface KSerializer<T> {
    val descriptor: SerialDescriptor
    fun serialize(encoder: Encoder, value: T)
    fun deserialize(decoder: Decoder): T
}
open class Encoder(val kxJson: Json) {
    var kxOut: JsonElement = JsonNull
    fun kxNumber(text: String, finite: Boolean) {
        if (!finite && !kxJson.configuration.allowSpecialFloatingPointValues) throw SerializationException("Unexpected special floating-point value " + text + ". By default, non-finite floating point values are prohibited because they do not conform JSON specification.\nIt is possible to deserialize them using 'JsonBuilder.allowSpecialFloatingPointValues = true'")
        kxOut = JsonPrimitive(text, false)
    }
    fun encodeNull() { kxOut = JsonNull }
    fun encodeBoolean(value: Boolean) { kxOut = JsonPrimitive(value) }
    fun encodeByte(value: Byte) { kxOut = JsonPrimitive("" + value, false) }
    fun encodeShort(value: Short) { kxOut = JsonPrimitive("" + value, false) }
    fun encodeInt(value: Int) { kxOut = JsonPrimitive(value) }
    fun encodeLong(value: Long) { kxOut = JsonPrimitive(value) }
    fun encodeFloat(value: Float) { kxNumber("" + value, value.isFinite()) }
    fun encodeDouble(value: Double) { kxNumber("" + value, value.isFinite()) }
    fun encodeChar(value: Char) { kxOut = JsonPrimitive(value.toString(), true) }
    fun encodeString(value: String) { kxOut = JsonPrimitive(value, true) }
    fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int) { encodeString(enumDescriptor.getElementName(index)) }
    fun <T> encodeSerializableValue(serializer: KSerializer<T>, value: T) { serializer.serialize(this, value) }
    fun beginStructure(descriptor: SerialDescriptor): CompositeEncoder = CompositeEncoder(this)
}
class JsonEncoder(val json: Json) : Encoder(json) {
    fun encodeJsonElement(element: JsonElement) { kxOut = element }
}
class CompositeEncoder(val kxTo: Encoder) {
    val kxMap = LinkedHashMap<String, JsonElement>()
    fun <T> kxField(name: String, serializer: KSerializer<T>, value: T) {
        serializer.serialize(kxTo, value)
        val out = kxTo.kxOut
        if (out !is JsonNull || kxTo.kxJson.configuration.explicitNulls) kxMap[name] = out
    }
    fun encodeBooleanElement(descriptor: SerialDescriptor, index: Int, value: Boolean) { kxTo.encodeBoolean(value); kxMap[descriptor.getElementName(index)] = kxTo.kxOut }
    fun encodeIntElement(descriptor: SerialDescriptor, index: Int, value: Int) { kxTo.encodeInt(value); kxMap[descriptor.getElementName(index)] = kxTo.kxOut }
    fun encodeLongElement(descriptor: SerialDescriptor, index: Int, value: Long) { kxTo.encodeLong(value); kxMap[descriptor.getElementName(index)] = kxTo.kxOut }
    fun encodeFloatElement(descriptor: SerialDescriptor, index: Int, value: Float) { kxTo.encodeFloat(value); kxMap[descriptor.getElementName(index)] = kxTo.kxOut }
    fun encodeDoubleElement(descriptor: SerialDescriptor, index: Int, value: Double) { kxTo.encodeDouble(value); kxMap[descriptor.getElementName(index)] = kxTo.kxOut }
    fun encodeCharElement(descriptor: SerialDescriptor, index: Int, value: Char) { kxTo.encodeChar(value); kxMap[descriptor.getElementName(index)] = kxTo.kxOut }
    fun encodeStringElement(descriptor: SerialDescriptor, index: Int, value: String) { kxTo.encodeString(value); kxMap[descriptor.getElementName(index)] = kxTo.kxOut }
    fun <T> encodeSerializableElement(descriptor: SerialDescriptor, index: Int, serializer: KSerializer<T>, value: T) { kxField(descriptor.getElementName(index), serializer, value) }
    fun shouldEncodeElementDefault(descriptor: SerialDescriptor, index: Int): Boolean = kxTo.kxJson.configuration.encodeDefaults
    fun endStructure(descriptor: SerialDescriptor) { kxEnd() }
    fun kxEnd() { kxTo.kxOut = JsonObject(kxMap) }
}
fun Encoder.encodeStructure(descriptor: SerialDescriptor, block: CompositeEncoder.() -> Unit) { val c = beginStructure(descriptor); c.block(); c.kxEnd() }
open class Decoder(val kxJson: Json, var kxEl: JsonElement, val kxFromText: Boolean) {
    // The steps from the root to the element, for messages.
    val kxPath = ArrayList<String>()
    fun kxAt(): String { val sb = StringBuilder(); sb.append('$'); for (p in kxPath) sb.append(p); return sb.toString() }
    fun kxFail(msg: String, hint: String = ""): SerializationException = SerializationException(msg + " at path: " + kxAt() + hint)
    fun kxMissing(o: JsonObject, type: String, required: List<String>): MissingFieldException {
        val absent = required.filter { !o.containsKey(it) }
        val at = if (kxFromText) " at path: " + kxAt() else ""
        return MissingFieldException(if (absent.size == 1) "Field '" + absent[0] + "' is required for type with serial name '" + type + "', but it was missing" + at
            else "Fields [" + absent.joinToString(", ") + "] are required for type with serial name '" + type + "', but they were missing" + at)
    }
    fun kxUnknownKey(key: String): SerializationException = SerializationException("Encountered an unknown key '" + key + "' at path: " + kxAt() + "\nUse 'ignoreUnknownKeys = true' in 'Json {}' builder or '@JsonIgnoreUnknownKeys' annotation to ignore unknown keys.")
    fun kxExpected(what: String): SerializationException = kxFail("Expected " + what + ", but had '" + kxEl.toString()[0] + "' instead")
    fun kxPrimitive(what: String): JsonPrimitive {
        val e = kxEl
        if (e is JsonPrimitive) return e
        throw kxExpected(what)
    }
    fun kxObject(): JsonObject {
        val e = kxEl
        if (e is JsonObject) return e
        throw kxExpected("start of the object '{'")
    }
    fun kxArray(): JsonArray {
        val e = kxEl
        if (e is JsonArray) return e
        throw kxExpected("start of the array '['")
    }
    fun <T> kxRead(step: String, element: JsonElement, serializer: KSerializer<T>): T {
        kxEl = element; kxPath.add(step)
        val r = serializer.deserialize(this)
        kxPath.removeAt(kxPath.size - 1)
        return r
    }
    // `coerceInputValues`: does the property take its default instead of this element?
    fun <T> kxCoerced(element: JsonElement, nullable: Boolean, serializer: KSerializer<T>): Boolean {
        if (element is JsonNull) return !nullable
        val d = serializer.descriptor
        return element is JsonPrimitive && (element.isString || kxJson.configuration.isLenient) && d.kind == SerialKind.ENUM && kxEntry(d, element.content) < 0
    }
    fun kxInteger(what: String, min: Long, max: Long): Long {
        val s = kxPrimitive("numeric literal").content; val v = s.toLongOrNull()
        if (v == null) for (c in s) if (c != '-' && (c < '0' || c > '9')) throw kxFail("Unexpected symbol '" + c + "' in numeric literal")
        if (v == null || v < min || v > max) throw kxFail("Failed to parse " + what + " for input '" + s + "'")
        return v
    }
    fun decodeBoolean(): Boolean {
        val p = kxPrimitive("valid boolean literal prefix")
        if (p.content == "true") return true
        if (p.content == "false") return false
        throw kxFail("Expected valid boolean literal prefix, but had '" + p.content + "'")
    }
    fun decodeByte(): Byte = kxInteger("byte", -128L, 127L).toByte()
    fun decodeShort(): Short = kxInteger("short", -32768L, 32767L).toShort()
    fun decodeInt(): Int = kxInteger("int", -2147483648L, 2147483647L).toInt()
    fun decodeLong(): Long = kxInteger("long", Long.MIN_VALUE, Long.MAX_VALUE)
    fun decodeDouble(): Double {
        val s = kxPrimitive("numeric literal").content; val v = s.toDoubleOrNull()
        if (v == null) throw kxFail("Failed to parse type 'double' for input '" + s + "'")
        if (!v.isFinite() && !kxJson.configuration.allowSpecialFloatingPointValues) throw kxFail("Unexpected special floating-point value " + s)
        return v
    }
    fun decodeFloat(): Float {
        val s = kxPrimitive("numeric literal").content; val v = s.toFloatOrNull()
        if (v == null) throw kxFail("Failed to parse type 'float' for input '" + s + "'")
        if (!v.isFinite() && !kxJson.configuration.allowSpecialFloatingPointValues) throw kxFail("Unexpected special floating-point value " + s)
        return v
    }
    fun decodeChar(): Char { val s = decodeString(); if (s.length != 1) throw kxFail("Expected single char, but got '" + s + "'"); return s[0] }
    fun decodeString(): String {
        val p = kxPrimitive("quotation mark '\"'")
        if (p.isString) return p.content
        if (p is JsonNull) throw kxFail("Expected string literal but 'null' literal was found", "\nUse 'coerceInputValues = true' in 'Json {}' builder to coerce nulls if property has a default value.")
        if (!kxJson.configuration.isLenient) throw kxExpected("quotation mark '\"'")
        return p.content
    }
    fun kxEntry(d: SerialDescriptor, name: String): Int {
        val i = d.kxNames.indexOf(name)
        if (i >= 0 || !kxJson.configuration.decodeEnumsCaseInsensitive) return i
        return d.kxNames.indexOfFirst { it.lowercase() == name.lowercase() }
    }
    fun decodeEnum(enumDescriptor: SerialDescriptor): Int {
        val s = decodeString(); val i = kxEntry(enumDescriptor, s)
        if (i < 0) throw SerializationException(enumDescriptor.serialName + " does not contain element with name '" + s + "' at path " + kxAt())
        return i
    }
    fun decodeNotNullMark(): Boolean = kxEl !is JsonNull
    fun decodeNull(): Nothing? = null
    fun <T> decodeSerializableValue(deserializer: KSerializer<T>): T = deserializer.deserialize(this)
    fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder = CompositeDecoder(this, kxObject())
}
class JsonDecoder(val json: Json, kxRoot: JsonElement, kxText: Boolean) : Decoder(json, kxRoot, kxText) {
    fun decodeJsonElement(): JsonElement = kxEl
}
class CompositeDecoder(val kxFrom: Decoder, val kxObj: JsonObject) {
    val kxKeys = kxObj.keys.toList()
    var kxNext = 0
    fun decodeSequentially(): Boolean = false
    fun decodeElementIndex(descriptor: SerialDescriptor): Int {
        while (kxNext < kxKeys.size) {
            val k = kxKeys[kxNext]; kxNext++
            val i = descriptor.getElementIndex(k)
            if (i >= 0) return i
            if (!kxFrom.kxJson.configuration.ignoreUnknownKeys) throw kxFrom.kxUnknownKey(k)
        }
        return DECODE_DONE
    }
    fun kxAt(descriptor: SerialDescriptor, index: Int): Decoder { kxFrom.kxEl = kxObj.getValue(descriptor.getElementName(index)); return kxFrom }
    fun decodeBooleanElement(descriptor: SerialDescriptor, index: Int): Boolean = kxAt(descriptor, index).decodeBoolean()
    fun decodeIntElement(descriptor: SerialDescriptor, index: Int): Int = kxAt(descriptor, index).decodeInt()
    fun decodeLongElement(descriptor: SerialDescriptor, index: Int): Long = kxAt(descriptor, index).decodeLong()
    fun decodeFloatElement(descriptor: SerialDescriptor, index: Int): Float = kxAt(descriptor, index).decodeFloat()
    fun decodeDoubleElement(descriptor: SerialDescriptor, index: Int): Double = kxAt(descriptor, index).decodeDouble()
    fun decodeCharElement(descriptor: SerialDescriptor, index: Int): Char = kxAt(descriptor, index).decodeChar()
    fun decodeStringElement(descriptor: SerialDescriptor, index: Int): String = kxAt(descriptor, index).decodeString()
    fun <T> decodeSerializableElement(descriptor: SerialDescriptor, index: Int, deserializer: KSerializer<T>): T {
        val name = descriptor.getElementName(index)
        return kxFrom.kxRead("." + name, kxObj.getValue(name), deserializer)
    }
    fun endStructure(descriptor: SerialDescriptor) { }
    companion object { val DECODE_DONE = -1; val UNKNOWN_NAME = -3 }
}
fun <R> Decoder.decodeStructure(descriptor: SerialDescriptor, block: CompositeDecoder.() -> R): R { val c = beginStructure(descriptor); return c.block() }
class Json(from: Json? = null, builderAction: JsonBuilder.() -> Unit) {
    val configuration = JsonBuilder()
    val serializersModule: SerializersModule get() = configuration.serializersModule
    init { if (from != null) configuration.kxCopy(from.configuration); configuration.builderAction() }
    fun parseToJsonElement(string: String): JsonElement = KxJsonParser(string, configuration).parse()
    fun <T> encodeToJsonElement(serializer: KSerializer<T>, value: T): JsonElement { val e = JsonEncoder(this); serializer.serialize(e, value); return e.kxOut }
    fun <T> encodeToString(serializer: KSerializer<T>, value: T): String {
        val sb = StringBuilder()
        encodeToJsonElement(serializer, value).kxWrite(sb, if (configuration.prettyPrint) configuration.prettyPrintIndent else null, 0)
        return sb.toString()
    }
    fun <T> decodeFromJsonElement(deserializer: KSerializer<T>, element: JsonElement): T = deserializer.deserialize(JsonDecoder(this, element, false))
    fun <T> decodeFromString(deserializer: KSerializer<T>, string: String): T = deserializer.deserialize(JsonDecoder(this, parseToJsonElement(string), true))
    companion object {
        val Default = Json { }
        val configuration: JsonBuilder get() = Default.configuration
        fun parseToJsonElement(string: String): JsonElement = Default.parseToJsonElement(string)
        fun <T> encodeToJsonElement(serializer: KSerializer<T>, value: T): JsonElement = Default.encodeToJsonElement(serializer, value)
        fun <T> encodeToString(serializer: KSerializer<T>, value: T): String = Default.encodeToString(serializer, value)
        fun <T> decodeFromJsonElement(deserializer: KSerializer<T>, element: JsonElement): T = Default.decodeFromJsonElement(deserializer, element)
        fun <T> decodeFromString(deserializer: KSerializer<T>, string: String): T = Default.decodeFromString(deserializer, string)
    }
}
object KxBooleanSerializer : KSerializer<Boolean> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Boolean", PrimitiveKind.BOOLEAN)
    override fun serialize(encoder: Encoder, value: Boolean) { encoder.encodeBoolean(value) }
    override fun deserialize(decoder: Decoder): Boolean = decoder.decodeBoolean()
}
object KxByteSerializer : KSerializer<Byte> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Byte", PrimitiveKind.BYTE)
    override fun serialize(encoder: Encoder, value: Byte) { encoder.encodeByte(value) }
    override fun deserialize(decoder: Decoder): Byte = decoder.decodeByte()
}
object KxShortSerializer : KSerializer<Short> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Short", PrimitiveKind.SHORT)
    override fun serialize(encoder: Encoder, value: Short) { encoder.encodeShort(value) }
    override fun deserialize(decoder: Decoder): Short = decoder.decodeShort()
}
object KxIntSerializer : KSerializer<Int> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Int", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: Int) { encoder.encodeInt(value) }
    override fun deserialize(decoder: Decoder): Int = decoder.decodeInt()
}
object KxLongSerializer : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Long", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Long) { encoder.encodeLong(value) }
    override fun deserialize(decoder: Decoder): Long = decoder.decodeLong()
}
object KxFloatSerializer : KSerializer<Float> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Float", PrimitiveKind.FLOAT)
    override fun serialize(encoder: Encoder, value: Float) { encoder.encodeFloat(value) }
    override fun deserialize(decoder: Decoder): Float = decoder.decodeFloat()
}
object KxDoubleSerializer : KSerializer<Double> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Double", PrimitiveKind.DOUBLE)
    override fun serialize(encoder: Encoder, value: Double) { encoder.encodeDouble(value) }
    override fun deserialize(decoder: Decoder): Double = decoder.decodeDouble()
}
object KxCharSerializer : KSerializer<Char> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.Char", PrimitiveKind.CHAR)
    override fun serialize(encoder: Encoder, value: Char) { encoder.encodeChar(value) }
    override fun deserialize(decoder: Decoder): Char = decoder.decodeChar()
}
object KxStringSerializer : KSerializer<String> {
    override val descriptor = PrimitiveSerialDescriptor("kotlin.String", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: String) { encoder.encodeString(value) }
    override fun deserialize(decoder: Decoder): String = decoder.decodeString()
}
object KxJsonElementSerializer : KSerializer<JsonElement> {
    override val descriptor = SerialDescriptor("kotlinx.serialization.json.JsonElement", "SEALED", emptyList<String>())
    override fun serialize(encoder: Encoder, value: JsonElement) { encoder.kxOut = value }
    override fun deserialize(decoder: Decoder): JsonElement = decoder.kxEl
}
object KxJsonObjectSerializer : KSerializer<JsonObject> {
    override val descriptor = SerialDescriptor("kotlinx.serialization.json.JsonObject", "MAP", emptyList<String>())
    override fun serialize(encoder: Encoder, value: JsonObject) { encoder.kxOut = value }
    override fun deserialize(decoder: Decoder): JsonObject = decoder.kxEl.jsonObject
}
object KxJsonArraySerializer : KSerializer<JsonArray> {
    override val descriptor = SerialDescriptor("kotlinx.serialization.json.JsonArray", "LIST", emptyList<String>())
    override fun serialize(encoder: Encoder, value: JsonArray) { encoder.kxOut = value }
    override fun deserialize(decoder: Decoder): JsonArray = decoder.kxEl.jsonArray
}
object KxJsonPrimitiveSerializer : KSerializer<JsonPrimitive> {
    override val descriptor = SerialDescriptor("kotlinx.serialization.json.JsonPrimitive", "STRING", emptyList<String>())
    override fun serialize(encoder: Encoder, value: JsonPrimitive) { encoder.kxOut = value }
    override fun deserialize(decoder: Decoder): JsonPrimitive = decoder.kxEl.jsonPrimitive
}
class NullableSerializer<T : Any>(val kxOf: KSerializer<T>) : KSerializer<T?> {
    override val descriptor = SerialDescriptor(kxOf.descriptor.serialName + "?", kxOf.descriptor.kind, kxOf.descriptor.kxNames)
    override fun serialize(encoder: Encoder, value: T?) { if (value == null) encoder.encodeNull() else kxOf.serialize(encoder, value) }
    override fun deserialize(decoder: Decoder): T? { if (decoder.kxEl is JsonNull) return null; return kxOf.deserialize(decoder) }
}
val <T : Any> KSerializer<T>.nullable: KSerializer<T?> get() = NullableSerializer(this)
class ListSerializer<T>(val kxOf: KSerializer<T>) : KSerializer<List<T>> {
    override val descriptor = SerialDescriptor("kotlin.collections.ArrayList", "LIST", emptyList<String>())
    override fun serialize(encoder: Encoder, value: List<T>) {
        val r = ArrayList<JsonElement>()
        for (x in value) { kxOf.serialize(encoder, x); r.add(encoder.kxOut) }
        encoder.kxOut = JsonArray(r)
    }
    override fun deserialize(decoder: Decoder): List<T> {
        val a = decoder.kxArray(); val r = ArrayList<T>()
        for (i in 0 until a.size) r.add(decoder.kxRead("[" + i + "]", a[i], kxOf))
        return r
    }
}
class SetSerializer<T>(val kxOf: KSerializer<T>) : KSerializer<Set<T>> {
    override val descriptor = SerialDescriptor("kotlin.collections.LinkedHashSet", "LIST", emptyList<String>())
    override fun serialize(encoder: Encoder, value: Set<T>) {
        val r = ArrayList<JsonElement>()
        for (x in value) { kxOf.serialize(encoder, x); r.add(encoder.kxOut) }
        encoder.kxOut = JsonArray(r)
    }
    override fun deserialize(decoder: Decoder): Set<T> {
        val a = decoder.kxArray(); val r = mutableSetOf<T>()
        for (i in 0 until a.size) r.add(decoder.kxRead("[" + i + "]", a[i], kxOf))
        return r
    }
}
class MapSerializer<K, V>(val kxKey: KSerializer<K>, val kxValue: KSerializer<V>) : KSerializer<Map<K, V>> {
    override val descriptor = SerialDescriptor("kotlin.collections.LinkedHashMap", "MAP", emptyList<String>())
    override fun serialize(encoder: Encoder, value: Map<K, V>) {
        val m = LinkedHashMap<String, JsonElement>()
        for ((k, v) in value) {
            kxKey.serialize(encoder, k)
            // The keys of a JSON object are strings, so another primitive is written as its text.
            val key = encoder.kxOut
            if (key !is JsonPrimitive || key is JsonNull) throw SerializationException("Value of type '" + kxKey.descriptor.serialName + "' can't be used in JSON as a key in the map. It should have either primitive or enum kind.")
            kxValue.serialize(encoder, v)
            m[key.content] = encoder.kxOut
        }
        encoder.kxOut = JsonObject(m)
    }
    override fun deserialize(decoder: Decoder): Map<K, V> {
        val r = LinkedHashMap<K, V>()
        for ((k, v) in decoder.kxObject().kxMap) {
            decoder.kxEl = JsonPrimitive(k, true)
            val key = kxKey.deserialize(decoder)
            r[key] = decoder.kxRead("['" + k + "']", v, kxValue)
        }
        return r
    }
}
fun kxPart(decoder: Decoder, o: JsonObject, name: String): JsonElement = o[name] ?: throw decoder.kxMissing(o, "kotlin.Pair", listOf("first", "second"))
class PairSerializer<XA, XB>(val kxA: KSerializer<XA>, val kxB: KSerializer<XB>) : KSerializer<Pair<XA, XB>> {
    override val descriptor = SerialDescriptor("kotlin.Pair", "CLASS", listOf("first", "second"))
    override fun serialize(encoder: Encoder, value: Pair<XA, XB>) {
        val c = CompositeEncoder(encoder)
        c.kxField("first", kxA, value.first); c.kxField("second", kxB, value.second); c.kxEnd()
    }
    override fun deserialize(decoder: Decoder): Pair<XA, XB> {
        val o = decoder.kxObject()
        val a = decoder.kxRead(".first", kxPart(decoder, o, "first"), kxA); val b = decoder.kxRead(".second", kxPart(decoder, o, "second"), kxB)
        return Pair(a, b)
    }
}
class TripleSerializer<XA, XB, XC>(val kxA: KSerializer<XA>, val kxB: KSerializer<XB>, val kxC: KSerializer<XC>) : KSerializer<Triple<XA, XB, XC>> {
    override val descriptor = SerialDescriptor("kotlin.Triple", "CLASS", listOf("first", "second", "third"))
    override fun serialize(encoder: Encoder, value: Triple<XA, XB, XC>) {
        val c = CompositeEncoder(encoder)
        c.kxField("first", kxA, value.first); c.kxField("second", kxB, value.second); c.kxField("third", kxC, value.third); c.kxEnd()
    }
    override fun deserialize(decoder: Decoder): Triple<XA, XB, XC> {
        val o = decoder.kxObject()
        val a = decoder.kxRead(".first", kxPart(decoder, o, "first"), kxA); val b = decoder.kxRead(".second", kxPart(decoder, o, "second"), kxB)
        return Triple(a, b, decoder.kxRead(".third", kxPart(decoder, o, "third"), kxC))
    }
}
fun kxTyped(encoder: Encoder, type: String) {
    val out = encoder.kxOut; val m = LinkedHashMap<String, JsonElement>()
    if (out !is JsonObject) throw SerializationException("Class with serial name '" + type + "' cannot be serialized polymorphically because it is not written as a JSON object")
    m[encoder.kxJson.configuration.classDiscriminator] = JsonPrimitive(type, true)
    for ((k, v) in out.kxMap) m[k] = v
    encoder.kxOut = JsonObject(m)
}
// The serial name of the subclass; leaves the element without it for the subclass's serializer.
fun kxTypeOf(decoder: Decoder, base: String): String {
    val o = decoder.kxObject(); val key = decoder.kxJson.configuration.classDiscriminator
    val t = o[key]
    if (t !is JsonPrimitive || t is JsonNull) throw SerializationException("Class discriminator was missing and no default serializers were registered in the polymorphic scope of '" + base + "'.")
    val m = LinkedHashMap<String, JsonElement>()
    for ((k, v) in o.kxMap) if (k != key) m[k] = v
    decoder.kxEl = JsonObject(m)
    return t.content
}
"""

/** Nothing of the library can be named without its package, and `Json` is a likely name for a program's own class. */
val SERIALIZATION_USE = Regex("""\bkotlinx\.serialization\b""")
/** A declaration with annotations: the annotations, the modifiers, the keyword and the name. */
private val ANNOTATED_DECL = Regex("""((?:@\w+(?:\s*\([^()]*\))?\s+)+)((?:(?:public|internal|private|data|sealed|open|abstract|final|value|enum)\s+)*)(class|interface|object)\s+(\w+)""")
/** `@Serializable`, `@Serializable(X::class)` or `@Serializable(with = X::class)`; the group is the last name of `X`. */
private val SERIALIZABLE_MARK = Regex("""@Serializable\b(?:\s*\(\s*(?:with\s*=\s*)?(?:\w+\.)*(\w+)\s*::\s*class\s*\))?""")
private val SERIAL_NAME = Regex("""@SerialName\(\s*"([^"]*)"\s*\)""")
private val JSON_NAMES = Regex("""@JsonNames\(([^()]*)\)""")
/** The base class of `polymorphic(Base::class ...)`. */
private val POLYMORPHIC_BASE = Regex("""\bpolymorphic\s*\(\s*(?:\w+\.)*(\w+)\s*::\s*class""")
private val QUOTED = Regex(""""([^"]*)"""")
private val PACKAGE_NAME = Regex("""(?m)^\s*package\s+([\w.]+)""")
/** The companions with a `serializer()` in the library. */
private val BUILTIN_SERIALIZERS = setOf("Boolean", "Byte", "Short", "Int", "Long", "Float", "Double", "Char", "String")

/** The index after the string literal that starts at [i] of [s]. */
private fun afterString(s: String, i: Int): Int {
    var j = i + 1
    while (j < s.length && s[j] != '"') { if (s[j] == '\\') j++; j++ }
    return j + 1
}

/** [s] with spaces in place of comments, so that they are not taken for code. */
private fun withoutComments(s: String): String {
    val out = StringBuilder(); var i = 0
    while (i < s.length) {
        val end = when {
            s.startsWith("//", i) -> s.indexOf('\n', i).let { if (it < 0) s.length else it }
            s.startsWith("/*", i) -> { var d = 1; var j = i + 2
                while (j < s.length && d > 0) { if (s.startsWith("/*", j)) { d++; j += 2 } else if (s.startsWith("*/", j)) { d--; j += 2 } else j++ }
                j }
            s.startsWith("\"\"\"", i) -> { var j = s.indexOf("\"\"\"", i + 3); j = if (j < 0) s.length else j + 3; while (j < s.length && s[j] == '"') j++; out.append(s, i, j); i = j; continue }
            s[i] == '"' -> { val j = minOf(afterString(s, i), s.length); out.append(s, i, j); i = j; continue }
            s[i] == '\'' -> { val j = minOf(if (i + 1 < s.length && s[i + 1] == '\\') s.indexOf('\'', i + 3).let { if (it < 0) s.length else it + 1 } else i + 3, s.length); out.append(s, i, j); i = j; continue }
            else -> { out.append(s[i]); i++; continue }
        }
        for (k in i until end) out.append(if (s[k] == '\n') '\n' else ' ')
        i = end
    }
    return out.toString()
}

/** The index of the bracket that closes the one before [from] in [s]. */
private fun closing(s: String, from: Int): Int {
    var d = 1; var i = from
    while (i < s.length) {
        when (s[i]) { '(', '{', '[' -> d++; ')', '}', ']' -> if (--d == 0) return i; '"' -> { i = afterString(s, i); continue } }
        i++
    }
    return s.length
}

/** `@SerialName`s of the entries of `enum class name` in [src], by entry name. */
private fun enumSerialNames(src: String, name: String, entries: List<String>): Map<String, String> {
    val at = Regex("""\benum\s+class\s+$name\b""").find(src)?.range?.last ?: return emptyMap()
    val open = src.indexOf("{", at); if (open < 0) return emptyMap()
    return Regex("""@SerialName\(\s*"([^"]*)"\s*\)\s*(\w+)""").findAll(src.substring(open, closing(src, open + 1))).filter { it.groupValues[2] in entries }
        .associate { it.groupValues[2] to it.groupValues[1] }
}

/** The primary-constructor parameter list text of `class name(...)` in [src] (null if none). */
private fun ctorText(src: String, name: String): String? {
    val open = Regex("""\bclass\s+$name\s*\(""").find(src)?.range?.last ?: return null
    return src.substring(open + 1, closing(src, open + 1))
}

/** The text of the body of `class name` in [src], or null if it has none. */
private fun bodyText(src: String, name: String): String? {
    var i = Regex("""\b(?:class|object)\s+$name\b""").find(src)?.range?.last?.plus(1) ?: return null
    while (i < src.length) when (src[i]) {
        '(', '<' -> i = if (src[i] == '(') closing(src, i + 1) + 1 else i + 1
        '{' -> return src.substring(i + 1, closing(src, i + 1))
        '}' -> return null
        else -> i++
    }
    return null
}

private const val PROPERTY_PREFIX = """((?:@[\w.]+(?:\s*\(\s*\))?\s+|\b(?:private|internal|public|protected|override|open|final|lateinit)\s+)*)\bva[lr]\s+"""
/** What at the end or the start of a line says that an expression goes on. */
private val GOES_ON = Regex("""(?:[-+*/%=<>&|,.:?]|\belse|\bin|\bis|\bas|\bto)\s*$""")
private val CONTINUES = Regex("""^\s*(?:\.|\?[.:]|&&|\|\||else\b)""")

/** The annotations, name, type and initial value of the property [name] in the class [body], in the form of a constructor property. */
private fun bodyProperty(body: String, name: String): String {
    // The same text without what is in brackets and strings.
    val top = StringBuilder(); var i = 0
    while (i < body.length) {
        val end = when (body[i]) { '(', '[', '{' -> closing(body, i + 1); '"' -> afterString(body, i) - 1; else -> { top.append(body[i]); i++; continue } }.coerceAtMost(body.length - 1)
        top.append(body[i]); for (k in i + 1 until end) top.append(' '); if (end > i) top.append(body[end]); i = end + 1
    }
    val m = Regex("$PROPERTY_PREFIX$name\\b").find(top) ?: return ""
    var end = m.range.last + 1
    while (end < top.length && top[end] != ';') {
        if (top[end] == '\n' && !GOES_ON.containsMatchIn(top.substring(m.range.first, end)) && !CONTINUES.containsMatchIn(top.substring(end + 1).trimStart('\n'))) break
        end++
    }
    return body.substring(m.range.first, end)
}

/** Splits [s] at top-level commas (outside (), <>, [], {} and strings). */
private fun splitTop(s: String): List<String> {
    val out = ArrayList<String>(); var d = 0; var st = 0; var i = 0
    while (i < s.length) {
        when (s[i]) {
            '(', '<', '[', '{' -> d++
            ')', '>', ']', '}' -> if (s[i] != '>' || i == 0 || s[i - 1] != '-') d--
            '"' -> { i = afterString(s, i); continue }
            ',' -> if (d == 0) { out.add(s.substring(st, i)); st = i + 1 }
        }
        i++
    }
    if (s.substring(st).isNotBlank()) out.add(s.substring(st))
    return out
}

/**
 * A property of a `@Serializable` class; [text] is its source text, for its annotations and default value. One that
 * the constructor does not take ([assigned]) is set afterwards. [type] is null when only the default value tells it.
 */
private class SerialProperty(val name: String, private val type: String?, val nullable: Boolean, private val text: String, serializer: String?, private val inBody: Boolean, val assigned: Boolean = inBody) {
    val key = SERIAL_NAME.find(text)?.groupValues?.get(1) ?: name
    /** The other names that decoding knows it by. */
    val aliases = JSON_NAMES.find(text)?.let { m -> QUOTED.findAll(m.groupValues[1]).map { it.groupValues[1] }.toList() } ?: emptyList()
    val transient = marked("Transient")
    val required = marked("Required")
    val alwaysEncoded = required || marked("EncodeDefault") && "NEVER" !in text
    /** Not even with `encodeDefaults` if it is the default. */
    val neverEncoded = !alwaysEncoded && marked("EncodeDefault")
    val default: String? = defaultText()
    val serializer = serializer ?: "kxSerializerFor($default)"
    /** An `init` block gives the value, also after decoding. */
    val setByInit = inBody && default == null && !Regex("""\blateinit\b""").containsMatchIn(text)
    /** The type for a declaration. */
    val typed = if (type == null) "" else ": $type"

    fun inherited() = SerialProperty(name, type, nullable, text, serializer, inBody, true)

    private fun marked(annotation: String) = Regex("""@(?:\w+\.)*$annotation\b""").containsMatchIn(text)

    private fun defaultText(): String? {
        var d = 0; var i = 0
        while (i < text.length) {
            when (text[i]) {
                '(', '<', '[', '{' -> d++
                ')', '>', ']', '}' -> if (text[i] != '>' || text[i - 1] != '-') d--
                '"' -> { i = afterString(text, i); continue }
                '=' -> if (d == 0) return text.substring(i + 1).trim()
            }
            i++
        }
        return null
    }
}

/**
 * The kotlinx.serialization plugin. For every `@Serializable` type `X`, and for every enum, it generates a serializer
 * `X_kxSerializer`, returned as source text to append, and it rewrites the program's tokens: `X.serializer()` ->
 * `X_kxSerializer`, and the value `Json` -> `Json.Default`. Token rewrites keep the line numbers of user code and leave
 * string literals alone. Null when the program does not use the library.
 *
 * A decoded object is made with its constructor and then gets the values of its other properties, so its `init` blocks
 * see their initial values.
 *
 * A property equal to its default value is not written unless `encodeDefaults` is set, and decoding rejects keys that
 * the class does not have unless `ignoreUnknownKeys` is.
 */
fun withSerializable(src: String, toks: List<Tok>): Pair<List<Tok>, String>? {
    if (!SERIALIZATION_USE.containsMatchIn(src)) return null
    val prog = Parser(toks).program()
    val gen = SerializerGenerator(src, prog)
    val names = gen.generate()
    return rewriteSerializerRefs(rewriteModules(toks), names) to gen.out.toString()
}

private class SerializerGenerator(text: String, prog: Program) {
    private val src = withoutComments(text)
    val out = StringBuilder()
    private val classOf = prog.classes.associateBy { it.name }
    private val ifaceOf = prog.ifaces.associateBy { it.name }
    /** The `@Serializable` declarations. A match inside a string literal names no declared class and is ignored. */
    private val byName = ANNOTATED_DECL.findAll(src).filter { SERIALIZABLE_MARK.containsMatchIn(it.groupValues[1]) }
        .associateBy { it.groupValues[4] }.filterKeys { it in classOf || it in ifaceOf }
    /** The types whose subclasses the module of the `Json` names. */
    private val open = byName.keys.filter { modified(it, "abstract") || it in ifaceOf && !modified(it, "sealed") } + POLYMORPHIC_BASE.findAll(src).map { it.groupValues[1] }.filter { it !in byName && (it in classOf || it in ifaceOf) }.toSet()
    private val pkg = PACKAGE_NAME.find(src)?.groupValues?.get(1)?.let { "$it." } ?: ""

    private fun supers(n: String): List<String> = classOf[n]?.supers ?: ifaceOf[n]?.supers ?: emptyList()
    private fun ancestors(n: String): Set<String> {
        val seen = LinkedHashSet<String>(); val todo = ArrayList(supers(n))
        while (todo.isNotEmpty()) { val x = todo.removeAt(todo.size - 1); if (seen.add(x)) todo.addAll(supers(x)) }
        return seen
    }
    private fun qualified(n: String): String = NestedClasses.outer[n]?.let { qualified(it) + "." + writtenName(n) } ?: n
    private fun serialName(n: String) = byName[n]?.let { SERIAL_NAME.find(it.groupValues[1])?.groupValues?.get(1) } ?: (pkg + qualified(n))
    private fun modified(n: String, mod: String) = Regex("""\b$mod\b""").containsMatchIn(byName.getValue(n).groupValues[2])
    private fun isObject(n: String) = byName[n]?.groupValues?.get(3) == "object" || Regex("""\bobject\s+$n\b""").containsMatchIn(src)
    private fun typeText(t: TypeRef): String = t.name + (if (t.args.isEmpty()) "" else t.args.joinToString(", ", "<", ">") { typeText(it) }) + (if (t.nullable) "?" else "")
    /** The serializer of a `@Serializable(with = X::class)` in [annotations]. */
    private fun custom(annotations: String): String? = SERIALIZABLE_MARK.find(annotations)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }?.let { if (isObject(it)) it else "$it()" }

    /** Writes the serializers into [out] and returns the names of the types that have one. */
    fun generate(): Set<String> {
        for ((n, c) in classOf) c.enumEntries?.let { es -> enumSerializer(n, es.map { it.first }) }
        for (n in byName.keys) {
            val with = custom(byName.getValue(n).groupValues[1])
            if (with != null) { out.append("val ${n}_kxSerializer: KSerializer<$n> = $with\n"); continue }
            if (classOf[n]?.enumEntries != null) continue
            if (n !in open) if (modified(n, "sealed")) sealedSerializer(n) else classSerializer(n)
        }
        for (n in open) openSerializer(n)
        return byName.keys + open + classOf.filterValues { it.enumEntries != null }.keys
    }

    private fun serializer(name: String, kind: String, elements: List<String>, encode: String, decode: String) {
        val names = if (elements.isEmpty()) "emptyList<String>()" else elements.joinToString(", ", "listOf(", ")") { "\"$it\"" }
        out.append("class ${name}_KxSerializer : KSerializer<$name> {\n" +
            "    override val descriptor = SerialDescriptor(\"${serialName(name)}\", \"$kind\", $names)\n" +
            "    override fun serialize(kxEnc: Encoder, kxV: $name) { $encode }\n" +
            "    override fun deserialize(kxDec: Decoder): $name { $decode }\n}\n")
        out.append("val ${name}_kxSerializer: KSerializer<$name> = ${name}_KxSerializer()\n")
    }

    private fun enumSerializer(name: String, entries: List<String>) {
        val renamed = if (name in byName) enumSerialNames(src, name, entries) else emptyMap()
        serializer(name, "ENUM", entries.map { renamed[it] ?: it },
            "kxEnc.encodeEnum(descriptor, kxV.ordinal)", "return $name.values()[kxDec.decodeEnum(descriptor)]")
    }

    private fun sealedSerializer(name: String) {
        // Subclasses before their superclasses, so that `is` finds the exact class.
        val subs = classOf.keys.filter { name in ancestors(it) && !(it in byName && modified(it, "sealed")) && !it.startsWith("\$") }.sortedByDescending { ancestors(it).size }
        subs.firstOrNull { it !in byName }?.let { throw CompileError("@Serializable: subclass $it of sealed $name must be @Serializable too") }
        subs.groupBy { serialName(it) }.values.firstOrNull { it.size > 1 }?.let { throw CompileError("@Serializable: subclasses ${it.joinToString(", ")} of $name have the same serial name") }
        serializer(name, "SEALED", listOf("type", "value"),
            subs.joinToString("") { "if (kxV is $it) { ${it}_kxSerializer.serialize(kxEnc, kxV); kxTyped(kxEnc, \"${serialName(it)}\"); return }; " } +
                "throw SerializationException(\"unknown subclass of $name\")",
            "val t = kxTypeOf(kxDec, \"$name\"); " +
                subs.joinToString("") { "if (t == \"${serialName(it)}\") return ${it}_kxSerializer.deserialize(kxDec); " } +
                "throw kxDec.kxFail(kxUnregistered(t, \"$name\"), kxRegisterHint(t, \"$name\"))")
    }

    /** The serializer of an abstract class or an interface: like that of a sealed one, for the subclasses that the module knows. */
    private fun openSerializer(name: String) {
        val subs = classOf.keys.filter { name in ancestors(it) && !it.startsWith("\$") }.sortedByDescending { ancestors(it).size }
        val known = subs.filter { it in byName && it !in open && !modified(it, "sealed") }
        serializer(name, "OPEN", listOf("type", "value"),
            subs.joinToString("") { s -> "if (kxV is $s) { " + (if (s !in known) "" else "if (kxEnc.kxJson.serializersModule.kxHas(\"$name\", \"$s\")) { ${s}_kxSerializer.serialize(kxEnc, kxV); kxTyped(kxEnc, \"${serialName(s)}\"); return }; ") +
                "throw SerializationException(kxUnregistered(\"$s\", \"$name\") + \".\" + kxRegisterHint(\"$s\", \"$name\")) }; " } + "throw SerializationException(\"unknown subclass of $name\")",
            "val t = kxTypeOf(kxDec, \"$name\"); " +
                known.joinToString("") { "if (t == \"${serialName(it)}\" && kxDec.kxJson.serializersModule.kxHas(\"$name\", \"$it\")) return ${it}_kxSerializer.deserialize(kxDec); " } +
                "throw kxDec.kxFail(kxUnregistered(t, \"$name\"), kxRegisterHint(t, \"$name\"))")
    }

    /** The properties of [name]: those of its `@Serializable` superclasses, those of its constructor, and those of its body. */
    private fun properties(name: String): List<SerialProperty> {
        val c = classOf.getValue(name)
        fun property(p: String, type: TypeRef?, text: String, inBody: Boolean): SerialProperty {
            val with = custom(text)
            return SerialProperty(p, type?.let { typeText(it) }, type?.nullable == true, text, when {
                with == null -> type?.let { "kxSerializerOf<${typeText(it)}>()" }
                type?.nullable == true -> "NullableSerializer($with)"
                else -> with
            }, inBody)
        }
        val inherited = c.supers.filter { it in classOf && it in byName }.flatMap { properties(it) }.map { it.inherited() }
        val texts = ctorText(src, name)?.let { splitTop(it) } ?: emptyList()
        val own = c.ctorParams.map { p -> property(p.name, p.type, texts.firstOrNull { Regex("""\bva[lr]\s+${p.name}\s*:""").containsMatchIn(it) } ?: "", false) }
        val body = bodyText(src, name) ?: ""
        val others = if (isObject(name)) emptyList() else c.fields.filter { f -> c.ctorParams.none { it.name == f.name } }.mapNotNull { f ->
            val p = if (f.name.startsWith("\$bf\$")) f.name.substringAfterLast('$') else f.name
            if (p.startsWith("\$")) return@mapNotNull null
            if (p != f.name && !plainAccessors(c, p, f.name)) throw CompileError("@Serializable class $name: property '$p' with its own accessors and a value is not supported")
            property(p, f.type, bodyProperty(body, p), true)
        }
        val all = inherited + own + others
        all.groupBy { it.name }.values.firstOrNull { it.size > 1 }?.let { throw CompileError("Class $name has duplicate serial name of property '${it[0].name}', either in the class itself or its supertypes") }
        return all
    }

    /** Are the accessors of the property [p], which has the backing field [field], the default ones (`private set`)? */
    private fun plainAccessors(c: ClassD, p: String, field: String): Boolean {
        val get = c.methods.firstOrNull { it.name == "\$prop\$$p" }; val set = c.methods.firstOrNull { it.name == "\$set\$$p" }
        val stored = (set?.body?.stmts?.singleOrNull() as? AssignS)
        return (get?.exprBody as? NameE)?.n == field && stored != null && stored.op == "=" && (stored.value as? NameE)?.n == "v\$"
    }

    private fun classSerializer(name: String) {
        val all = properties(name)
        val ps = all.filter { !it.transient }
        all.firstOrNull { it.transient && it.default == null }?.let { throw CompileError("This property is marked as @Transient and therefore must have an initializing expression: $name.${it.name}") }
        // A default may use the parameters before it: they are locals of the same names.
        val used = all.filter { p -> all.any { it.default?.let { d -> Regex("""\b${p.name}\b""").containsMatchIn(d) } == true } }.toSet()
        fun encoded(p: SerialProperty, i: Int): String {
            val put = "kxS.kxField(\"${p.key}\", ${p.serializer}, kxV.${p.name}); "
            val always = if (p.neverEncoded) "" else "kxS.kxTo.kxJson.configuration.encodeDefaults || "
            return when {
                p.transient -> ""
                p.default == null || p.alwaysEncoded -> put
                else -> "val kxD$i${p.typed} = ${p.default}; if (${always}kxV.${p.name} != kxD$i) $put"
            }
        }
        val encode = "val kxS = CompositeEncoder(kxEnc); " +
            all.withIndex().joinToString("") { (i, p) -> (if (p in used) "val ${p.name}${p.typed} = kxV.${p.name}; " else "") + encoded(p, i) } + "kxS.kxEnd()"
        // Decoded into locals first: a throwing decoder inside a constructor argument list would leak the
        // already evaluated arguments.
        fun local(p: SerialProperty) = if (p in used) p.name else "kxP_${p.name}"
        val mandatory = ps.filter { it.default == null || it.required }.joinToString(", ", "listOf(", ")") { "\"${it.key}\"" }
        fun decoded(p: SerialProperty, i: Int): String {
            if (p.transient) return "val ${local(p)}${p.typed} = ${p.default}; "
            val element = "val kxE$i = " + (listOf(p.key) + p.aliases).joinToString(" ?: ") { "kxO[\"$it\"]" } + "; "
            val missing = "throw kxDec.kxMissing(kxO, \"${serialName(name)}\", $mandatory)"
            val read = "kxDec.kxRead(\".${p.key}\", kxE$i, ${p.serializer})"
            return element + when {
                p.default != null && !p.required -> "val ${local(p)}${p.typed} = if (kxE$i == null || kxC.coerceInputValues && kxDec.kxCoerced(kxE$i, ${p.nullable}, ${p.serializer})) (${p.default}) else $read; "
                p.nullable -> "if (kxE$i == null && kxC.explicitNulls) $missing; val ${local(p)}${p.typed} = if (kxE$i == null) null else $read; "
                else -> "if (kxE$i == null) $missing; val ${local(p)}${p.typed} = $read; "
            }
        }
        val known = ps.flatMap { listOf(it.key) + it.aliases }
        val unknown = (if (known.isEmpty()) "" else "if (" + known.joinToString(" && ") { "k != \"$it\"" } + ") ") + "throw kxDec.kxUnknownKey(k)"
        val (later, params) = all.partition { it.assigned }
        val made = if (byName.getValue(name).groupValues[3] == "object") name else "$name(${params.joinToString(", ") { local(it) }})"
        val sets = later.filter { !it.transient && !it.setByInit }.joinToString("") { "kxR.${it.name} = ${local(it)}; " }
        serializer(name, if (isObject(name)) "OBJECT" else "CLASS", ps.map { it.key }, encode,
            "val kxO = kxDec.kxObject(); val kxC = kxDec.kxJson.configuration; if (!kxC.ignoreUnknownKeys) for (k in kxO.kxMap.keys) { $unknown }; " +
                all.withIndex().joinToString("") { (i, p) -> decoded(p, i) } + (if (sets.isEmpty()) "return $made" else "val kxR = $made; ${sets}return kxR"))
    }
}

/**
 * The calls that build a `SerializersModule`, with names in place of the classes: `polymorphic(Base::class` ->
 * `kxPolymorphic("Base"`, `subclass(X::class)`, `subclass(X::class, X.serializer())` and `subclass(X.serializer())` ->
 * `kxSubclass("X")`. `PolymorphicSerializer(Base::class)` is the generated serializer of `Base`.
 */
private fun rewriteModules(toks: List<Tok>): List<Tok> {
    val out = ArrayList<Tok>(toks.size); var i = 0
    fun op(i: Int, s: String) = i in toks.indices && toks[i].k == K.OP && toks[i].s == s
    fun id(i: Int, s: String) = i in toks.indices && toks[i].k == K.ID && toks[i].s == s
    fun skip(from: Int): Int { var j = from; while (j < toks.size && toks[j].k == K.NL) j++; return j }
    /** The class of `A.X::class` or `A.X.serializer()` at [from], and the index after it. */
    fun classAt(from: Int): Pair<String, Int>? {
        var j = skip(from)
        while (j < toks.size && toks[j].k == K.ID) {
            if (op(j + 1, "::") && id(j + 2, "class")) return toks[j].s to skip(j + 3)
            if (op(j + 1, ".") && id(j + 2, "serializer") && op(j + 3, "(") && op(j + 4, ")")) return toks[j].s to skip(j + 5)
            if (!op(j + 1, ".")) return null
            j += 2
        }
        return null
    }
    while (i < toks.size) {
        val t = toks[i]
        val name = if (t.k == K.ID && op(i + 1, "(") && t.s in MODULE_CALLS) classAt(i + 2) else null
        if (name == null) { out.add(t); i++; continue }
        val (first, after) = name
        fun put(k: K, s: String, parts: List<Any> = emptyList()) = out.add(Tok(k, s, t.line, parts = parts))
        fun call(f: String, arg: String) { put(K.ID, f); put(K.OP, "("); put(K.STR, arg, listOf(arg)) }
        if (t.s == "PolymorphicSerializer") { put(K.ID, "${first}_kxSerializer"); i = after + 1; continue }
        call(if (t.s == "polymorphic") "kxPolymorphic" else "kxSubclass", first)
        i = after
        if (op(after, ",")) {
            val second = classAt(after + 1) ?: throw CompileError("line ${t.line}: ${t.s}(): only the generated serializer of a class is supported here; name another one with @Serializable(with = ...) at the class")
            i = second.second
            if (t.s == "polymorphic") {
                if (op(i, ",")) i = classAt(i + 1)?.second ?: i
                put(K.OP, ")"); put(K.OP, "{"); call("kxSubclass", second.first); put(K.OP, ")"); put(K.OP, "}"); i++
            }
        }
    }
    return out
}

private val MODULE_CALLS = setOf("polymorphic", "subclass", "PolymorphicSerializer")

/**
 * `X.serializer()` -> `X_kxSerializer` (`X` may be qualified, `Outer.X`: nested classes are known by their simple names),
 * `Int.serializer()` -> the library's one, and `Json` where a value is expected -> `Json.Default`.
 */
private fun rewriteSerializerRefs(toks: List<Tok>, names: Set<String>): List<Tok> {
    fun op(i: Int, s: String) = i in toks.indices && toks[i].k == K.OP && toks[i].s == s
    fun id(i: Int, s: String) = i in toks.indices && toks[i].k == K.ID && toks[i].s == s
    /** The index of the last name of the class reference `A.B.X` at [i] that `.serializer()` follows, or -1. */
    fun classRef(i: Int): Int {
        var j = i
        while (j < toks.size && toks[j].k == K.ID && op(j + 1, ".") && !id(j + 2, "serializer")) j += 2
        return if (j < toks.size && toks[j].k == K.ID && op(j + 1, ".") && op(j + 3, "(") && op(j + 4, ")") && (toks[j].s in names || toks[j].s in BUILTIN_SERIALIZERS)) j else -1
    }
    val out = ArrayList<Tok>(toks.size)
    var i = 0
    while (i < toks.size) {
        val t = toks[i]
        val c = if (op(i - 1, "::") || op(i - 1, ".")) -1 else classRef(i)
        if (c >= 0) { out.add(Tok(K.ID, toks[c].s.let { if (it in names) "${it}_kxSerializer" else "Kx${it}Serializer" }, t.line)); i = c + 5; continue }
        out.add(t); i++
        val value = id(i - 1, "Json") && (op(i - 2, "=") || op(i - 2, "?:") || id(i - 2, "return") || id(i - 2, "else"))
        if (value && !op(i, ".") && !op(i, "{") && !op(i, "(")) { out.add(Tok(K.OP, ".", t.line)); out.add(Tok(K.ID, "Default", t.line)) }
    }
    return out
}
