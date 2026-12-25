// Settings of `Json { ... }`, calls without a serializer, the JSON tree and the messages of errors.
import kotlinx.serialization.*
import kotlinx.serialization.builtins.*
import kotlinx.serialization.descriptors.*
import kotlinx.serialization.encoding.*
import kotlinx.serialization.json.*
@Serializable data class Address(val city: String, val zip: Int)
@Serializable enum class Role { ADMIN, USER }
@Serializable data class P(val a: Address? = null, val xs: List<Int> = emptyList(), val r: Role = Role.USER, val d: Double = 0.0, val b: Boolean = false, val m: Map<Int, Address> = emptyMap(), val s: String = "")
@Serializable data class N(val x: Int?, val y: String?)
@Serializable data class Fl(val f: Float, val c: Char, val sh: Short, val by: Byte)
@Serializable sealed class Sh { @Serializable @SerialName("c") data class C(val r: Int) : Sh(); @Serializable @SerialName("o") data object O : Sh() }
@Serializable data class W(val p: Pair<Int, String>, val t: Triple<Int, Int, Int>, val st: Set<String>, val sh: List<Sh?>)
// The offset in the text and the text itself are left out: only the real library names them for every error.
fun reason(m: String): String { val s = m.substringBefore("\nJSON input:"); return (if (s.startsWith("Unexpected JSON token at offset")) s.substringAfter(": ") else s).replace("\n", "|") }
fun t(name: String, f: () -> Any?) {
    try { println(name + ": " + f()) }
    catch (e: Exception) { println(name + "! " + (if (e is SerializationException) "SE " else if (e is IllegalArgumentException) "IAE " else "?") + reason(e.message ?: "")) }
}
fun main() {
    t("missing") { Json.decodeFromString<Address>("{\"city\": \"X\"}") }
    t("missing2") { Json.decodeFromString<Address>("{}") }
    t("missingIn") { Json.decodeFromString<P>("""{"a": {"zip": 1}}""") }
    t("missingInMap") { Json.decodeFromString<P>("""{"m": {"5": {"zip": 1}}}""") }
    t("colon") { Json.parseToJsonElement("{\"a\" 1}") }
    t("notarr") { Json.decodeFromString<P>("""{"xs": 5}""") }
    t("badint") { Json.decodeFromString<P>("""{"xs": ["a"]}""") }
    t("intfloat") { Json.decodeFromString<P>("""{"xs": [1.5]}""") }
    t("intbig") { Json.decodeFromString<P>("""{"xs": [99999999999]}""") }
    t("badbool") { Json.decodeFromString<P>("""{"b": 1}""") }
    t("qbool") { Json.decodeFromString<P>("""{"b": "true"}""") }
    t("qint") { Json.decodeFromString<P>("""{"xs": ["12"], "d": "2.5"}""") }
    t("unqstr") { Json.decodeFromString<P>("""{"s": abc}""") }
    t("numstr") { Json.decodeFromString<P>("""{"s": 12}""") }
    t("nullstr") { Json.decodeFromString<P>("""{"s": null}""") }
    t("nullint") { Json.decodeFromString<P>("""{"xs": [null]}""") }
    t("unknown") { Json.decodeFromString<P>("""{"zz": 1}""") }
    t("unknownIn") { Json.decodeFromString<P>("""{"a": {"city": "", "zip": 1, "q": 2}}""") }
    t("enum") { Json.decodeFromString<P>("""{"r": "BOSS"}""") }
    t("nan") { Json.encodeToString(P(d = Double.NaN)) }
    t("nullable missing") { Json.decodeFromString<N>("{\"x\": null}") }
    t("fl") { Json.encodeToString(Fl(1.5f, 'x', 3, 4)) }
    t("w") { Json.encodeToString(W(1 to "a", Triple(1, 2, 3), setOf("q"), listOf(Sh.C(1), null, Sh.O))) }
    t("wback") { Json.decodeFromString<W>("""{"p":{"first":1,"second":"a"},"t":{"first":1,"second":2,"third":3},"st":["q"],"sh":[{"r":1,"type":"c"},null,{"type":"o"}]}""") }
    t("sealed") { Json.decodeFromString<Sh>("""{"type":"zz"}""") }
    t("sealed no type") { Json.decodeFromString<Sh>("""{"r":1}""") }
    t("list") { Json.encodeToString(listOf(Address("a", 1))) + Json.encodeToString(mapOf("k" to listOf(1, null))) + Json.encodeToString(5) + Json.encodeToString("x\u0001\b\u000cé/") + Json.encodeToString<Sh>(Sh.O) + Json.encodeToString(Sh.O) }
    t("dlist") { Json.decodeFromString<List<Address?>>("""[null, {"city":"a","zip":1}]""") }
    t("trail") { Json.decodeFromString<List<Int>>("[1,2] x") }
    t("tcomma2") { Json.parseToJsonElement("""{"a":1,}""") }
    t("eof") { Json.parseToJsonElement("[1,2") }
    t("empty") { Json.parseToJsonElement("") }
    t("dup") { Json.parseToJsonElement("""{"a":1,"a":2}""") }
    t("lit") { Json.parseToJsonElement("abc").toString() + Json.parseToJsonElement("[1.50, 1e5, tru]") }
    val p = Json { prettyPrint = true; encodeDefaults = true }
    t("pretty") { p.encodeToString(P(Address("x", 1), listOf(1, 2), m = mapOf(1 to Address("q", 3)))) }
    t("prettyEl") { p.encodeToString(Json.parseToJsonElement("""{"a":[],"b":{},"c":[1,[2]]}""")) }
    t("indent") { Json { prettyPrint = true; prettyPrintIndent = " " }.encodeToString(listOf(1)) }
    val l = Json { ignoreUnknownKeys = true; explicitNulls = false; isLenient = true; coerceInputValues = true }
    t("lenient") { l.decodeFromString<P>("""{zz: [1], s: abc, b: "true", r: BOSS, "xs": [1], d: null}""") }
    t("nonulls") { l.encodeToString(N(1, null)) + l.decodeFromString<N>("{}") }
    t("disc") { Json { classDiscriminator = "#k" }.encodeToString<Sh>(Sh.C(2)) }
    t("nanok") { Json { allowSpecialFloatingPointValues = true }.let { it.encodeToString(P(d = Double.NaN)) + it.decodeFromString<P>("""{"d":Infinity}""") } }
    t("comments") { Json { allowComments = true; allowTrailingComma = true }.decodeFromString<List<Int>>("[1, /* a */ 2, // b\n ]") }
    t("ci") { Json { decodeEnumsCaseInsensitive = true }.decodeFromString<P>("""{"r": "admin"}""") }
    t("copy") { Json(l) { isLenient = false }.decodeFromString<N>("""{"u": 1}""") }
    val o = Json.parseToJsonElement("""{"a": 1, "b": [true, "x", null, 2.5], "c": {"d": "e"}}""").jsonObject
    t("el") { "" + o["a"]!!.jsonPrimitive.int + o["b"]!!.jsonArray[0].jsonPrimitive.boolean + o["b"]!!.jsonArray.size + o.keys + o.size + ("a" in o) + o["zz"] + o.getValue("c").jsonObject["d"]!!.jsonPrimitive.content + o["b"]!!.jsonArray[2].jsonPrimitive.contentOrNull + (o["b"]!!.jsonArray[2] is JsonNull) + (o["b"]!!.jsonArray[2] == JsonNull) + o["b"]!!.jsonArray[1].jsonPrimitive.isString }
    t("el2") { o["a"]!!.jsonObject }
    t("el3") { o["c"]!!.jsonPrimitive }
    t("el4") { o["b"]!!.jsonArray[1].jsonPrimitive.int }
    t("el5") { "" + o["b"]!!.jsonArray[1].jsonPrimitive.intOrNull + o["b"]!!.jsonArray[3].jsonPrimitive.double + o["b"]!!.jsonArray.map { it.toString() } }
    t("build") { buildJsonObject { put("a", 1); put("b", "x"); put("c", true); put("n", JsonNull); putJsonArray("l") { add(1); add("z"); addJsonObject { put("q", 2.5) } }; putJsonObject("o") { put("k", null as String?) } } }
    t("eq") { JsonPrimitive(1) == JsonPrimitive(1) && JsonObject(mapOf("a" to JsonPrimitive("x"))) == buildJsonObject { put("a", "x") } && JsonArray(listOf(JsonPrimitive(1))) == buildJsonArray { add(1) } && JsonPrimitive("1") != JsonPrimitive(1) }
    t("toel") { Json.encodeToJsonElement(Address("a", 1)).jsonObject["zip"].toString() + Json.decodeFromJsonElement<Address>(Json.encodeToJsonElement(Address("b", 2))) }
    t("elmiss") { Json.decodeFromJsonElement<Address>(buildJsonObject { put("city", "a") }) }
    t("ser") { serializer<List<Int>>().descriptor.serialName + Address.serializer().descriptor.serialName + Json.encodeToString(ListSerializer(Int.serializer().nullable), listOf(1, null)) + Json.encodeToString(MapSerializer(String.serializer(), Address.serializer()), mapOf("a" to Address("b", 1))) }
}
