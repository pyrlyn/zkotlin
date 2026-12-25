// Values of which only `null` is known: `Pair(1, null)`, `mapOf("a" to null)`, `null as Int?`.
class Node(val name: String, val next: Node?)

fun find(i: Int): Pair<Int?, String?> = if (i == 0) Pair(null, null) else i to "s$i"
fun half(i: Int): Pair<Int, Int?> = when { i % 2 == 0 -> i to i / 2; else -> i to null }

fun main() {
    println(find(0)); println(find(2)); println(find(2).first!! + 1)
    println(find(0) == Pair(null, null)); println(find(2) == 2 to "s2"); println(find(2) != Pair(2, null))
    println(half(4)); println(half(3)); println(half(4).second!! + 1)

    val x = null as Int?
    println(x == null); println(x ?: 5); println((null as? Double) ?: 1.5)
    val (a, b) = Pair(1, null as Long?)
    println(a); println(b ?: 7L)

    val l = listOf(1 to null, 2 to "b", 3 to null)
    println(l); println(l.map { it.second?.length }); println(l.toMap()[2])
    val nested = listOf(1 to Pair(null, 1), 2 to Pair("x", null))
    println(nested); println(nested[1].second.first!!.length)
    val t = listOf(Triple(1, null, "a"), Triple(null, 2.5, "b"))
    println(t); println(t.sumOf { it.second ?: 0.5 }); println(t.map { it.first ?: -1 })
    val p = if (l.size > 5) 1 to null else 2 to Node("n", null)
    println(p.first); println(p.second?.name)

    val m = mapOf("a" to null)
    println(m); println(m["a"]); println(m.containsKey("a")); println(m.size)
    val n: Map<String, Int?> = mapOf("a" to null)
    println(n); println(n["a"] ?: 3)
    val mp = mapOf("p" to (1 to null), "q" to (2 to 4))
    println(mp); println(mp["q"]?.second?.plus(1))
    val mm = mutableMapOf("k" to listOf(1), "z" to null)
    mm["w"] = listOf(2, 3); println(mm); println(mm["w"]?.size); println(mm["z"]?.size)
}
