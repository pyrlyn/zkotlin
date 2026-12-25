fun sign(c: Char) = when (c) { '+', '-' -> "sign"; in '0'..'9' -> "digit"; 'x' -> "x"; else -> "?" }
fun nullable(c: Char?) = when (c) { null -> "none"; 'a' -> "a"; else -> "other" }
// Exhaustive without `else`.
fun flag(b: Boolean) = when (b) { true -> 1; false -> 0 }
fun <T> same(a: T, b: T) = a == b

class Tree(val value: Int, vararg val kids: Tree) {
    init { made++ }
    fun total(): Int = value + kids.sumOf { it.total() }
    fun depth(): Int = 1 + (kids.maxOfOrNull { it.depth() } ?: 0)
    companion object { var made = 0 }
}
class Tagged<T>(val tag: T, val count: Int = 3, vararg val more: T)
open class Base(vararg val xs: Int)
class Pairs(a: Int) : Base(a, a + 1)
fun call(a: Int = 1, b: String = "z", vararg xs: Int) = "$a$b${xs.sum()}"

open class Shape { open fun copy(): Shape = Shape(); open fun name() = "shape"; open fun sides() = 0 }
// The result of an override may be a subtype.
class Square(val side: Int) : Shape() { override fun copy(): Square = Square(side); override fun name() = "square"; override fun sides() = 4 }

fun main() {
    println("+7xz".map { sign(it) })
    println(nullable(null) + nullable('a') + nullable('b') + flag(true) + flag(false))
    println("${same('a', 'a')} ${same('a', 'b')} ${same(true, false)} ${true > false} ${'a' != "b"[0]}")
    val tree = Tree(1, Tree(2), Tree(3, Tree(4)))
    println("${tree.total()} ${tree.depth()} ${Tree.made} ${Tree(0, *arrayOf(Tree(5), Tree(6))).kids.size}")
    println("${Tagged("a").more.size} ${Tagged(1, 2, 3, 4).more.sum()} ${Tagged(tag = 'c').tag} ${Pairs(3).xs.sum()}")
    println("${call()} ${call(2)} ${call(2, "y", 7, 8)} ${call(xs = intArrayOf(1, 2))}")
    println("${Square(2).copy().side} ${(Square(3) as Shape).copy().name()} ${Square(1).sides()}")
    println(mapOf("b" to 2, "a" to 1, "c" to 3).toSortedMap())
    println("${listOf(3, 1).minOfOrNull { it * 2 }} ${emptyList<Int>().maxOfOrNull { it }}")
    val sorted = listOf(1, 3, 5, 7)
    println("${sorted.binarySearch(5)} ${sorted.binarySearch(4)} ${sorted.binarySearch(1, 1)} ${listOf("a", "c").binarySearch("b", 0, 2)}")
}
