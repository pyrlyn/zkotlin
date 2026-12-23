// forEach of maps, strings and ranges, map entries as values, and ::println as a function value.

data class P(val n: String, val a: Int)
enum class C { RED, GREEN, BLUE }

fun t0() {
    val m = mapOf("a" to 1, "b" to 2)
    m.forEach { println(it.key + it.value) }
}

fun t1() {
    val m = mapOf("a" to 1, "b" to 2)
    m.forEach { (k, v) -> println("$k=$v") }
}

fun t2() {
    val m = mutableMapOf(3 to "x")
    m.forEach { e -> println(e.value.length + e.key) }
}

fun t3() {
    val m = mapOf("a" to 1, "b" to 2)
    m.forEach { (_, v) -> println(v) }
}

fun t4() {
    val m = mapOf("a" to P("q", 1))
    m.forEach { (k, p) -> println(k + p.n) }
}

fun t5() {
    "abc".forEach { c -> if (c == 'b') return@forEach; println(c) }
}

fun t6() {
    var n = 0
    "a1b2".forEach { if (it.isDigit()) n += it - '0' }
    println(n)
}

fun t7() {
    val s: String? = "xy"
    s?.forEach { print(it) }
    println()
}

fun t8() {
    val s: String? = null
    s?.forEach { print(it) }
    println("none")
}

fun t9() {
    val m: Map<String, Int>? = mapOf("k" to 1)
    m?.forEach { (k, v) -> println(k + v) }
}

fun t10() {
    fun f(m: Map<String, Int>): String { m.forEach { (k, v) -> if (v > 1) return k }; return "-" }
    println(f(mapOf("a" to 1, "b" to 2)))
    println(f(mapOf("a" to 1)))
}

fun t11() {
    fun f(s: String): Int { s.forEach { if (it > 'b') return it.code }; return 0 }
    println(f("abcd"))
    println(f("a"))
}

fun t12() {
    val m = mapOf(1 to 2)
    val r = m.forEach { println(it) }
    println(r)
}

fun t13() {
    val m = mapOf("a" to 1)
    listOf(1, 2).forEach { i -> m.forEach { (k, v) -> println(k + v * i) } }
}

fun t14() {
    val m = HashMap<Int, Int>()
    m[1] = 2
    m.forEach { (k, v) -> println(k + v) }
}

fun t15() {
    "abc".substring(1).forEach(::println)
}

fun t16() {
    val m = mapOf("a" to 1)
    m.toList().forEach { (k, v) -> println(k + v) }
}

fun t17() {
    val m = mapOf("a" to 1, "b" to 2)
    println(m.onEach { println(it.key) }.size)
}

fun t18() {
    "ab".forEachIndexed { i, c -> println("$i$c") }
}

fun t19() {
    val m = mapOf(C.RED to 1)
    m.forEach { (k, v) -> println("$k$v") }
}

fun t20() {
    val m = mapOf("a" to 1)
    m.entries.forEach { (k, v) -> println(k + v) }
    m.keys.forEach { println(it) }
    m.values.forEach { println(it) }
}

fun t21() {
    val m = mapOf("a" to 1)
    m.entries.forEach { println("${it.key} ${it.value}") }
}

fun t22() {
    val fs = ArrayList<() -> Unit>()
    mapOf("a" to 1, "b" to 2).forEach { (k, v) -> fs.add { println(k + v) } }
    fs.forEach { it() }
}

fun t23() {
    val sb = StringBuilder("ab")
    sb.forEach { print(it) }
    println()
}

fun t24() {
    run { "ab".forEach { println(it) } }
}

fun t25() {
    val x = listOf("ab", "c").map { s -> var k = 0; s.forEach { k += it.code }; k }
    println(x)
}

fun t26() {
    listOf("k" to 1).toMap().forEach { println(it) }
}

fun t27() {
    val m = mapOf("a" to 1)
    for (e in m) println(e)
}

fun t28() {
    val m = mapOf("a" to 1, "b" to 2)
    val l = ArrayList<Map.Entry<String, Int>>()
    for (e in m) l.add(e)
    println(l)
}

fun t29() {
    val m = mapOf("a" to 1)
    m.forEach { println(it.key); listOf(5).forEach { println(it) }; println(it.value) }
}

fun t30() {
    val fs = ArrayList<() -> Unit>()
    val m = mapOf("a" to 1, "b" to 2)
    for ((k, v) in m) { fs.add { println(k + v) } }
    for (f in fs) f()
}

fun t31() {
    val fs = ArrayList<() -> Unit>()
    val m = mapOf("a" to 1, "b" to 2)
    for (e in m) { fs.add { println(e) } }
    for (f in fs) f()
}

fun t32() {
    val m = mapOf("a" to 1, "b" to 2)
    o@ for (e in m) { println(e); for (i in 0..3) if (i == 1) continue@o else println(i) }
}

fun t33() {
    val m = mapOf("a" to 1, "b" to 2)
    m.forEach { e -> val s = e.toString(); println(s) }
}

fun t34() {
    listOf(1, 2).forEach(::println)
}

fun t35() {
    listOf(1, 2).forEach({ println(it) })
}

fun t36() {
    listOf(1, 2).onEach(::print).map { it + 1 }.also(::println)
}

fun t37() {
    setOf(1, 2).forEach(::println)
}

fun t38() {
    mapOf(1 to 2).forEach(::println)
}

fun t39() {
    arrayOf("a", "b").forEach(::print)
    println()
}

fun t40() {
    "abc".also(::println).let(::println)
}

fun t41() {
    val f: (Int) -> Unit = ::println
    f(3)
}

fun t42() {
    (1..3).forEach(::println)
}

fun t43() {
    mapOf(1 to 2).toList().forEach(::println)
}

fun t44() {
    mapOf(1 to 2).entries.forEach(::println)
}

fun t45() {
    listOf(1.5, 2.0).map { it * 2 }.forEach(::println)
}

fun t46() {
    println(listOf(1, 2, 3).map({ it * 2 }).filter({ x -> x > 2 }).count({ it > 4 }))
}

fun t47() {
    val m = mutableMapOf("a" to 1)
    val e: Map.Entry<String, Int> = m.entries.first()
    println(e.key + e.value)
    println(e)
}

fun t48() {
    fun best(m: Map<String, Int>): Map.Entry<String, Int>? { var b: Map.Entry<String, Int>? = null; for (e in m) if (b == null || e.value > b.value) b = e; return b }
    println(best(mapOf("a" to 1, "z" to 9, "c" to 3)))
    println(best(mapOf()))
}

fun t49() {
    println(mapOf("b" to 1, "a" to 2).toList())
    println(mapOf("b" to 1, "a" to 2).entries.sortedBy { it.value }.map { it.key })
}

fun t50() {
    (1..3).forEach { println(it) }
}

fun t51() {
    (3 downTo 1).forEach { i -> println(i) }
}

fun t52() {
    val r = 1..3
    r.forEach { println(it) }
}

fun t53() {
    ('a'..'c').forEach { print(it) }
    println()
}

fun t54() {
    (0 until 6 step 2).forEach(::println)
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
