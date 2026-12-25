interface Repo<K> { fun <T> find(k: K, f: (String) -> T): T?; fun <T> all(f: (String) -> T): List<T> = keys().mapNotNull { find(it, f) }; fun keys(): List<K> }
open class Mem<K>(private val m: Map<K, String>) : Repo<K> { override fun <T> find(k: K, f: (String) -> T): T? = m[k]?.let(f); override fun keys() = m.keys.toList() }
class Loud<K>(m: Map<K, String>) : Mem<K>(m) { override fun <T> find(k: K, f: (String) -> T): T? { println("find $k"); return super.find(k, f) } }
class Wrap<K>(val r: Repo<K>) : Repo<K> by r
class Wrap2<K>(val r: Repo<K>) : Repo<K> by r { override fun <T> all(f: (String) -> T): List<T> = r.all(f).reversed() }
interface Shape { fun <R> fold(c: (Double) -> R, s: (Double, Double) -> R): R }
class Circle(val r: Double) : Shape { override fun <R> fold(c: (Double) -> R, s: (Double, Double) -> R) = c(r) }
class Rect(val a: Double, val b: Double) : Shape { override fun <R> fold(c: (Double) -> R, s: (Double, Double) -> R) = s(a, b) }
enum class Op { ADD { override fun <T : Number> app(a: T, b: T) = a.toDouble() + b.toDouble() }, MUL { override fun <T : Number> app(a: T, b: T) = a.toDouble() * b.toDouble() }; abstract fun <T : Number> app(a: T, b: T): Double }
abstract class Shell { fun <T> exec(name: String = "job", b: () -> T): T { println("> $name"); return around(b).also { println("< $name") } }; protected abstract fun <T> around(b: () -> T): T }
class Plain : Shell() { override fun <T> around(b: () -> T) = b() }
class Retry(val n: Int) : Shell() { override fun <T> around(b: () -> T): T { var last: Exception? = null; repeat(n) { try { return b() } catch (e: IllegalStateException) { last = e; println("retry") } }; throw last!! } }
interface Reg { fun <T : Any> get(key: String): T?; fun <T : Any> put(key: String, v: T) }
class MapReg : Reg { private val m = mutableMapOf<String, Any>(); @Suppress("UNCHECKED_CAST") override fun <T : Any> get(key: String): T? = m[key] as T?; override fun <T : Any> put(key: String, v: T) { m[key] = v } }
fun main() {
    val data = mapOf(1 to "one", 2 to "two")
    for (r in listOf<Repo<Int>>(Mem(data), Loud(data), Wrap(Mem(data)), Wrap2(Mem(data)))) { println(r.find(1) { it.length }); println(r.find(3) { it }); println(r.all { it.first() }) }
    for (s in listOf(Circle(1.0), Rect(2.0, 3.0))) { println(s.fold({ "c$it" }, { a, b -> "r$a$b" })); println(s.fold({ it * it * 3 }, { a, b -> a * b })) }
    println(Op.values().map { it.app(3, 4) } + Op.MUL.app(1.5, 2.0))
    for (s in listOf(Plain(), Retry(3))) { println(s.exec { 5 }); s.exec("unit") { println("in") } }
    var k = 0; println(Retry(3).exec("flaky") { if (++k < 3) throw IllegalStateException("k$k"); "ok$k" })
    val g: Reg = MapReg(); g.put("a", 1); g.put("b", "x"); println(g.get<Int>("a")); val b: String? = g.get("b"); println(b); println(g.get<String>("c"))
}
