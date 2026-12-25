// Lists, sets and ranges where an `Iterable` is expected.
fun count(l: Iterable<Int>) = l.count()
fun <T> glue(l: Iterable<T>, sep: String): String { var r = ""; for (x in l) r += "$x$sep"; return r }
fun Iterable<Int>.twice(): List<Int> = this.map { it * 2 }
fun <T> Iterable<T>.second(): T { val i = iterator(); i.next(); return i.next() }
class Up(val n: Int) : Iterable<Int> { override fun iterator(): Iterator<Int> = (1..n).iterator() }
class Bag(val xs: Iterable<String>) { fun all() = xs.joinToString("+") }

fun main() {
    println("${count(listOf(1, 2))} ${count(setOf(1))} ${count(1..5)} ${count(Up(4))}")
    println(glue(listOf("a", "b"), "-") + glue(setOf(1, 2), ",") + glue(Up(3), ";"))
    println("${listOf(1, 2).twice()} ${setOf(5).twice()} ${(1..3).twice()} ${Up(2).twice()}")
    println("${listOf(1, 2).second()} ${setOf("x", "y").second()}")
    println(Bag(listOf("p", "q")).all() + Bag(setOf("r")).all())
    // The list itself, not a copy.
    val m = mutableListOf(1)
    val it: Iterable<Int> = m
    m.add(5)
    println("$it ${it.sum()} ${it.toList()}")
    var v: Iterable<Int> = listOf(1)
    v = setOf(7, 8)
    println(v.max())
    // The expected type names the element of an empty collection.
    val none: Iterable<Int> = listOf()
    val names: Collection<String> = emptyList()
    val ages: Map<String, Int> = mapOf()
    val seen: Set<Int> = setOf()
    println("${none.count()} ${names.size} ${ages.size} ${seen.isEmpty()}")
}
