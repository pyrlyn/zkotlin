// `::f` of a generic, overloaded or built-in function takes its parameter types from where it is used.
import kotlin.math.*

fun <T> twice(x: T): List<T> = listOf(x, x)
fun <T : Comparable<T>> larger(a: T, b: T): T = if (a > b) a else b
fun <A, B> swap(a: A, b: B): Pair<B, A> = b to a
fun <T> isThere(x: T): Boolean = x != null

enum class Op(val f: (Double, Double) -> Double) { MAX(::maxOf), MIN(::minOf), LARGER(::larger) }

fun apply2(f: (Int, Int) -> Int) = f(3, 4)

fun main() {
    println(Op.entries.map { it.f(2.0, 3.0) })
    println(apply2(::maxOf))
    println(apply2(::minOf))
    println(apply2(::larger))
    val g: (String) -> List<String> = ::twice
    println(g("a"))
    val h: (Int, String) -> Pair<String, Int> = ::swap
    println(h(1, "x"))
    val make: (Int) -> List<Int> = ::listOf
    println(make(4))

    println(listOf(1, 2).map(::twice))
    println(listOf(1, 2).filter(::isThere))
    println(listOf("b", "a").reduce(::larger))
    println(listOf(5, 2, 9).reduce(::maxOf))
    println(listOf(3, 1).fold(0, ::maxOf))
    listOf(1, 2).forEach(::println)

    println(listOf(1.0, 4.0).map(::sqrt))
    println(listOf(-1, 2).map(::abs))
    println(listOf(-1.5, 2.0).map(::abs))
    println(listOf(1.2, 2.7).map(::floor))
    println(listOf(3, 9).reduce(::max))
    val s: (Double) -> Double = ::sin
    println(s(0.0))
    println(listOf("a", "b").map(::StringBuilder).map { it.append("!").toString() })
}
