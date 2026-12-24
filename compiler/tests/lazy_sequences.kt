// Sequences evaluate their elements one by one and only as many as are asked for; output is that of kotlinc-jvm.

data class P(val n: String, val a: Int)

fun t0() {
    val r = listOf(1, 2, 3).asSequence().map { println("m$it"); it }.first()
    println(r)
}

fun t1() {
    println(generateSequence(1) { it * 2 }.take(8).toList())
}

fun t2() {
    println(generateSequence(1) { if (it < 50) it * 3 else null }.toList())
}

fun t3() {
    var n = 0
    println(generateSequence { if (n < 4) n++ else null }.toList())
}

fun t4() {
    println(generateSequence({ 5 }, { if (it > 0) it - 1 else null }).joinToString("-"))
}

fun t5() {
    println((1..1000000000).asSequence().filter { it % 7 == 0 }.map { it * 2 }.take(3).toList())
}

fun t6() {
    val s = listOf("a", "bb", "ccc").asSequence().filter { println("f$it"); it.length > 1 }.map { println("m$it"); it.length }
    println("made")
    println(s.toList())
    println(s.sum())
}

fun t7() {
    for (x in sequenceOf(3, 1, 2).sorted()) print(x)
}

fun t8() {
    println(sequenceOf(3, 1, 2).sortedBy { -it }.toList())
    println(sequenceOf("b", "a").sortedDescending().toList())
}

fun t9() {
    println(sequenceOf(1, 2, 3).zip(sequenceOf("a", "b")).toList())
}

fun t10() {
    println(sequenceOf(1, 2, 3).zip(sequenceOf("a", "b")) { a, b -> b + a }.toList())
}

fun t11() {
    println(sequenceOf(1, 2, 3).zipWithNext().toList())
    println(sequenceOf(1, 2, 4).zipWithNext { a, b -> b - a }.toList())
}

fun t12() {
    println(sequenceOf(1, 2, 3, 4, 5).chunked(2).toList())
    println(sequenceOf(1, 2, 3, 4, 5).windowed(3, 1).toList())
    println((1..7).asSequence().windowed(2, 3, true).toList())
}

fun t13() {
    println(sequenceOf(1, 2).flatMap { listOf(it, it * 10) }.toList())
    println(sequenceOf(1, 2).flatMap { x -> (1..x).asSequence() }.toList())
}

fun t14() {
    println(sequenceOf(listOf(1), listOf(2, 3)).flatten().toList())
    println(sequenceOf(sequenceOf(1), sequenceOf(2, 3)).flatten().toList())
}

fun t15() {
    println((sequenceOf(1, 2) + 3).toList())
    println((sequenceOf(1, 2) + listOf(3, 4)).toList())
    println((sequenceOf(1) + sequenceOf(7, 8)).toList())
}

fun t16() {
    println(sequenceOf(1, 1, 2, 1).distinct().toList())
    println(sequenceOf("a", "bb", "c").distinctBy { it.length }.toList())
}

fun t17() {
    println(sequenceOf(1, 2, 3, 1).takeWhile { it < 3 }.toList())
    println(sequenceOf(1, 2, 3, 1).dropWhile { it < 3 }.toList())
    println(sequenceOf(1, 2, 3).drop(1).toList())
}

fun t18() {
    println(sequenceOf(1, 2, 3).any { it > 2 })
    println(sequenceOf(1, 2, 3).none())
    println(sequenceOf(1, 2, 3).all { it > 0 })
    println(sequenceOf(1, 2, 3).count { it > 1 })
    println(2 in sequenceOf(1, 2))
}

fun t19() {
    println(sequenceOf(1, 2, 3).fold(10) { a, b -> a + b })
    println(sequenceOf(1, 2, 3).reduce { a, b -> a * b })
    println(sequenceOf(1, 2, 3).maxOrNull())
    println(sequenceOf(1, 2, 3).sumOf { it * 2 })
    println(sequenceOf(1.0, 2.0).average())
}

