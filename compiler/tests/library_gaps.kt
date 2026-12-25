// `forEach`, searching and parts of primitive arrays, `count { }` of ranges, `Collection` as a type, `joinTo`,
// `runningReduce`, `chunked`/`windowed` with a transform, maps whose first pairs do not tell the value type, and
// the smallest floating-point numbers.
fun total(xs: Collection<Int>): Int = xs.sum()

fun main() {
    intArrayOf(1, 2, 3).forEach { print(it) }; println()
    charArrayOf('a', 'b').forEach { c -> print(c) }; println()
    var s = 0L
    longArrayOf(5L, 6L).forEach { s += it }; println(s)
    val a = intArrayOf(4, 9, 4)
    println("${a.indexOf(4)} ${a.lastIndexOf(4)} ${a.indexOf(7)} ${a.contains(9)} ${5 in a} ${9 in a} ${5 !in a}")
    println("${intArrayOf(1, 2, 3).sliceArray(1..2).toList()} ${intArrayOf(1, 2, 3).sliceArray(2..1).size} ${byteArrayOf(1, 2, 3).copyOf(2).toList()}")
    println("${a.copyOf(5).toList()} ${a.copyOfRange(1, 3).toList()} ${doubleArrayOf(1.0, 2.5).copyOfRange(1, 2).toList()}")
    try { a.copyOfRange(0, 5) } catch (e: IndexOutOfBoundsException) { println("out of bounds") }
    try { a.copyOfRange(1, 0) } catch (e: IllegalArgumentException) { println("wrong order") }

    println("${(1..5).count()} ${(1L..5L).count { it > 2L }} ${('a'..'e').count { it > 'b' }} ${"abc".count()} ${(5 downTo 1).count { it > 3 }} ${listOf(1, 2).count()}")

    val c: Collection<String> = listOf("a", "b")
    for (x in c) print(x)
    println(" ${c.contains("a")} ${c.isEmpty()} ${c.size}")
    val m: MutableCollection<Int> = mutableListOf(1)
    m.add(2); println("$m ${total(m)}")

    println(mapOf("a" to listOf(1), "b" to listOf()))
    println(mapOf(1 to emptyList(), 2 to listOf("x")))
    val sb = StringBuilder("x")
    println(listOf(1, 2).joinTo(sb, "-", "<", ">").append("!"))
    println(listOf(1, 2, 3).joinTo(StringBuilder(), limit = 2) { "n$it" })
    println("${listOf(1, 2, 3).runningReduce { x, y -> x + y }} ${(1..4).runningReduce { x, y -> x * y }} ${listOf<Int>().runningReduce { x, y -> x + y }}")
    println("${(1..5).chunked(2) { it.sum() }} ${listOf(1, 2, 3).windowed(2) { it.sum() }} ${(1..5).windowed(3, 2, true) { it.joinToString("") }}")

    println("${Double.MIN_VALUE} ${-Double.MIN_VALUE} ${Double.MIN_VALUE * 3} ${Float.MIN_VALUE} ${Double.MAX_VALUE}")
    println("${1e23} ${2.0E-3} ${1.0E-4} ${9.0E9} ${1e7} ${100.0} ${1.2f}")
}
