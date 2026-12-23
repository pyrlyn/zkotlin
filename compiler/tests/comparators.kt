// Comparators, collection builders, filterIsInstance, safe casts from Any, ordering of enums and Booleans.
data class P(val n: String, val a: Int)
enum class C { RED, GREEN, BLUE }

fun t0() {
    println(buildString { append("a"); append(1); for (i in 0 until 3) append('x') })
}

fun t1() {
    println(buildList { add(1); add(2) })
    println(buildList<String> { add("s") })
    println(buildList { addAll(listOf(3, 4)); add(5) })
}

fun t2() {
    val l: List<Int> = buildList { for (i in 0 until 3) if (i != 1) add(i) }
    println(l)
}

fun t3() {
    println(buildMap { put("a", 1); put("b", 2) })
    println(buildMap<String, Int> { this["q"] = 4 })
}

fun t4() {
    println(buildSet { add(1); add(1) })
    fun f(): List<String> { return buildList { add("x"); addAll(listOf("y")) } }
    println(f())
}

fun t5() {
    println(listOf(P("b", 2), P("a", 2), P("c", 1)).sortedWith(compareBy({ it.a }, { it.n })))
}

fun t6() {
    println(listOf(P("b", 2), P("a", 2)).sortedWith(compareByDescending { it.n }))
}

fun t7() {
    println(listOf(P("b", 2), P("a", 2), P("c", 1)).sortedWith(compareBy<P> { it.a }.thenBy { it.n }))
}

fun t8() {
    println(listOf(P("b", 2), P("a", 2), P("c", 1)).sortedWith(compareBy<P> { it.a }.thenByDescending { it.n }))
}

fun t9() {
    println(listOf(P("b", 2), P("a", 2), P("c", 1)).sortedWith(compareBy(P::a, P::n)))
}

fun t10() {
    println(listOf(3, 1, 2).sortedWith(Comparator { a, b -> b - a }))
}

fun t11() {
    println(listOf(3, 1, 2).sortedWith { a, b -> a - b })
    println(listOf(3, 1, 2).maxWithOrNull(compareBy { -it }))
    println(listOf("b", "a").minWith(naturalOrder()))
}

fun t12() {
    val c: Comparator<P> = compareBy { it.a }
    println(c.compare(P("a", 1), P("b", 2)))
    println(listOf(P("z", 3), P("y", 1)).sortedWith(c))
    println(listOf(P("z", 1), P("y", 3)).sortedWith(c.reversed()))
}

fun t13() {
    val c = Comparator<Int> { a, b -> b.compareTo(a) }
    println(c.compare(1, 2))
    val m = mutableListOf(1, 3, 2)
    m.sortWith(c)
    println(m)
    m.sortWith(reverseOrder())
    println(m)
    println(listOf(2, 3, 1).sortedWith(naturalOrder<Int>()))
}

fun t14() {
    println(compareValues(1, 2))
    println(compareValues("b", "a"))
    println(compareValuesBy(P("a", 1), P("b", 1)) { it.a })
    println(compareValues(1.5, 1.5))
    println(compareValues(true, false))
    println(compareValues(C.BLUE, C.RED))
}

fun t15() {
    println(listOf(C.BLUE, C.RED).sortedWith(compareBy { it.name }))
    println(listOf("bb", "a", "ccc").sortedWith(compareBy<String> { it.length }.reversed()))
}

fun t16() {
    println(listOf("bb", "a", "cc").sortedWith(compareBy(String::length).thenDescending(naturalOrder())))
}

fun t17() {
    println(listOf(1, null, 3).sortedWith(compareBy { it ?: 9 }))
    println(listOf(P("a", 1), P("b", 2)).sortedWith(compareBy { if (it.a == 1) null else it.a }))
}

fun t18() {
    println(listOf(1, "a", 2, "b").filterIsInstance<String>())
    println(listOf(1, "a", 2, "b").filterIsInstance<Int>().sum())
}

fun t19() {
    println(listOf<Any>(1, P("x", 1)).filterIsInstance<P>().first().n)
    println(listOf<Any>(1, 2L, 'c').filterIsInstance<Char>())
}

fun t20() {
    val r = (1..5).toMutableList()
    r.sort()
    println(r)
    r.sortDescending()
    println(r)
    r.add(9)
    println(r.size)
    println((1..3).toList())
}

fun t21() {
    println(mapOf("b" to 1, "a" to 2).entries.sortedWith(compareBy({ -it.value }, { it.key })).map { it.key })
}

fun t22() {
    println(listOf(3, 1).sortedWith(object : Comparator<Int> { override fun compare(a: Int, b: Int) = a - b }))
}

fun t23() {
    val a: Any = "s"
    println(a as? String)
    println(a as? Int)
    println((a as? Int) ?: 5)
    val b: Any? = null
    println(b as? String)
    println(b as String?)
    println(b as Int?)
    println(a as String?)
}

fun t24() {
    val a: Any = 7
    val i = a as? Int
    if (i != null) println(i + 1)
    println(a as Int?)
    println(a as? List<Int>)
    println((a as? Long)?.plus(1L))
    try { println(a as String?) } catch (e: ClassCastException) { println("cce") }
}

fun t25() {
    val xs: List<Any?> = listOf(1, "x", null, 2.5, listOf(1))
    for (x in xs) { val s = x as? String; val d = x as? Double; println("" + s + d) }
}

fun t26() {
    fun sz(x: Any): Int { val s = x as? String ?: return -1; return s.length }
    println(sz("abc"))
    println(sz(1))
}

fun t27() {
    val m = listOf<Any>(1, "a", 2, "b", 3L, true, C.RED, P("z", 1))
    for (k in 1..2) println(m.filterIsInstance<Int>())
    println(m.filterIsInstance<C>())
    println(m.filterIsInstance<Boolean>())
    println(m.filterIsInstance<Long>().size)
}

fun t28() {
    println(listOf(P("a", 1), P("b", 2)).filterIsInstance<P>().map { it.a })
    println(setOf<Any>(1, "q").filterIsInstance<String>().firstOrNull())
}

fun t29() {
    println(C.RED < C.BLUE)
}

fun t30() {
    println(C.RED.compareTo(C.BLUE))
}

fun t31() {
    println(listOf(C.BLUE, C.RED).sorted())
}

fun t32() {
    println(listOf(C.BLUE, C.RED).maxOrNull())
    println(listOf(C.BLUE, C.RED).sortedBy { it })
}

fun t33() {
    println(true < false)
    println(listOf(true, false).sorted())
    println(true.compareTo(false))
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
}
