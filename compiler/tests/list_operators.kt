// The operators of lists and sets, also as compound assignments.

data class P(val n: String, val a: Int)

fun t0() {
    println(listOf(1, 2) + 3)
}

fun t1() {
    println(listOf(1, 2) + listOf(3))
}

fun t2() {
    println(listOf(1, 2) - 1)
}

fun t3() {
    println(listOf("a") + "b")
}

fun t4() {
    val a = intArrayOf(3, 1)
    a.sort()
    println(a.joinToString())
}

fun t5() {
    val m = mapOf(1 to "a")
    println(m.getValue(1))
}

fun t6() {
    var a = listOf(1)
    val b = a
    a += 2
    println(a)
    println(b)
}

fun t7() {
    val m = mutableListOf(1)
    val n = m
    m += 2
    m += listOf(3, 4)
    m -= 1
    println(m)
    println(n)
}

fun t8() {
    val s = mutableSetOf(1)
    s += 2
    s += listOf(5, 6)
    s -= 1
    println(s)
}

fun t9() {
    var s = setOf(1)
    val t = s
    s += 2
    s -= 1
    println(s)
    println(t)
}

fun t10() {
    class H { val items = mutableListOf<Int>(); var ro = listOf<Int>(); fun f(x: Int) { items += x; ro += x } }
    val h = H()
    h.f(1)
    h.items += 2
    h.ro += 3
    println(h.items)
    println(h.ro)
}

fun t11() {
    val m = mutableListOf(1, 2, 3, 2)
    m -= listOf(2)
    println(m)
}

fun t12() {
    val m = mutableListOf(1, 2, 3, 2)
    m += m
    println(m)
}

fun t13() {
    val a = arrayOf(1, 2) + 3
    println(a.joinToString())
}

fun t14() {
    val l = listOf(P("a", 1)) + P("b", 2) + listOf(P("c", 3))
    println(l.size)
    println(l - P("b", 2))
}

fun t15() {
    val a = listOf(1, 2, 2, 3) - 2
    println(a)
    println(listOf(1, 2, 2, 3) - listOf(2))
    println(listOf(1) + (2..4))
    println(listOf(1) + setOf(4))
}

fun t16() {
    var n = 0
    val m = mutableListOf(1)
    fun g(): MutableList<Int> { n++; return m }
    g() += listOf(2, 3)
    g() -= 1
    println(m)
    println(n)
}

fun t17() {
    val adj = List(3) { mutableListOf<Int>() }
    adj.get(0) += 1
    adj.first() += 2
    println(adj)
}

fun t18() {
    val s = mutableSetOf(1, 2, 3)
    s -= listOf(1, 2)
    println(s)
    s += s
    println(s)
}

fun t19() {
    val m = mutableListOf("a", "b", "a")
    m -= setOf("a")
    println(m)
    m += arrayOf("x", "y")
    println(m)
    m += "z"
    println(m)
}

fun t20() {
    println(listOf("a", "bb").groupBy({ it.length }, { it + "!" }))
}

fun t21() {
    println(listOf("a", "bb").associateBy({ it.length }, { it + "!" }))
}

fun t22() {
    println(listOf("a", "bb", "cc").groupingBy { it.length }.eachCount())
}

fun t23() {
    val ps = arrayOf("a" to 1, "b" to 2)
    println(mapOf(*ps))
}

fun t24() {
    val p = "a" to 1
    println(mapOf(p))
    println(mapOf(p, "c" to 3))
}

fun t25() {
    println(setOf(1, 2) union setOf(3))
    println(setOf(1, 2) intersect setOf(2))
    println(setOf(1, 2) subtract setOf(2))
}

fun t26() {
    println(listOf(1, 2).union(listOf(2, 3)))
    println(listOf(1, 2).intersect(listOf(2, 3)))
}

fun t27() {
    println(setOf(1) + 2)
    println(setOf(1, 2) - 1)
    println(setOf(1) + setOf(4))
    println(setOf(1, 4) - setOf(4))
}

fun t28() {
    println(listOf("a").plus("b"))
    println(listOf(1, 2).plus(listOf(3)))
    println(listOf(1, 2).minus(1))
}

fun t29() {
    println(listOf(1, 2, 3, 4).slice(1..2))
    println(listOf(1, 2, 3, 4).slice(listOf(0, 3)))
}

fun t30() {
    println(arrayOf(3, 1).sortedArray().joinToString())
    println(intArrayOf(3, 1).sortedArray().joinToString())
}

fun t31() {
    println("abc".zip("xyz"))
    println("abc".zip("xy") { a, b -> "$a$b" })
}

fun t32() {
    println(Pair(null, 1))
    val p = null to "x"
    println(p.first)
    println(p)
}

fun t33() {
    println(Triple(1, null, "z"))
}

fun t34() {
    val d = ArrayDeque<Int>()
    d.addLast(1)
    d.addFirst(0)
    println(d)
    println(d.removeFirst())
    println(d.last())
}

fun t35() {
    val l = mutableListOf(1, 2, 3)
    l.add(1, 9)
    println(l)
}

fun t36() {
    val l = mutableListOf(1, 2, 3)
    l.addAll(0, listOf(8, 9))
    println(l)
}

fun t37() {
    val l = mutableListOf(1, 2, 3)
    l.fill(0)
    println(l)
}

fun t38() {
    val l = mutableListOf(3, 2, 1)
    l.sort()
    println(l)
    l.sortDescending()
    println(l)
    l.reverse()
    println(l)
    l.sortBy { -it }
    println(l)
}

fun t39() {
    val l = mutableListOf(1, 2, 3)
    println(l.removeAll { it > 1 })
    println(l)
    println(l.retainAll { it > 5 })
    println(l)
}

fun t40() {
    val l = mutableListOf(1, 2, 3)
    println(l.removeFirst())
    println(l.removeLast())
    println(l.removeFirstOrNull())
    println(l.removeLastOrNull())
}

fun t41() {
    val l = mutableListOf(1, 2, 3)
    println(l.set(0, 5))
    println(l.remove(9))
    println(l.remove(2))
    println(l)
}

fun t42() {
    val l = mutableListOf(1, 2, 3)
    val it = l.iterator()
    while (it.hasNext()) println(it.next())
}

fun t43() {
    val l = listOf(1, 2, 3)
    for (i in l.indices.reversed()) println(l[i])
    println(l.lastIndex)
}

fun t44() {
    val by by lazy { 5 }
    println(by)
}

fun t45() {
    println(1.0.equals(1.0))
    println("a".equals("a"))
    println((1 as Any).equals(1))
}

fun t46() {
    val (k, v) = mapOf("q" to 1).entries.first()
    println(k + v)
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
}
