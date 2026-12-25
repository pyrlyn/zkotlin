// Sets find elements by hash: membership of large sets, removal, order, and elements of every kind.
enum class C { RED, GREEN, BLUE }
data class P(val x: Int, val y: Int)
class Id(val n: Int)

fun visit(n: Int): Int {
    val seen = mutableSetOf<P>()
    var fresh = 0
    for (i in 0 until n) if (seen.add(P(i % 100, i % 7))) fresh++
    return fresh
}

fun main() {
    val s = mutableSetOf<Int>()
    for (i in 0 until 20000) s.add(i * 7)
    println(s.size)
    println(s.contains(7 * 19999))
    println(3 in s)
    for (i in 0 until 20000 step 2) s.remove(i * 7)
    println(s.size)
    println(s.first())
    println(s.add(7))
    println(s.remove(8))
    println(visit(5000))
    val o = mutableSetOf("c", "a", "b", "a")
    println(o)
    o.remove("c"); o.add("c")
    println(o)
    for (x in o) print(x + ";")
    println()
    println(setOf(C.RED, C.BLUE, C.RED))
    println(setOf(P(1, 2), P(1, 2), P(2, 1)).size)
    println(setOf(1.5, 1.5, 2.5))
    println(setOf(1, null, 1, null))
    println(setOf<Any>(1, "a", 1, "a", C.RED))
    val id = Id(1)
    println(setOf(id, id, Id(1)).size)
    println(setOf(listOf(1, 2), listOf(1, 2)))
    println(setOf(1, 2, 3) == setOf(3, 2, 1))
    val ps = setOf(P(1, 1))
    println(ps == setOf(P(1, 1)))
    println(setOf(setOf(1), setOf(1)).size)
    println(setOf("x", "y").hashCode() == setOf("y", "x").hashCode())
    println(listOf(3, 1, 3, 2).toSet())
    println(setOf(3, 1, 2).sorted())
    println(setOf(3, 1, 2).map { it * 2 })
    val e: Set<C> = emptySet()
    println(e)
    println(e.isEmpty())
    val a: Any = setOf(P(1, 1))
    println(a is Set<*>)
    println(a)
    try { e.first() } catch (x: NoSuchElementException) { println(x.message) }
}
