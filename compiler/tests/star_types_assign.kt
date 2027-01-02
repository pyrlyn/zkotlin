// Properties set through a star projection, also with a setter and through an interface.
class N<T>(val v: T) { var n = 0; var s: String = "a"; var nx: N<*>? = null; var pos: Int = 0; set(x) { field = if (x < 0) 0 else x }; var last: T? = null }
interface Cnt<T> { var n: Int; fun v(): T }
class C1 : Cnt<String> { override var n: Int = 1; override fun v() = "c$n" }
class C2(override var n: Int) : Cnt<Int> { override fun v() = n }
abstract class Ab<T> { abstract var k: Int; var o: Any? = null }
class Ab1 : Ab<Int>() { override var k: Int = 5 }
fun main() {
    val l: List<N<*>> = listOf(N(1), N("b"))
    for (x in l) { x.n++; x.s = "q" + x.v; x.n += 2; x.nx = N("n"); x.pos = -4; x.pos += 2; println("${x.n}${x.s}${x.nx!!.v}${x.pos}${x.last}") }
    val c: List<Cnt<*>> = listOf(C1(), C2(8)); for (x in c) { x.n *= 2; println(x.v()) }
    val a: Any = Ab1(); val b = a as Ab<*>; b.k -= 1; b.o = "o"; println("${b.k}${b.o}")
}
