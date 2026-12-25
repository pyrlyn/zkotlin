// A name in nested lambdas with receivers belongs to the innermost receiver that has it.
class O { val l = ArrayList<String>(); fun put(k: String, v: Int) { l.add(k + v) }; fun arr(k: String, f: A.() -> Unit) { val a = A(); a.f(); l.add(k + a.l) } }
class A { val l = ArrayList<String>(); fun add(v: Int) { l.add("" + v) }; fun obj(f: O.() -> Unit) { val o = O(); o.f(); l.add("" + o.l) } }
fun o(f: O.() -> Unit): List<String> { val o = O(); o.f(); return o.l }
class X { val l = ArrayList<String>(); fun put(k: String, v: Int) { l.add("X" + k + v) }
    fun f(a: A) { a.apply { obj { put("in", 1); this@X.put("out", 2) } } }
    fun g(a: A) { listOf(1).forEach { i -> a.obj { put("g", i) } }; put("mine", 3) } }
data object Empty
sealed class Shape { data object Point : Shape(); data object Named : Shape() { override fun toString() = "named" } }
fun fails(i: Int): Any? { if (i > 0) throw IllegalStateException("fails " + i); return i }
fun joined(n: String, i: Int) { try { println(n + ": " + fails(i)) } catch (e: Exception) { println(e.message) } }

fun main() {
    println(o { put("a", 1); arr("l") { add(1); obj { put("q", 2) } } })
    println(o { arr("l") { obj { put("q", 2); arr("m") { obj { put("z", 3) } } } } })
    println(o { arr("l") { put("up", 5); listOf(7, 8).forEach { put("each", it) }; obj { listOf(1, 2).forEach { put("deep", it) } } } })
    val x = X(); val a = A(); x.f(a); x.g(a); println(a.l); println(x.l)
    // The text before the call that throws is released.
    joined("a" + a.l.size, 0); joined("a" + a.l.size, 1)
    val s: Shape = Shape.Point; println("$Empty $s ${Shape.Named} ${s == Shape.Point}")
}
