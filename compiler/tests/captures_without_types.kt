// Local classes and anonymous objects capture values whose type is not written down: lambda parameters, `it`, loop
// variables and `val x = f()`. The lifted class is generic over them, so construction gives the type.
interface Shape { fun area(): Int }
fun make(k: Int) = k * 2
class S(val n: Int) {
    fun g() = listOf(1, 2).map { x -> object { override fun toString() = "$x$n" } }
    fun h(): List<Shape> { val r = ArrayList<Shape>()
        for (i in 1..3) { val sq = i * i
            r.add(object : Shape { override fun area() = sq + i + n }) }
        return r }
}
class B<T>(val v: T) {
    fun all(xs: List<T>): List<Any> = xs.map { x -> object { override fun toString() = "$v/$x" } }
}
fun <T> wrap(xs: List<T>, end: T): List<Any> = xs.map { x -> object { val e: T = end
    override fun toString() = "$x-$e" } }
fun main() {
    println(S(7).g()); println(S(7).h().map { it.area() })
    println(B("b").all(listOf("p", "q"))); println(B(1).all(listOf(2, 3)))
    println(wrap(listOf(1, 2), 9)); println(wrap(listOf("a"), "z"))
    val m = make(4)
    println(object { override fun toString() = "m$m" })
    val names = listOf("x", "yy")
    println(names.map { object : Shape { override fun area() = it.length } }.map { it.area() })
    val f = { s: String -> s + m }
    val o = object : Shape { override fun area() = f("q").length + names.size }
    println(o.area())
    class L(val d: Int) { fun sum() = d + m + names.size }
    println(L(10).sum())
    println(listOf(3, 4).map { y -> fun sq() = y * y
        sq() })
    val pairs = names.map { it to it.length }
    println(pairs.map { p -> object { override fun toString() = p.first + p.second } })
}