fun t20() {
    println(sequenceOf(1, null, 3).filterNotNull().toList())
    println(sequenceOf("1", "x", "3").mapNotNull { it.toIntOrNull() }.toList())
}

fun t21() {
    println(sequenceOf(1, 2, 3).groupBy { it % 2 })
    println(sequenceOf("a", "bb").associateWith { it.length })
    println(sequenceOf("a", "bb").associateBy { it.length })
    println(sequenceOf("a", "bb").associate { it to it.length })
    println(sequenceOf(1 to "a").toMap())
}

fun t22() {
    println(sequenceOf(1, 2, 3).partition { it > 1 })
    println(sequenceOf(1, 2, 2).toSet())
    println(sequenceOf(1, 2).scan(0) { a, b -> a + b }.toList())
}

fun t23() {
    for ((i, x) in sequenceOf("a", "b").withIndex()) println("$i$x")
    sequenceOf("a", "b").forEachIndexed { i, x -> println("$i$x") }
}

fun t24() {
    println(sequenceOf(1, 2).joinToString(prefix = "[", postfix = "]") { "<$it>" })
    println(sequenceOf(1, 2, 3).elementAt(1))
    println(sequenceOf(1, 2, 3).last())
    println(sequenceOf(1, 2, 3).lastOrNull { it < 3 })
}

fun t25() {
    println(emptySequence<Int>().toList())
    println(emptySequence<Int>().firstOrNull())
    println(sequenceOf<String>().count())
    println(emptySequence<Int>().ifEmpty { sequenceOf(9) }.toList())
}

fun t26() {
    try { emptySequence<Int>().first() } catch (e: NoSuchElementException) { println(e.message) }
    try { sequenceOf(1).first { it > 1 } } catch (e: NoSuchElementException) { println(e.message) }
    try { sequenceOf(1).elementAt(4) } catch (e: IndexOutOfBoundsException) { println(e.message) }
}

fun t27() {
    println("hello".asSequence().map { it.uppercaseChar() }.joinToString(""))
    println(setOf(3, 4).asSequence().map { it + 1 }.toList())
    println(intArrayOf(1, 2).asSequence().sum())
    println(mapOf("a" to 1).asSequence().map { it.key + it.value }.toList())
}

fun t28() {
    class C(val n: Int) : Iterator<Int> { var i = 0; override fun hasNext() = i < n; override fun next() = i++ }
    for (x in C(3)) println(x)
}

fun t29() {
    val it = listOf(1, 2).iterator()
    while (it.hasNext()) println(it.next())
}

fun t30() {
    fun f(it: Iterator<Int>) = run { while (it.hasNext()) println(it.next()) }
    f(listOf(1, 2).iterator())
    f(intArrayOf(4).iterator())
    f(setOf(8).iterator())
}

fun t31() {
    class S(val n: Int) : Sequence<Int> { override fun iterator(): Iterator<Int> = listOf(n).iterator() }
    for (x in S(2)) println(x)
    println(S(4).map { it + 1 }.toList())
}

fun t32() {
    fun fibs(): Sequence<Long> = generateSequence(Pair(0L, 1L)) { Pair(it.second, it.first + it.second) }.map { it.first }
    println(fibs().take(10).toList())
}

fun t33() {
    fun find(s: Sequence<Int>): Int = run { s.forEach { if (it > 1) return it }; -1 }
    println(find(sequenceOf(1, 2, 3)))
}

fun t34() {
    val q = Sequence { listOf(1, 2).iterator() }
    println(q.toList())
    println(q.toList())
}

fun t35() {
    val o = sequenceOf(1, 2).constrainOnce()
    println(o.toList())
    try { o.toList() } catch (e: IllegalStateException) { println(e.message) }
}

fun t36() {
    try { sequenceOf(1).take(-1) } catch (e: IllegalArgumentException) { println(e.message) }
    println(sequenceOf(1, 2, 3).filterIndexed { i, x -> i > 0 && x < 3 }.toList())
    println(sequenceOf(1, 2).mapIndexed { i, x -> i * x }.toList())
}

