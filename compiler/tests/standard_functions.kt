// Less common functions of the standard library, on lists, sets, arrays, maps, sequences, strings and pairs.
val xs = listOf(4, 1, 3)
val ws = listOf("pear", "fig", "apple")
val set = setOf(1, 2, 3)
const val s = "Hello, World"

fun part1() {
    println(ws.mapTo(mutableSetOf()) { it.length })
    println(ws.mapTo(HashSet()) { it.length }.size)
    println(ws.filterTo(ArrayList()) { it.length > 3 })
    println(ws.associateTo(mutableMapOf()) { it to it.length })
    println(ws.toCollection(mutableListOf()).also { it.add("z") })
}

fun part2() {
    val acc = mutableListOf("x")
    ws.mapTo(acc) { it.uppercase() }
    println(acc)
    ws.filterNotTo(acc) { it.length > 3 }
    println(acc)
    val g = mutableMapOf<Int, MutableList<String>>()
    ws.groupByTo(g) { it.length }
    println(g)
}

fun part3() {
    println(ws.flatMapTo(mutableSetOf()) { it.toList() }.size)
    println(ws.mapNotNullTo(mutableListOf()) { if (it.length > 3) it.length else null })
    println(ws.mapIndexedTo(mutableListOf()) { i, w -> "$i$w" })
    println(ws.associateByTo(mutableMapOf()) { it.length })
    println(ws.associateWithTo(mutableMapOf()) { it.length })
}

fun part4() {
    println(set.single { it > 2 })
    println(set.singleOrNull { it > 1 })
    println(set.elementAt(1))
    println(set.reduceOrNull { a, b -> a + b })
    println(set.mapIndexedNotNull { i, x -> if (i > 0) x else null })
    println(set.toIntArray().sum())
    println(set.asSequence().single { it == 1 })
}

fun part5() {
    try { xs.single { it > 1 } } catch (e: IllegalArgumentException) { println(e.message) }
    try { xs.single { it > 9 } } catch (e: NoSuchElementException) { println(e.message) }
    try { xs.elementAt(7) } catch (e: IndexOutOfBoundsException) { println("out") }
}

fun part6() {
    val m = mutableMapOf("a" to 1, "b" to 2)
    println(arrayOf(1, 2, 1).toSet())
    println(intArrayOf(1, 1).toSet())
    println("hello".toSet())
    println((1..3).toSet())
    println(arrayOf(3, 1).toMutableSet().also { it.add(9) })
    println(m.keys.toSet())
    println(m.values.toSet())
}

fun part7() {
    println(xs.reduceRight { x, acc -> x - acc })
    println(xs.foldRightIndexed(0) { i, x, acc -> acc + i * x })
    try { emptyList<Int>().reduceIndexed { i, a, b -> a } } catch (e: UnsupportedOperationException) { println(e.message) }
}

fun part8() {
    println(arrayOf(intArrayOf(1), intArrayOf(2, 3)).contentDeepToString())
    println(arrayOf(arrayOf("a"), arrayOf("b", "c")).contentDeepToString())
    println(Array(2) { Array(2) { IntArray(2) } }.contentDeepToString())
}

fun part9() {
    println(listOfNotNull(null, "a", null))
    println(listOfNotNull(1))
    println(listOfNotNull<Int>())
    val q: String? = null
    println(listOfNotNull(q, "b"))
}

fun part10() {
    println("TRUE".toBoolean())
    println((null as String?).toBoolean())
    println("no".toBooleanStrictOrNull())
    try { "x".toBooleanStrict() } catch (e: IllegalArgumentException) { println(e.message) }
    try { "70000".toShort() } catch (e: NumberFormatException) { println(e.message) }
    try { "a".toByte() } catch (e: NumberFormatException) { println(e.message) }
}

fun part11() {
    println(s.replaceRange(1..3, "E"))
    println(s.removeRange(0, 2))
    println(s.substring(3..5))
    println(s.slice(2..1) + "|")
    println(s.partition { it.isLetter() })
    println(s.commonPrefixWith("Help"))
    println(s.commonSuffixWith("Bold"))
}

fun part12() {
    var a = intArrayOf(1)
    a += 2
    a += intArrayOf(3, 4)
    println(a.toList())
    a.fill(0)
    println(a.toList())
    var b = arrayOf("x")
    b += "y"
    println(b.toList())
    val d = doubleArrayOf(1.0) + 2.5
    println(d.toList())
    println((longArrayOf(1) + 2L).size)
}

fun part13() {
    println((1 to 2).toList().sum())
    println(Triple("a", "b", "c").toList())
    println(xs.zip(ws).map { it.toList().size })
}

fun part14() {
    println(xs.distinct() == xs)
    println((1..20000).map { it % 7 }.distinct())
    println(ws.distinctBy { it.length })
    println(listOf(1.0, 1.0, 2.0).distinct())
    println(listOf("a" to 1, "a" to 1).distinct().size)
    println(listOf(null, 1, null).distinct())
    println(listOf(listOf(1), listOf(1)).distinct())
}

fun part15() {
    val ml = mutableListOf(1, 2, 3)
    val m = mutableMapOf("a" to 1, "b" to 2)
    m.putIfAbsent("a", 9)
    m.putIfAbsent("c", 3)
    println(m)
    println(m.toSortedMap())
    println(mapOf(3 to null, 1 to "x").toSortedMap())
    ml.replaceAll { x -> x * x }
    println(ml)
    println(ml.asReversed())
    for (x in ml.asReversed()) print(x)
    println()
}

fun part16() {
    println(xs.firstNotNullOfOrNull { if (it > 90) "s" else null })
    println(xs.firstNotNullOf { w -> ws.getOrNull(w) })
    println(xs.flatMapIndexed { i, x -> List(i) { x } })
    println(xs.containsAll(setOf(1, 3)))
    println(xs.containsAll(listOf(9)))
    println(set.containsAll(listOf(1, 2)))
}

fun sequences() {
    val q = sequenceOf(3, 1, 2)
    println(q.mapTo(mutableListOf()) { it * 2 })
    println(q.toCollection(ArrayList<Int>()))
    println(q.reduceOrNull { a, b -> a * b })
    println(q.single { it > 2 })
    println(q.singleOrNull { it > 1 })
    println(sequenceOf(5).single())
    println(q.associateTo(HashMap<Int, Int>()) { it to it }.size)
    println(q.filterTo(mutableSetOf()) { it > 1 })
    println(generateSequence(1) { it + 1 }.elementAt(5))
    println(listOf("a", "b", "a").toHashSet().size)
    println((1 to "x").toList())
    println(Triple(1, 2.5, "z").toList().size)
}

fun main() {
    part1()
    part2()
    part3()
    part4()
    part5()
    part6()
    part7()
    part8()
    part9()
    part10()
    part11()
    part12()
    part13()
    part14()
    part15()
    part16()
    sequences()
}
