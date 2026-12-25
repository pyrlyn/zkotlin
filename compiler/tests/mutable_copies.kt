// `toMutableList()` of every kind of collection is a copy of its own.
fun main() {
    val xs = listOf(3, 1, 2)
    val w = xs.toMutableList(); w.add(4); w.sort(); println(xs); println(w)
    println(xs.map { it + 1 }.toMutableList().also { it.removeAt(0) })
    println(arrayOf("a", "b").toMutableList().also { it.add("c") })
    println(intArrayOf(1, 2).toMutableList().also { it.add(3) })
    println((1..3).toMutableList().also { it.clear() }.size)
    println(setOf(1, 2).toMutableList().also { it.add(2) })
    val m = mapOf(1 to "x", 2 to "y")
    println(m.values.toMutableList().also { it.add("z") }); println(m.keys.toMutableList().also { it.remove(1) }); println(m)
    val s = "abc"
    println(s.toMutableList().also { it.add('d') }); println(s.toList())
    val part = xs.subList(0, 2).toMutableList(); part.clear(); println(xs)
}
