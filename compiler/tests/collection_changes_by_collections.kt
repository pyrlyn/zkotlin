class Box(val a: Int) { fun toPair() = a to a }
fun main() {
    println(Box(2).toPair())
    val d = ArrayDeque(listOf("b", "a"))
    d.addFirst("z"); d.add(1, "q"); d.add(4, "end"); d.sortBy { it.length }; println(d)
    d.sortWith(compareBy { it }); println(d); d.fill("x"); println(d)
    try { d.add(9, "no") } catch (e: IndexOutOfBoundsException) { println("caught") }
    val m = mutableMapOf(1 to "a", 2 to "b")
    m += listOf(3 to "c", 4 to "d"); println(m); m -= listOf(1, 2); println(m); println(m - setOf(3)); println(m + listOf(5 to "e"))
    println(setOf("a", "b").indexOf("b")); println(setOf("a", "b").lastIndexOf("z")); println("abca".indexOf('a'))
    val b = byteArrayOf(1, 2, 3); b.reverse(); println(b.toList())
    println(listOf(1, 2).equals(listOf(1, 2))); println(m.equals(mapOf(3 to "c", 4 to "d")))
}
