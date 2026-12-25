// References to functions of objects and companions, and values whose type only the context gives
import kotlinx.coroutines.*
class C1<T>(val a: Int, val f: (T) -> Any?)
class B1<T> { val l = ArrayList<C1<T>>(); fun col(value: T.() -> Any?) { l.add(C1(2) { it.value() }) } }
fun main1() { val b = B1<Int>(); b.col { this + 5 }; println(b.l[0].f(3)) }
fun main2() { val adj = linkedMapOf(1 to mapOf(2 to 3)); val q = listOf(1).flatMap { adj[it].orEmpty().keys }; println(q); println(adj[5].orEmpty().keys); val e: Map<Int, Int>? = null; println(e.orEmpty().size) }
fun main3() { val e: Map<Int, Int>? = null; println(e.orEmpty().size); println(e.orEmpty()); val s: Set<Int>? = null; println(s.orEmpty()); println(s.orEmpty().size); val t: Set<Int>? = setOf(4); println(t.orEmpty() + 5); val m: Map<Int, Int>? = mapOf(1 to 2); println(m.orEmpty().keys); println(m.orEmpty()[1]); val q: Sequence<Int>? = null; println(q.orEmpty().toList()); val a: Array<Int>? = null; println(a.orEmpty().size) }
class A4 { var n = 0; private set; var m: Int = 1; private set
 val log = mutableListOf<Int>(); fun f() { n++; m++ } }
