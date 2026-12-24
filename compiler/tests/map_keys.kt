// Maps with enum, data class, class, Double, Boolean, list and Any keys, and with nullable primitive values.
enum class C { RED, GREEN, BLUE }
data class P(val x: Int, val y: Int)
class Id(val n: Int)
class Node(val name: String) { val next = mutableMapOf<Id, Node>() }
class Grid { val cells = HashMap<P, Char>(); var hits: Map<C, Int> = emptyMap()
    fun put(x: Int, y: Int, c: Char) { cells[P(x, y)] = c }
    fun at(x: Int, y: Int): Char = cells[P(x, y)] ?: '.' }
fun <T> histogram(xs: List<T>): Map<T, Int> { val m = LinkedHashMap<T, Int>(); for (x in xs) m[x] = (m[x] ?: 0) + 1; return m }
fun <K> Map<K, Int>.total(): Int { var s = 0; for ((_, v) in this) s += v; return s }

fun t1() {
    val m = mapOf(C.RED to 1, C.BLUE to 3); println(m); println(m[C.RED]); println(m[C.GREEN])
}
fun t2() {
    val m = mutableMapOf<P, String>(); m[P(1, 2)] = "a"; m[P(3, 4)] = "b"; println(m[P(1, 2)]); println(m)
}
fun t3() {
    val m = HashMap<P, Int>(); m[P(1, 2)] = (m[P(1, 2)] ?: 0) + 1; println(m[P(1, 2)]!! + 1)
}
fun t4() {
    val m = mapOf(1.5 to "x", 2.5 to "y"); println(m[2.5]); println(m[Double.NaN])
}
fun t5() {
    val m = mapOf(true to "yes", false to "no"); println(m[true])
}
fun t6() {
    val m = mapOf("a" to 1, "b" to null); println(m["b"]); println(m); println(m.containsKey("b")); println("c" in m)
}
fun t7() {
    val m = mutableMapOf<String, Int?>(); m["q"] = null; println(m.getOrElse("q") { 5 }); println(m.getOrPut("q") { 6 }); println(m)
}
fun t8() {
    val m = mapOf<Any, String>(1 to "int", "s" to "str", C.RED to "enum"); println(m["s"]); println(m[1]); println(m[C.RED])
}
fun t9() {
    val m = mapOf(Pair(1, 2) to 3); println(m[Pair(1, 2)]); println(m[1 to 2])
}
fun t10() {
    val m = mapOf(listOf(1, 2) to "l"); println(m[listOf(1, 2)])
}
fun t11() {
    val g = listOf(P(1, 2), P(1, 3), P(2, 2)).groupBy { P(it.x, 0) }; println(g)
}
fun t12() {
    val g = listOf(1, 2, 3, 4, 5).groupBy { it % 2 == 0 }; println(g); println(g[true]?.size)
}
fun t13() {
    val g = C.values().toList().associateWith { it.name.length }; println(g); for ((k, v) in g) println("$k $v")
}
fun t14() {
    val m = mutableMapOf(C.RED to 1); for (e in m) println(e.key.name + e.value); m.forEach { (k, v) -> println("$k=$v") }; println(m.entries.size)
}
fun t15() {
    val m = mutableMapOf(C.RED to 1); m += C.BLUE to 2; m.putAll(mapOf(C.GREEN to 7)); println(m.keys); println(m.values.sum()); println(m.remove(C.RED)); println(m)
}
fun t16() {
    val m = mapOf(C.RED to 1, C.BLUE to 2); println(m == mapOf(C.BLUE to 2, C.RED to 1)); println(m.hashCode() == mapOf(C.BLUE to 2, C.RED to 1).hashCode()); println(m.filter { it.value > 1 }); println(m.mapValues { it.value * 2 })
}
fun t17() {
    val a = Id(1); val m = mutableMapOf(a to "a"); println(m[a]); println(m[Id(1)])
}
fun t18() {
    val x: Any = mapOf(C.RED to 1); println(x is Map<*, *>); println(x)
}
fun t19() {
    val m = mutableMapOf<P, Int>(); for (i in 0 until 5000) m[P(i, i * 7)] = i; for (i in 0 until 5000 step 2) m.remove(P(i, i * 7)); println(m.size); println(m[P(4999, 34993)]); println(m[P(10, 70)]); m.clear(); println(m.isEmpty())
}
fun t20() {
    val m = mapOf("a" to 1).mapKeys { C.RED }; println(m); println(m.toList()); println(m.map { it.key.ordinal + it.value }); println(m.maxByOrNull { it.value })
}
fun t21() {
    val m: Map<C, List<Int>> = mapOf(C.RED to listOf(1), C.BLUE to emptyList()); println(m[C.RED]?.first()); println(m.getValue(C.BLUE)); try { m.getValue(C.GREEN) } catch (e: NoSuchElementException) { println(e.message) }
}
fun t22() {
    val e: Map<C, Int> = emptyMap(); println(e); println(e.size); println(mapOf<P, P>())
}
fun more() {
    val g = Grid(); g.put(1, 2, (35).toChar()); println(g.at(1, 2)); println(g.at(2, 1)); g.hits += C.RED to 1; g.hits += C.RED to 2; println(g.hits)
    println(histogram(listOf(C.RED, C.BLUE, C.RED))); println(histogram(listOf(1.5, 1.5))); println(histogram(listOf("a", "b", "a")).total()); println(histogram(listOf(P(1, 1), P(1, 1))).total())
    val a = Node("a"); val b = Node("b"); a.next[Id(1)] = b; b.next[Id(2)] = a; println(a.next.values.first().next.values.first().name)
    val m = mutableMapOf<C, MutableList<String>>(); m.getOrPut(C.BLUE) { mutableListOf() }.add("x"); m.getOrPut(C.BLUE) { mutableListOf() }.add("y"); println(m)
    val nested = mapOf(C.RED to mapOf(P(0, 0) to 1)); println(nested[C.RED]?.get(P(0, 0))); println(nested)
    val z = mutableMapOf(0.0 to "zero"); println(z[-0.0]); z[Double.NaN] = "nan"; println(z[Double.NaN]); println(z.size)
    val old = m.put(C.RED, mutableListOf()); println(old); println(m.put(C.RED, mutableListOf("n"))); println(m.remove(C.RED)); println(m.getOrDefault(C.GREEN, mutableListOf("d")))
    val it = m.iterator(); while (it.hasNext()) { val e = it.next(); println(e.key); println(e.value) }
    println(m.keys.contains(C.BLUE)); println(C.BLUE in m); println(C.GREEN !in m); println(m.any { it.value.size == 2 }); println(m.isNotEmpty())
}
fun main() {
    t1()
    t2()
    t3()
    t4()
    t5()
    t6()
    t7()
    t8()
    t9()
    t10()
    t11()
    t12()
    t13()
    t14()
    t15()
    t16()
    t17()
    t18()
    t19()
    t20()
    t21()
    t22()
    more()
}
