// Empty collections, nulls and nullable or different numbers in the branches of if, when and ?:.


fun t0() {
    val a = 1
    val x = if (a > 0) listOf(1) else emptyList()
    println(x)
}

fun t1() {
    val a = 1
    val x = if (a > 1) listOf(1) else emptyList()
    println(x.size)
}

fun t2() {
    val a = 1
    val x = if (a > 1) emptyList() else listOf(1)
    println(x.size)
}

fun t3() {
    val a = 1
    val x = when (a) { 1 -> mapOf("a" to 1); else -> emptyMap() }
    println(x)
}

fun t4() {
    val d = null
    println(d)
}

fun t5() {
    val f: () -> Int? = { null }
    println(f())
}

fun t6() {
    fun <T> g(f: () -> T): T = f()
    println(g<Int?> { null })
}

fun t7() {
    fun <T> g(f: () -> T): T = f()
    println(g { if (1 > 2) 3 else null })
}

fun t8() {
    val xs: List<Int>? = null
    val y = xs ?: emptyList()
    println(y)
}

fun t9() {
    fun h(a: Int): List<String> = if (a > 1) listOf("a") else emptyList()
    println(h(1))
}

fun t10() {
    val a = 1
    val x = if (a > 0) { val r = ArrayList<Int>(); r.add(4); r } else { println("e"); emptyList() }
    println(x)
}

fun t11() {
    val s: String? = null
    val r = s?.split(",") ?: emptyList()
    println(r)
}

fun t12() {
    val m = mapOf("a" to listOf(1))
    val b = m["b"] ?: emptyList()
    println(b)
    val c = m["a"] ?: listOf()
    println(c)
}

fun t13() {
    val a = 3
    val x = if (a > 5) setOf(1) else emptySet()
    println(x.isEmpty())
}

fun t14() {
    val a = 3
    for (x in if (a > 2) listOf(1, 2) else emptyList()) println(x)
}

fun t15() {
    val x: Int? = null
    val c = 1
    println(if (c > 0) x else 5)
}

fun t16() {
    val x: Int? = 4
    val c = 1
    println(if (c > 0) x else 5)
}

fun t17() {
    val x: Int? = 4
    val c = 1
    println(if (c > 1) x else 5)
}

fun t18() {
    val x: Int? = 4
    val c = 1
    val y = if (c > 1) x else if (c > 0) null else 5
    println(y)
}

fun t19() {
    val x: Long? = 4L
    val c = 3
    val y = when (c) { 1 -> x; 2 -> 7L; else -> null }
    println(y)
}

fun t20() {
    val x: Long? = 4L
    val c = 2
    val y = when (c) { 1 -> x; 2 -> 7L; else -> null }
    println(y)
}

fun t21() {
    val x: Double? = 4.5
    val c = 2
    val y = if (c == 2) x else 1.5
    println(y ?: 0.0)
}

fun t22() {
    val x: Boolean? = null
    val c = 2
    val y = if (c == 3) x else true
    println(y == true)
}

fun t23() {
    val xs = listOf(1, null, 3)
    println(xs.map { if (it == null) it else it + 1 })
}

fun t24() {
    val m = mapOf("a" to 1)
    val c = 1
    val y = if (c > 0) m["a"] else 9
    println(y)
    val z = if (c > 0) m["b"] else 9
    println(z)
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
}
