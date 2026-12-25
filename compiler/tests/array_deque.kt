// ArrayDeque, editing functions of lists, slices, grouping and maps from pairs.

data class P(val n: String, val a: Int)

fun t0() {
    val d = ArrayDeque<Int>()
    d.addLast(1)
    d.addLast(2)
    d.addFirst(0)
    println(d)
    println(d.size)
    println(d.first())
    println(d.last())
}

fun t1() {
    val d = ArrayDeque<Int>()
    for (i in 1..10) d.addLast(i)
    var s = 0
    while (d.isNotEmpty()) { s = s * 3 + d.removeFirst(); if (d.isNotEmpty()) s += d.removeLast() }
    println(s)
    println(d.isEmpty())
}

fun t2() {
    val d = ArrayDeque(listOf("a", "b", "c"))
    println(d.removeLast())
    println(d.removeFirst())
    println(d)
    println(d.removeFirstOrNull())
    println(d.removeFirstOrNull())
    println(d.removeLastOrNull())
}

fun t3() {
    val d = ArrayDeque<String>()
    try { d.removeFirst() } catch (e: NoSuchElementException) { println(e.message) }
    try { d.first() } catch (e: NoSuchElementException) { println(e.message) }
    try { d.last() } catch (e: NoSuchElementException) { println(e.message) }
}

fun t4() {
    val d = ArrayDeque(listOf(1, 2, 3))
    println(d[1])
    d[1] = 9
    println(d)
    println(9 in d)
    println(d.contains(4))
    println(d.indexOf(3))
}

fun t5() {
    val d = ArrayDeque(listOf(1, 2, 3))
    try { d[3] } catch (e: IndexOutOfBoundsException) { println(e.message) }
}

fun t6() {
    val d = ArrayDeque(listOf(1, 2, 3))
    for (x in d) print(x)
    println()
    println(d.map { it * 2 })
    println(d.sum())
    println(d.filter { it > 1 })
    println(d.joinToString("-"))
    d.forEach { print(it) }
    println()
}

fun t7() {
    val d = ArrayDeque(listOf(1, 2, 3, 4))
    println(d.removeAt(1))
    println(d.remove(4))
    println(d.remove(7))
    println(d)
    d.clear()
    println(d)
    println(d.firstOrNull())
    println(d.lastOrNull())
}

fun t8() {
    val d = ArrayDeque<Int>(16)
    d += 1
    d += listOf(2, 3)
    println(d)
    println(d.toList())
    println(d == ArrayDeque(listOf(1, 2, 3)))
}

fun t9() {
    val q = ArrayDeque<Pair<Int, Int>>()
    q.add(0 to 0)
    q.add(1 to 2)
    val (a, b) = q.removeFirst()
    println("$a $b")
    println(q)
    println(q.size)
}

fun t10() {
    val d = ArrayDeque<Int>()
    d.addFirst(1)
    d.addFirst(2)
    d.addFirst(3)
    println(d.removeLast())
    println(d.removeLast())
    d.addLast(5)
    println(d)
    d.addAll(listOf(6, 7))
    println(d)
    println(d.reversed())
}

fun t11() {
    val d = ArrayDeque<P>()
    d.addLast(P("x", 1))
    d.addFirst(P("y", 2))
    println(d.map { it.n })
    println(d.removeFirst().a)
    println(d.first().n)
}

fun t12() {
    val m = mutableListOf(1, 2, 3)
    println(m.removeFirst())
    println(m.removeLast())
    println(m)
    println(m.removeFirstOrNull())
    println(m.removeFirstOrNull())
    println(m.removeLastOrNull())
}

fun t13() {
    val m = mutableListOf<Int>()
    try { m.removeFirst() } catch (e: NoSuchElementException) { println("empty") }
    try { m.removeLast() } catch (e: NoSuchElementException) { println("empty") }
}

fun t14() {
    val m = mutableListOf(1, 2, 3)
    m.add(1, 9)
    println(m)
    m.add(4, 7)
    println(m)
    m.add(0, 5)
    println(m)
    m.addAll(2, listOf(20, 21))
    println(m)
    println(m.addAll(0, listOf<Int>()))
    println(m.set(0, 6))
    println(m)
}

fun t15() {
    val m = mutableListOf("a", "b", "c")
    m.fill("z")
    println(m)
    println(m.set(1, "q"))
    println(m)
}

fun t16() {
    println(listOf("a", "b", "c", "d").slice(1..2))
    println(listOf(1, 2, 3).slice(listOf(2, 0)))
    println(listOf(1, 2, 3) union listOf(3, 4))
    println(listOf(1, 2, 3) intersect setOf(3, 4))
    println(setOf(1, 2, 3) subtract listOf(3, 4))
}

fun t17() {
    println(listOf(1, 2, 3).union(setOf(9)))
    println((1..5).intersect(listOf(2, 9, 4)))
}

fun t18() {
    val a = intArrayOf(3, 1, 2)
    println(a.sortedArray().joinToString())
    println(a.joinToString())
    a.sort()
    println(a.joinToString())
    a.sortDescending()
    println(a.joinToString())
    val d = doubleArrayOf(2.5, -1.0)
    d.sort()
    println(d.joinToString())
}

fun t19() {
    println(arrayOf("b", "a").sortedArray().joinToString())
    val a = arrayOf("b", "a", "c")
    a.sort()
    println(a.joinToString())
    val c = "hello".toCharArray()
    c.sort()
    println(c.joinToString(""))
}

fun t20() {
    println(listOf("a", "bb", "cc").groupBy({ it.length }, { it.uppercase() }))
    println(listOf("a", "bb").associateBy({ it }, { it.length }))
}

fun t21() {
    println(listOf("a", "bb", "cc").groupingBy { it.length }.eachCount())
    println(listOf(1, 2, 3, 4).groupingBy { it % 2 }.fold(10) { acc, x -> acc + x })
    println(listOf(1, 2, 3, 4).groupingBy { it % 2 }.reduce { _, a, b -> a * b })
}

fun t22() {
    println("hello".groupingBy { it }.eachCount())
    println("hello world".groupBy({ it }, { 1 }).size)
}

fun t23() {
    val p = "k" to 1
    println(mapOf(p))
    val ps = arrayOf("a" to 1, "b" to 2)
    println(mapOf(*ps))
    println(mutableMapOf(p, "z" to 3))
    println(mapOf(Pair("q", 5)))
}

fun t24() {
    println(listOf(1, 2, 3) zip listOf("a", "b"))
    println(listOf(1, 2).zip(listOf(10, 20)) { a, b -> a * b })
    println("abc".zip("xyz"))
    println("abc".zip("xy") { a, b -> "$a$b" })
}

fun t25() {
    var s = setOf(1, 2)
    s += 3
    s = s + setOf(8, 9) - 1
    println(s)
    println(s - listOf(8, 3))
    println(setOf("a") + "b")
    println(setOf(P("a", 1)) + P("a", 1) + P("b", 2))
}

fun t26() {
    var m = mapOf("a" to 1)
    val o = m
    m += "b" to 2
    println(m)
    println(o)
    m -= "a"
    println(m)
}

fun t27() {
    var l = emptyList<Int>()
    for (i in 1..4) l += i
    l -= 2
    println(l)
    val t = l
    l += t
    println(l)
    println(t)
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
}
