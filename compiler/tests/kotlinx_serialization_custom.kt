// Serializers written by hand, the annotations of properties, and `Json` in generic functions and classes.
@file:OptIn(ExperimentalSerializationApi::class)
import kotlinx.serialization.*
import kotlinx.serialization.builtins.*
import kotlinx.serialization.descriptors.*
import kotlinx.serialization.encoding.*
import kotlinx.serialization.json.*

// A serializer that writes a class as a string.
@Serializable(with = DaySerializer::class)
class Day(val y: Int, val m: Int, val d: Int) { override fun toString() = "Day($y-$m-$d)" }
object DaySerializer : KSerializer<Day> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Day", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Day) = encoder.encodeString("${value.y}-${value.m}-${value.d}")
    override fun deserialize(decoder: Decoder): Day {
        val p = decoder.decodeString().split("-")
        if (p.size != 3) throw SerializationException("not a day")
        return Day(p[0].toInt(), p[1].toInt(), p[2].toInt())
    }
}

// Not marked: only a property says how to write it.
class Money(val cents: Long) { override fun toString() = "Money($cents)" }
object MoneySerializer : KSerializer<Money> {
    override val descriptor = PrimitiveSerialDescriptor("Money", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Money) { encoder.encodeLong(value.cents) }
    override fun deserialize(decoder: Decoder) = Money(decoder.decodeLong())
}

@Serializable
data class Event(val name: String, val day: Day, @Serializable(with = MoneySerializer::class) val price: Money, @Serializable(MoneySerializer::class) val fee: Money? = null, val days: List<Day> = emptyList())

// Written field by field.
class Color(val r: Int, val g: Int, val name: String) { override fun toString() = "Color($r,$g,$name)" }
object ColorSerializer : KSerializer<Color> {
    override val descriptor = buildClassSerialDescriptor("Color") { element<Int>("r"); element<Int>("g"); element<String>("name") }
    override fun serialize(encoder: Encoder, value: Color) = encoder.encodeStructure(descriptor) {
        encodeIntElement(descriptor, 0, value.r); encodeIntElement(descriptor, 1, value.g); encodeStringElement(descriptor, 2, value.name)
    }
    override fun deserialize(decoder: Decoder): Color = decoder.decodeStructure(descriptor) {
        var r = -1; var g = -1; var name = "?"
        while (true) {
            when (val index = decodeElementIndex(descriptor)) {
                0 -> r = decodeIntElement(descriptor, 0)
                1 -> g = decodeIntElement(descriptor, 1)
                2 -> name = decodeStringElement(descriptor, 2)
                CompositeDecoder.DECODE_DONE -> break
                else -> error("Unexpected index: $index")
            }
        }
        Color(r, g, name)
    }
}

// Through another class.
@Serializable @SerialName("Range") private class RangeSurrogate(val from: Int, val to: Int)
class Span(val from: Int, val to: Int) { override fun toString() = "Span($from..$to)" }
object SpanSerializer : KSerializer<Span> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Span", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: Span) { encoder.encodeSerializableValue(RangeSurrogate.serializer(), RangeSurrogate(value.from, value.to)) }
    override fun deserialize(decoder: Decoder): Span { val s = decoder.decodeSerializableValue(RangeSurrogate.serializer()); return Span(s.from, s.to) }
}

// Over the elements of JSON.
class Flag(val on: Boolean)
object FlagSerializer : KSerializer<Flag> {
    override val descriptor = PrimitiveSerialDescriptor("Flag", PrimitiveKind.BOOLEAN)
    override fun serialize(encoder: Encoder, value: Flag) { (encoder as JsonEncoder).encodeJsonElement(JsonPrimitive(if (value.on) "yes" else "no")) }
    override fun deserialize(decoder: Decoder): Flag {
        val e = (decoder as JsonDecoder).decodeJsonElement()
        return Flag(e.jsonPrimitive.content == "yes")
    }
}

@Serializable
data class Opts(
    val id: Int,
    @Transient val cache: String = "cached$id",
    @Required val kind: String = "k",
    @EncodeDefault val shown: Int = 7,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val hidden: Int = 8,
    @JsonNames("oldName", "older") val name: String = "n",
    @SerialName("long-name") val long: Long = id * 2L,
)
@Serializable enum class Level { LOW, @SerialName("top") HIGH }
enum class Plain { A, B }
@Serializable data class Raw(val any: JsonElement, val obj: JsonObject? = null, val plain: Plain = Plain.A, val byLevel: Map<Level, Int> = emptyMap(), val grid: List<List<Int?>> = emptyList())
@Serializable sealed interface Msg { val id: Int }
@Serializable @SerialName("text") data class Text(override val id: Int, val s: String) : Msg
@Serializable data class Ping(override val id: Int = 0) : Msg

