// Reading an absent key gives null, and put/remove return the old value, for every kind of value.
class Node(val name: String) { override fun toString(): String = "Node(" + name + ")" }

fun count(words: List<String>): Map<String, Int> {
    val m = mutableMapOf<String, Int>()
    for (w in words) m[w] = (m[w] ?: 0) + 1
    return m
}

fun find(m: Map<String, Int>, k: String): Int? = m[k]
fun lengthOr(m: Map<Int, String>, k: Int): Int = m[k]?.length ?: -1
fun must(m: Map<String, Long>, k: String): Long = m[k] ?: throw IllegalStateException("no " + k)

class Box {
    var ro: Map<String, Int> = mapOf("a" to 1)
    val rw = mutableMapOf("b" to 2)
    fun add() { ro += "x" to 9; rw += "y" to 8 }
}

fun main() {
    val m = count(listOf("a", "b", "a", "c", "a"))
    println(m)
    println(find(m, "a"))
    println(find(m, "z"))
    val z = m["z"]
    println(z == null)
    if (z != null) println("found") else println("absent")
    val a = m["a"]
    if (a != null) println(a + 1)
    println(m["a"] == 3)
    println(m["z"] == 3)
    println(m["b"] != null)
    println(m["a"]!! * 2)
    println(m["q"] ?: m["b"] ?: 9)
    println(m["q"] ?: m["r"])
    println(when (m["a"]) { null -> "none"; 3 -> "three"; else -> "other" })
    println("${m["a"]} ${m["z"]}")

    val names = mapOf(1 to "one", 2 to "two")
    println(names[3])
    println(lengthOr(names, 1))
    println(lengthOr(names, 9))
    println(names[9] ?: "many")

    val big = mutableMapOf("x" to 10L)
    println(must(big, "x"))
    try { must(big, "y") } catch (e: IllegalStateException) { println(e.message) }
    try { println(big["y"]!!) } catch (e: NullPointerException) { println("NPE") }
    println(big.put("x", 11L))
    println(big.put("y", 12L))
    println(big.remove("x"))
    println(big.remove("x"))
    println(big)

    val flags = mutableMapOf('a' to true)
    println(flags['a'])
    println(flags['b'])
    if (flags['a'] == true) println("on")
    if (flags['b'] != true) println("off")
    val ds = mapOf("pi" to 3.5)
    println(ds["pi"])
    println((ds["e"] ?: 2.5) + 1.0)

    val nodes = mutableMapOf<String, Node>()
    println(nodes.put("n", Node("1")))
    println(nodes.put("n", Node("2")))
    println(nodes.remove("n"))
    println(nodes.remove("n"))
    println(nodes.getOrPut("k") { Node("new") })
    println(nodes.getOrPut("k") { Node("other") })
    println(nodes["none"]?.name)

    val lists = mutableMapOf<String, MutableList<Int>>()
    lists.getOrPut("odd") { mutableListOf() }.add(1)
    lists.getOrPut("odd") { mutableListOf() }.add(3)
    lists.getOrPut("even") { mutableListOf() }.add(2)
    println(lists)
    println(lists["odd"]?.size)

    println("a" in m)
    println("z" !in m)
    println(m.containsValue(3))
    println(m.contains("b"))
    println(m.getOrElse("z") { 42 })
    val copy = m.toMutableMap()
    copy += "d" to 4
    copy += mapOf("e" to 5, "f" to 6)
    copy -= "a"
    println(copy)
    copy.putAll(mapOf("b" to 100))
    println(copy)
    println(m)
    var ro = mapOf("k" to 1)
    val before = ro
    ro += "l" to 2
    ro = ro + mapOf("m" to 3)
    println(before)
    println(ro)
    println(ro - "k")
    println(m.toMap() == m)

    // `+=` replaces a `var` map and changes a mutable one in place.
    val b = Box()
    val old = b.ro
    b.ro += "c" to 3
    b.rw += "d" to 4
    b.add()
    println(old)
    println(b.ro)
    println(b.rw)
}
