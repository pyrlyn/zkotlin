// Operators declared as member extensions of types that lack them.
class Ops(val k: Int) {
    private operator fun String.times(n: Int) = repeat(n + k)
    private operator fun String.minus(n: Int) = dropLast(n + k)
    private operator fun Int.get(i: Int) = this + i + k
    operator fun String.unaryMinus() = reversed() + k
    operator fun String.not() = isEmpty()
    fun times() = "a" * 2
    fun minus() = "abcdef" - 2
    fun get() = 5[1]
    fun unary() = -"abc"
    fun not() = !"abc"
}

fun main() {
    val o = Ops(1)
    println(o.times()); println(o.minus()); println(o.get()); println(o.unary()); println(o.not())
    println(1 + 2 * 3 - -4)
}
