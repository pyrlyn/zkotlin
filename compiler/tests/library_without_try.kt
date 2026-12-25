import kotlin.random.Random

// The library may throw in all of these, but nothing is caught: the program must not need the exception classes.
fun main() {
    val a = intArrayOf(3, 1, 2)
    println(a.copyOfRange(0, 2).toList()); println(a.copyOf(5).toList()); println(1 in a); println(a.indexOf(2))
    println(a.sliceArray(1..2).toList()); println(a.first() + a.last()); println(a.maxOrNull())
    val l = listOf("one", "two", "three")
    println(l.first { it.length > 3 }); println(l.last { it.startsWith("t") }); println(l.reduce { x, y -> x + y })
    println(l.chunked(2)); println(l.windowed(2)); println(l.zip(a.toList())); println(l.associateBy { it.length })
    println(l.take(1) + l.drop(2)); println(l.maxBy { it.length }); println(l.groupBy { it.length }); println(l[1])
    val m = mapOf("a" to 1, "b" to 2)
    println(m.getValue("a")); println(m.getOrElse("z") { 9 }); println(m.filterValues { it > 1 }); println(m.mapValues { it.value * 2 })
    println(m.toList().sortedByDescending { it.second }); println(m.minByOrNull { it.value }?.key)
    val s = setOf(1, 2, 3); println(s union setOf(4)); println(s.first()); println(s - 2)
    println("%05.2f|%4d|%s".format(3.14159, 42, "x")); println("ff".toInt(16) + "101".toLong(2)); println("12".toInt() + "2.5".toDouble())
    println("a,b;c".split(",", ";")); println("x".repeat(3)); println("abc".substring(1)); println(" t ".trim()); println("abc".first())
    println(Random(5).nextInt(3, 4)); println(l.sortedWith(compareBy<String> { it.length }.thenByDescending { it }))
    println((1..10 step 3).toList()); println((10 downTo 8).toList()); println(l.joinToString("|") { it.uppercase() })
    val d = ArrayDeque(listOf(1, 2)); d.addFirst(0); println(d.removeLast()); println(d)
    println(buildList { add(1); addAll(listOf(2, 3)) }); println(require(a.size == 3)); println(checkNotNull(m["b"]))
    println(l.first { it.length > 9 })
}
