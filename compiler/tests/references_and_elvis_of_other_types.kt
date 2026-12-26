// A reference may drop its result, and the sides of `?:` may have unrelated types.
class Repeater(val n: Int) {
    fun each(f: (Int) -> Unit) { for (i in 1..n) f(i) }
    fun pair(f: (Int, Int) -> Unit) = f(1, 2)
}
class Total { var sum = 0; fun plus(x: Int): Int { sum += x; return sum }; fun both(a: Int, b: Int) = "$a$b".also { println(it) } }
fun half(x: Int): Int { print("h$x "); return x / 2 }
fun call(f: () -> Unit) { f() }
fun describe(n: Int?): Any = n ?: "none"

fun main() {
    val list = mutableListOf<Int>()
    Repeater(3).each(list::add); println(list)
    val total = Total()
    Repeater(3).each(total::plus); println(total.sum)
    Repeater(2).pair(total::both); Repeater(3).each(::half); println()
    val set = mutableSetOf<Int>()
    listOf(1, 1, 2).forEach(set::add); println(set)
    val f: (Int) -> Unit = list::add
    f(9); println(list); call(list::isEmpty)
    val text = StringBuilder("=")
    listOf("a", "b").forEach(text::append); listOf(1, 2).forEach(text::append); println(text)

    println(describe(1)); println(describe(null))
    println(listOf(1, 2).firstOrNull { it > 5 } ?: "nothing")
    val c: Char? = null
    println(c ?: 1)
}