fun t37() {
    println(sequenceOf(1, 2).onEach { print("e$it ") }.toList())
    println(sequenceOf("x").plus("y").toMutableList())
    println(sequenceOf(5, 3).minOrNull())
    println(sequenceOf("aa", "b").maxByOrNull { it.length })
}

fun t38() {
    println(listOf("ab", "c").filter { "a" in it })
}

fun t39() {
    val s = "abc"
    println("b" in s)
    println('c' in s)
}

fun t40() {
    println(sequenceOf("ab", "c").filter { "a" in it }.toList())
}

fun t41() {
    println(sequenceOf(3, 1).sortedWith(compareBy { it }).toList())
    println(sequenceOf("a", "bb").sortedWith(compareByDescending { it.length }).toList())
}

fun t42() {
    println(sequenceOf(1, "a", 2).filterIsInstance<Int>().toList())
}

fun t43() {
    println(sequenceOf(1, 2, 3).toHashSet().size)
    println(sequenceOf(1, 2, 3).minus(2).toList())
    println((sequenceOf(1, 2, 3) - listOf(1, 3)).toList())
}

fun t44() {
    println(sequenceOf(1 to "a", 2 to "b").unzip())
    println(sequenceOf(1L, 2L).sum())
    println(sequenceOf(2.5, 1.5).max())
}

fun t45() {
    println("a\nb\r\nc".lineSequence().toList())
    println("a,b".splitToSequence(",").toList())
}

fun t46() {
    val l = mutableListOf(1, 2)
    val s = l.asSequence().map { it * 2 }
    l.add(3)
    println(s.toList())
}

fun t47() {
    fun <T> Sequence<T>.second(): T = run { drop(1).first() }
    println(sequenceOf(1, 2).second())
}

fun t48() {
    data class P(val n: String, val a: Int)
    println(sequenceOf(P("a", 3), P("b", 1)).sortedBy { it.a }.map { it.n }.toList())
    println(sequenceOf(P("a", 3), P("b", 1)).minByOrNull { it.a })
    println(sequenceOf(P("a", 3)).groupBy({ it.a }, { it.n }))
}

fun t49() {
    val s: Sequence<Int>? = null
    println(s?.toList())
    println(s.orEmpty().toList())
}

fun t50() {
    println(listOf(1, 2, 3).asSequence().runningReduce { a, b -> a + b }.toList())
    println(sequenceOf(1, 2).sumOf { it.toDouble() })
    println(sequenceOf(1, 2, 3).toList().size)
    println(sequenceOf(1, 2, 3).indexOfLast { it < 3 })
}

fun t51() {
    class T(val v: Int, val kids: List<T> = emptyList()) { fun all(): Sequence<Int> = sequence { yield(v); for (k in kids) yieldAll(k.all()) } }
    println(T(1, listOf(T(2), T(3, listOf(T(4))))).all().toList())
}

fun t52() {
    class R(val a: Int, val b: Int) : Iterable<Int> { override fun iterator() = (a..b).iterator() }
    for (x in R(1, 3)) println(x)
}

fun t53() {
    val a = intArrayOf(3, 4).iterator()
    println(a.next() + a.next())
    val c = "ab".iterator()
    while (c.hasNext()) print(c.next())
    println()
}

fun t54() {
    val m = mapOf("a" to 1, "b" to 2)
    val i = m.iterator()
    while (i.hasNext()) { val e = i.next(); println(e.key + e.value) }
    println(m.asSequence().filter { it.value > 1 }.map { it.key }.toList())
}

fun main() {
    t0()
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
    t23()
    t24()
    t25()
    t26()
    t27()
    t28()
    t29()
    t30()
    t31()
    t32()
    t33()
    t34()
    t35()
    t36()
    t37()
    t38()
    t39()
    t40()
    t41()
    t42()
    t43()
    t44()
    t45()
    t46()
    t47()
    t48()
    t49()
    t50()
    t51()
    t52()
    t53()
    t54()
}
