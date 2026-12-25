// A value class hashes like its property, also through other value classes, data classes, sets and `Any`.
value class Modulo(val x: Int) {
    override fun equals(other: Any?): Boolean = other is Modulo && x % 10 == other.x % 10
    override fun hashCode(): Int = x % 10
}
value class SL(val s: String) {
    override fun equals(other: Any?): Boolean = other is SL && s.length == other.s.length
    override fun hashCode(): Int = s.length
}
value class Outer(val m: Modulo)
value class OO(val m: Outer)
value class NO(val m: Modulo?)
value class SO(val m: SL)
value class Plain(val i: Int)
value class Names(val l: List<String>)
data class Container(val o: Outer)
data class D(val o: OO, val s: SO, val n: NO, val p: Plain)
fun main() {
    println(Modulo(11).hashCode()); println(Outer(Modulo(11)).hashCode()); println(OO(Outer(Modulo(11))).hashCode()); println(NO(Modulo(11)).hashCode()); println(NO(null).hashCode()); println(SO(SL("ab")).hashCode()); println(Plain(5).hashCode())
    println(Container(Outer(Modulo(11))).hashCode()); println(D(OO(Outer(Modulo(11))), SO(SL("ab")), NO(null), Plain(5)).hashCode())
    println(setOf(Outer(Modulo(1)), Outer(Modulo(11))).size); println(setOf(OO(Outer(Modulo(1))), OO(Outer(Modulo(11)))).size)
    println(mapOf(Outer(Modulo(1)) to 5)[Outer(Modulo(21))])
    val x: Any = Outer(Modulo(31))
    println(x.hashCode()); println(x == Outer(Modulo(1)))
    println(setOf<Any>(Outer(Modulo(1)), Outer(Modulo(11)), Modulo(1)).size)
    println(Names(listOf("a", "b")).hashCode() == listOf("a", "b").hashCode())
}
