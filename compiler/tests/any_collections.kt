// Collections and generic classes held as `Any`: text, equality, hash codes, type checks.
data class P<T>(val v: T, val n: Int)
class Plain<T>(val v: T) { override fun toString() = "Plain<$v>" }
sealed interface Tree<out T>
data class Leaf<T>(val v: T) : Tree<T>
data class Node<T>(val l: Tree<T>, val r: Tree<T>) : Tree<T>
fun show(x: Any?) = println(x)
fun kind(x: Any): String = when (x) {
    is String -> "string"; is Int -> "int"; is List<*> -> "list"; is Map<*, *> -> "map"; is Set<*> -> "set"; is Pair<*, *> -> "pair"; else -> "other" }
fun same(a: Any?, b: Any?) = a == b
fun main() {
    show(listOf(1, 2)); show(listOf("a", "b")); show(mapOf("a" to 1, "b" to 2)); show(setOf(1, 2, 1)); show(listOf(listOf(1), listOf(2, 3))); show(mapOf(1 to listOf("x")))
    show(Pair(1, listOf(2))); show(1 to "a"); show(Triple(1, 2.5, 'c')); show(P("x", 1)); show(Plain(listOf(1))); show(listOf(P(1, 2), P(3, 4))); show(Node(Leaf(1), Node(Leaf(2), Leaf(3)))); show(listOf<Int>()); show(null); show(listOf(1, null))
    val l = listOf(listOf(1), "a", mapOf(1 to 2), 3, null, 'c' to true); println(l); println(l.size)
    println(kind(listOf(1)) + kind(listOf(listOf("a"))) + kind(mapOf(1 to 2)) + kind(setOf("x")) + kind(1 to 2) + kind("s") + kind(1) + kind(2.0) + kind(listOf(1 to 2)))
    println(same(listOf(1, 2), listOf(1, 2))); println(same(listOf(1), listOf(2))); println(same(listOf("a"), "a")); println(same(mapOf(1 to 2), mapOf(1 to 2))); println(same(setOf(1, 2), setOf(2, 1))); println(same(1 to 2, 1 to 2)); println(same(1 to 2, 2 to 1)); println(same(P(1, 1), P(1, 1))); println(same(listOf(1 to 2), listOf(1 to 2)))
    val a: Any = listOf(1, 2); val b: Any = mapOf("k" to 5); val c: Any = "a" to 1
    println(a.hashCode() == listOf(1, 2).hashCode()); println(b.hashCode() == mapOf("k" to 5).hashCode()); println(c.hashCode() == ("a" to 1).hashCode()); println(setOf(1, 2).hashCode()); println(a == listOf(1, 2)); println(c.toString() + b)
    val m = mapOf("list" to listOf(1), "map" to mapOf(1 to 2), "n" to 1); println(m); println(m["list"] == listOf(1))
    val x = if (l.size > 3) 1 else "s"; println(x); val y = when (l.size) { 1 -> 'c'; 6 -> listOf(1); else -> 2.5 }; println(y)
    println(listOf(3, 1).map { if (it > 1) "x" else it }); println(if (x is Int) x + 1 else 0)
    println("$a $b $c"); println(arrayOf<Any>(1, listOf(2)).joinToString())
}
