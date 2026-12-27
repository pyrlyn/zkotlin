// Properties that the primary constructor does not take: those of the body and those of superclasses.
import kotlinx.serialization.*
import kotlinx.serialization.json.*

@Serializable
class Counter(val name: String) {
    var count = 0
    val label: String = "<$name>" // a comment, with (brackets
    @SerialName("t") var tags: List<String> = listOf("a", "b")
        private set
    @Transient var cache = "none"
    private var secret: Int? = null
    val size: Int get() = name.length
    val upper by lazy { name.uppercase() }
    var next = count +
        1
    fun hide(x: Int) { secret = x }
    fun tag(s: String) { tags = tags + s }
    override fun toString() = "Counter($name, $count, $label, $tags, $cache, $secret, $size, $upper, $next)"
}
@Serializable class OnlyBody { var a = 1; var b: String? = null; lateinit var c: String }
@Serializable class Need(val a: Int) { @Required var r = 5; @EncodeDefault var e = 6 }

@Serializable open class Base(val id: Int) { var note = "n" }
@Serializable class Derived(val extra: String) : Base(7)

@Serializable abstract class P(val id: Int) { var seen = false }
@Serializable class Q(
    val x: Int, // the first, of two
    /* val old: Int, */ val y: String = "a // b",
) : P(x * 10) { val both = "$x$y" }
@Serializable open class R1 { open var a: Int = 1 }
@Serializable open class R2(val b: Int = 2) : R1() { var c = listOf(1, 2).map { it * 2 }
    .sum()
}
@Serializable class R3 : R2(5) { val d: Map<String, Int> = mapOf("k" to a); val e = if (b > 3) "big" else "small" }
@Serializable sealed class Node { var mark: Int? = null
    @Serializable @SerialName("leaf") class Leaf(val v: Int) : Node()
    @Serializable @SerialName("pair") class Two(val l: Node, val r: Node) : Node() }
abstract class Plain { var lost = 1 }
@Serializable class Kid(val k: Int) : Plain()
@Serializable class Init(val n: Int) { val sq: Int; init { sq = n * n } }

fun main() {
    val c = Counter("x"); println(Json.encodeToString(c))
    c.count = 3; c.hide(4); c.tag("z"); c.cache = "q"
    val s = Json.encodeToString(c); println(s); println(Json.decodeFromString<Counter>(s))
    println(Json.decodeFromString<Counter>("""{"name":"y","count":10}"""))
    println(Json { encodeDefaults = true }.encodeToString(Counter("d")))
    val o = OnlyBody(); o.c = "late"; println(Json.encodeToString(o))
    val o2 = Json.decodeFromString<OnlyBody>("""{"c":"C","b":"B"}"""); println("${o2.a} ${o2.b} ${o2.c}")
    try { Json.decodeFromString<OnlyBody>("""{"b":"B"}""") } catch (e: SerializationException) { println(e.message) }
    println(Json.encodeToString(Need(1)))
    try { Json.decodeFromString<Need>("""{"a":1}""") } catch (e: SerializationException) { println(e.message) }

    val d = Derived("e"); d.note = "changed"; println(Json.encodeToString(d))
    val d2 = Json.decodeFromString<Derived>("""{"id":8,"note":"nn","extra":"x"}"""); println("${d2.id} ${d2.note} ${d2.extra}")
    println(Json.encodeToString<Base>(Base(5)))

    val q = Q(3); q.seen = true
    println(Json.encodeToString(q))
    val q2 = Json.decodeFromString<Q>("""{"id":1,"x":2,"y":"b"}"""); println("${q2.id} ${q2.seen} ${q2.x} ${q2.y} ${q2.both}")
    println(Json { encodeDefaults = true }.encodeToString(q))
    val r = R3(); println(Json.encodeToString(r)); r.a = 9; r.c = 0; println(Json.encodeToString(r))
    val r2 = Json.decodeFromString<R3>("""{"a":4,"b":1}"""); println("${r2.a} ${r2.b} ${r2.c} ${r2.d} ${r2.e}")
    println(Json { encodeDefaults = true }.encodeToString(R3()))
    val leaf = Node.Leaf(1); leaf.mark = 7
    val n = Json.encodeToString<Node>(Node.Two(leaf, Node.Leaf(2))); println(n)
    val m = Json.decodeFromString<Node>(n) as Node.Two; println("${m.mark} ${m.l.mark} ${(m.r as Node.Leaf).v}")
    val k = Kid(1); k.lost = 5; println(Json.encodeToString(k)); println(Json.decodeFromString<Kid>("""{"k":2}""").lost)
    println(Json.encodeToString(Init(4))); println(Json.decodeFromString<Init>("""{"n":3,"sq":10}""").sq)
    try { Json.decodeFromString<Init>("""{"n":3}""") } catch (e: SerializationException) { println(e.message) }
    val e: Exception = IllegalStateException("only a type"); println(e.message)
}