inline fun <reified T> trip(x: T): T { val s = Json.encodeToString(x); println(s); return Json.decodeFromString<T>(s) }
class Store(private val json: Json = Json) {
    private val lines = mutableListOf<String>()
    fun add(m: Msg) { lines.add(json.encodeToString(m)) }
    fun all(): List<Msg> = lines.map { json.decodeFromString<Msg>(it) }
    fun text() = lines.joinToString("|")
}
fun fails(what: String, f: () -> Unit) { try { f(); println("$what: no error") } catch (e: SerializationException) { println("$what: SerializationException") } catch (e: IllegalArgumentException) { println("$what: IllegalArgumentException") } }

fun main() {
    val e = Event("x", Day(2026, 1, 2), Money(150), days = listOf(Day(1, 2, 3)))
    println(trip(e)); println(trip(e.copy(fee = Money(3))))
    println(Json.encodeToString(ColorSerializer, Color(1, 2, "c")))
    println(Json.decodeFromString(ColorSerializer, """{"name": "z", "r": 5}"""))
    println(Json.encodeToString(ListSerializer(SpanSerializer), listOf(Span(1, 2))))
    println(Json.decodeFromString(ListSerializer(SpanSerializer), """[{"from": 3, "to": 4}]"""))
    println(Json.encodeToString(FlagSerializer, Flag(true)) + Json.decodeFromString(FlagSerializer, "\"yes\"").on)
    fails("day") { Json.decodeFromString<Day>("\"1-2\"") }
    fails("color") { Json.decodeFromString(ColorSerializer, """{"q": 5}""") }

    println(Json.encodeToString(Opts(4)))
    println(Json.encodeToString(Opts(4, "c", "other", 1, 2, "nn", 9)))
    println(Json.decodeFromString<Opts>("""{"id": 3, "kind": "z", "older": "o"}"""))
    fails("required") { Json.decodeFromString<Opts>("""{"id": 3}""") }
    fails("transient") { Json.decodeFromString<Opts>("""{"id": 3, "kind": "", "cache": ""}""") }

    println(trip(Raw(buildJsonObject { put("k", 1); putJsonArray("l") { add("s"); add(JsonNull) } }, JsonObject(mapOf("z" to JsonPrimitive(true))), Plain.B, mapOf(Level.HIGH to 1, Level.LOW to 2), listOf(listOf(1, null), emptyList()))))
    println(trip(listOf<Msg>(Text(1, "a"), Ping(), Ping(5))))
    println(trip(mapOf("a" to listOf(1 to "x"), "b" to emptyList())))
    println(trip<Msg?>(null)); println(trip(setOf(3L, 4L))); println(trip(Triple(1.5, 'c', null as String?)))
    val store = Store(); store.add(Ping(2)); store.add(Text(3, "t")); println(store.text()); println(store.all())
    val kind = Json { classDiscriminator = "kind"; encodeDefaults = true }
    println(kind.encodeToString<Msg>(Ping())); println(kind.decodeFromString<Msg>("""{"kind":"text","id":1,"s":"q"}"""))
    val pretty = Json(kind) { prettyPrint = true; prettyPrintIndent = "  " }
    println(pretty.encodeToString<List<Msg>>(listOf(Ping(), Text(1, "\"q\""))))
    println(Store(kind).also { it.add(Ping(9)) }.text())

    val ints: KSerializer<List<Int>> = ListSerializer(Int.serializer())
    println(Json.encodeToString(ints, listOf(1, 2)) + Json.encodeToString(MapSerializer(String.serializer(), Int.serializer().nullable), mapOf<String, Int?>("a" to null)))
    println(Json.encodeToString(serializer<List<Day?>>(), listOf(Day(1, 1, 1), null)))
    println(serializer<Event>().descriptor.serialName + " " + Opts.serializer().descriptor.elementsCount + " " + Opts.serializer().descriptor.getElementName(4))
    val tree = Json.encodeToJsonElement(Text(8, "u")); println(tree.jsonObject["s"]!!.jsonPrimitive.content); println(Json.decodeFromJsonElement<Text>(tree))
    val loose = Json { isLenient = true; ignoreUnknownKeys = true; allowTrailingComma = true; allowComments = true; decodeEnumsCaseInsensitive = true; coerceInputValues = true }
    println(loose.decodeFromString<Raw>("""{any: [1, /* c */ 2,], plain: b, more: {}, // rest
        byLevel: {"TOP": 1}, }"""))
    val p: Opts = Json.decodeFromString("""{"id":1,"kind":"p"}"""); println(p)
    var sum = 0; for (x in tree.jsonObject.keys) sum += x.length; println(sum)
    println(Json.parseToJsonElement("[1,2,3]").jsonArray.map { it.jsonPrimitive.int * 2 }.sum())
    println(tree.jsonObject.entries.joinToString { it.key + "=" + it.value } + " " + tree.jsonObject.map { (k, v) -> k + v })
}
