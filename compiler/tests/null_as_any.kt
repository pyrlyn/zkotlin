// A null string, list or map stays null as a value of type Any
fun main1() { val s: String? = null; val h: () -> Any? = { s }; println(h() == null); println(h()) }
fun f2(s: String?): Any? = s
fun main2() { println(f2(null) == null); val s: String? = null; val h: () -> Any? = { f2(s) }; println(h() == null); val g: () -> Any? = { val t: Any? = s; t }; println(g() == null); val k = fun(): Any? { return s }; println(k() == null) }
fun f3(l: List<Int>?): Any? = l
fun g3(m: Map<String, Int>?): Any? = m
fun h3(a: IntArray?): Any? = a
class K3(val n: String?) { val a: Any? = n }
fun pick3(s: String?) = listOf<Any?>(1, s, "z")
fun main3() { println(f3(null) == null); println(f3(listOf(1))); println(g3(null) ?: "none"); println(g3(mapOf("a" to 1))); println(h3(null) == null); println(K3(null).a == null); println(pick3(null)); println(pick3("q")); val m = mutableMapOf<String, Any?>("a" to "x".takeIf { it.length > 1 }); println(m); println(m["a"] == null); println(when (val r = f3(null)) { null -> "null!"; is List<*> -> "list"; else -> "else" }); println(f3(null) is List<*>) }
class E4(val s: Double?)
fun show4(v: Any?) = v?.toString() ?: "-"
fun main4() { val e = E4(null); val f: E4.() -> Any? = { s?.let { "%.2f".format(it) } }; println(show4(e.f())); println(e.f() == null); val g: (E4) -> Any? = { it.f() }; println(show4(g(e))); println(g(e)?.toString() ?: "-") }
fun main5() { val x: Double? = null; val f: () -> Any? = { x?.let { "a$it" } }; println(f() == null); val y: Any? = x?.let { "a$it" }; println(y == null); val s: String? = null; val z: Any? = s; println(z == null); val h: () -> Any? = { s }; println(h() == null); val k: () -> Any? = { x }; println(k() == null) }
class C6<T>(val v: (T) -> Any?) { fun s(t: T) = v(t)?.toString() ?: "-"; fun l(ts: List<T>) = ts.map { v(it)?.toString() ?: "-" } }
fun main6() { val c = C6<Int> { if (it > 1) null else "x" }; println(c.s(1) + c.s(2)); println(c.l(listOf(1, 2))); val d = C6<String> { it.toIntOrNull() }; println(d.s("1") + d.s("x")); println(listOf(d).map { it.v("q")?.toString() ?: "-" }) }
class C7<T>(val v: (T) -> Any?)
class B7<T> { val l = ArrayList<C7<T>>(); fun col(value: T.() -> Any?) { l.add(C7 { it.value() }) } }
class E7(val s: Double?)
fun main7() { val b = B7<E7>(); b.col { s }; b.col { s?.let { "%.1f".format(it) } }; b.col { null }; val e = E7(null); println(b.l.map { it.v(e)?.toString() ?: "-" }); println(b.l.map { it.v(E7(1.0)) }) }

fun main() { main1(); main2(); main3(); main4(); main5(); main6(); main7() }