class D4 { var s: Int by lazyVar4(3); private set; fun f() { s = 5 } }
class LV4(var v: Int) { operator fun getValue(t: Any?, p: kotlin.reflect.KProperty<*>) = v; operator fun setValue(t: Any?, p: kotlin.reflect.KProperty<*>, x: Int) { v = x } }
fun lazyVar4(i: Int) = LV4(i)
fun main4() { val a = A4(); a.f(); println(a.n + a.m); val d = D4(); d.f(); println(d.s) }
class M5(val c: Int) { companion object { fun parse(s: String): M5? = s.toIntOrNull()?.let { M5(it) }; val Z = M5(0); fun of(a: Int) = M5(a) } }
object O5 { fun g(x: Int) = x * 2 }
fun main5() { println(listOf("1", "x").mapNotNull(M5::parse).map { it.c }); println(listOf(1, 2).map(O5::g)); println(listOf(1, 2).map(M5.Companion::of).map(M5::c)) }
class M6(val c: Int) { companion object { fun parse(s: String): M6? = s.toIntOrNull()?.let { M6(it) }; fun of(a: Int, b: Int) = M6(a * b); val zero = M6(0); fun <T> same(x: T) = x }; fun plus(o: M6) = M6(c + o.c) }
fun <R> use6(f: (Int, Int) -> R) = f(2, 3)
fun main6() { println(listOf("1", "x").mapNotNull(M6::parse).map(M6::c)); println(use6(M6::of).c); val f = M6::parse; println(f("5")?.c); println(listOf(M6(1), M6(2)).reduce(M6::plus).c); println(listOf("4").map(M6.Companion::parse).map { it?.c }) }
fun main7() { val adj = linkedMapOf("a" to linkedMapOf("b" to 1)); val seen = hashSetOf("a"); var layer = listOf("a"); layer = layer.flatMap { adj[it].orEmpty().keys }.filter { seen.add(it) }; println(layer) }
fun main8() { val d = mapOf("a" to 0, "b" to 1); val q = ArrayDeque(d.filterValues { it == 0 }.keys); q.addLast("z"); println(q) }
fun main9() { val adj = linkedMapOf("a" to linkedMapOf("b" to 1)); val s = sequence { var layer = listOf("a"); while (layer.isNotEmpty()) { yield(layer); layer = layer.flatMap { adj[it].orEmpty().keys } } }; println(s.toList()) }
class G10<N : Any> { val adj = linkedMapOf<N, MutableMap<N, Int>>(); val nodes: Set<N> get() = adj.keys; fun ns(): Set<N> = adj.keys; val c: Collection<N> get() = adj.keys }
fun main10() { val g = G10<String>(); g.adj["a"] = mutableMapOf(); println(g.nodes); println(g.ns()); println(g.c) }
fun main11() { val m = mapOf("a" to 1); val s: Set<String> = m.keys; println(s); val v: Collection<Int> = m.values; println(v); println("a" in m.keys); val t = m.keys + "b"; println(t); val u: Set<String> = if (m.size > 3) emptySet() else m.keys; println(u) }
fun main12() { val m = mutableMapOf<String, MutableList<Int>>(); m.getOrPut("a", ::mutableListOf).add(1); val l = m.getOrPut("b", ::mutableListOf); l += 3; println(m); val x: List<Int>? = null; val f: () -> MutableList<String> = ::mutableListOf; println(f() + "a"); val n = mutableMapOf<Int, MutableSet<Int>>(); n.getOrPut(1, ::mutableSetOf) += 4; println(n) }
suspend fun <T> retry13(times: Int, block: suspend (Int) -> T): T? { var last: Throwable? = null; repeat(times) { i -> try { return block(i) } catch (e: Exception) { last = e; delay(1) } }; println(last!!.message); return null }
fun main13() = runBlocking { println(retry13(3) { if (it < 2) error("no $it") else "yes $it" }); println(retry13(2) { if (it > 5) 1 else error("no $it") }) }
sealed class Res14<out T> { data class Ok<T>(val v: T) : Res14<T>(); data class Err(val e: String) : Res14<Nothing>() }
suspend fun <T> retry14(block: suspend (Int) -> T): Res14<T> = try { Res14.Ok(block(1)) } catch (e: Exception) { Res14.Err("" + e.message) }
fun main14() = runBlocking { println(retry14 { error("no $it") }) }
sealed class Res15<out T> { data class Ok<T>(val v: T) : Res15<T>(); data class Err(val e: String) : Res15<Nothing>() }
fun <T> retry15(block: (Int) -> T): Res15<T> = try { Res15.Ok(block(1)) } catch (e: Exception) { Res15.Err("" + e.message) }
fun main15() { println(retry15 { error("no $it") }); println(retry15 { }); println(Res15.Ok(Unit)); println(Unit.hashCode() == Unit.hashCode()) }
object O16 { fun g(x: Int) = x * 2; fun h(a: Int, b: Int) = a + b }
fun main16() { println(listOf(1, 2).map(O16::g)); println(listOf(1, 2).reduce(O16::h)); println(listOf(3).filter { O16.g(it) > 5 }.map(Int::toString)); val f = O16::g; println(f(4)); listOf(1).forEach(O16::g) }
class C17<X>(val a: Int, val f: (X) -> Any?)
class B17<T> { val l = ArrayList<C17<T>>(); fun col(value: T.() -> Any?) { l.add(C17(2) { it.value() }) } }
fun main17() { val b = B17<Int>(); b.col { this + 5 }; println(b.l[0].f(3)) }
class C18<X>(val a: Int, val f: (X) -> Any?)
class B18<T> { val l = ArrayList<C18<T>>(); fun col(value: (T) -> Any?) { l.add(C18(2) { value(it) }) } }
fun main18() { val b = B18<Int>(); b.col { it + 5 }; println(b.l[0].f(3)) }
class C19<X>(val t: String, val f: (X) -> Any?)
fun main19() {
    val rows = listOf(listOf("a", "bbb"), listOf("cc", "d")); val cs = listOf("x", "yyyyy")
    println(cs.indices.map { i -> maxOf(cs[i].length, rows.maxOfOrNull { it[i].length } ?: 0) })
}
fun main20() { val rows = listOf("a", "bbb"); println(maxOf(1, rows.maxOfOrNull { it.length } ?: 0)) }
fun main21() { println(maxOf(1, 2, 3)); println(maxOf(1.0, 2.5, 0.3)); println(minOf("b", "a", "c")); println(maxOf(1, 2, 3, 4)); val xs = listOf("a", "bbb"); println(maxOf(3, xs.maxOf { it.length })) }

fun main() { main1(); main2(); main3(); main4(); main5(); main6(); main7(); main8(); main9(); main10(); main11(); main12(); main13(); main14(); main15(); main16(); main17(); main18(); main19(); main20(); main21() }
