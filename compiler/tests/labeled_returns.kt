// return@label out of lambdas: of functions expanded in place, of functions taking a lambda object, with and without a value.


fun t0() {
    listOf(1, 2, 3).forEach { if (it == 2) return@forEach; println(it) }
}

fun t1() {
    println(listOf(1, 2, 3).map { if (it == 2) return@map 0; it * 2 })
}

fun t2() {
    println(listOf("1", "x", "3").map { val n = it.toIntOrNull() ?: return@map -1; n * 2 })
}

fun t3() {
    println(listOf("1", "x", "3").mapNotNull { val n = it.toIntOrNull() ?: return@mapNotNull null; n * 2 })
}

fun t4() {
    println(listOf(1, 2, 3, 4).filter { if (it == 2) return@filter false; if (it == 3) return@filter true else println("e$it"); it > 3 })
}

fun t5() {
    listOf(1, 2, 3).forEach { x -> for (i in 1..3) { if (i == x) return@forEach; println("$x $i") } }
}

fun t6() {
    listOf(1, 2).forEach l@{ x -> listOf(1, 2).forEach { y -> if (x == y) return@l; println("$x $y") } }
}

fun t7() {
    val r = run { if (listOf(1).isEmpty()) return@run "a"; "b" }
    println(r)
}

fun t8() {
    val r = with(StringBuilder()) { append("x"); if (length == 1) return@with "one"; toString() }
    println(r)
}

fun t9() {
    println(listOf(1, 2, 3).any { x -> when (x) { 1 -> return@any false; 2 -> return@any true }; false })
}

fun t10() {
    println(listOf(3, 1, 2).sortedBy { if (it == 3) return@sortedBy 0; it })
}

fun t11() {
    val r = "ab".let { if (it.length > 5) return@let 1; when (it) { "ab" -> { println("ab"); 7 }; else -> return@let 2 } }
    println(r)
}

fun t12() {
    fun each(n: Int, f: (Int) -> Unit) { for (i in 0 until n) f(i) }
    each(5) { if (it % 2 == 0) return@each; println(it) }
}

fun t13() {
    fun <T> pick(xs: List<T>, p: (T) -> Boolean): T? { for (x in xs) if (p(x)) return x; return null }
    println(pick(listOf(1, 2, 3)) { if (it < 2) return@pick false; true })
}

fun t14() {
    val f = { x: Int -> x + 1 }
    val g: (Int) -> Int = l@{ if (it > 2) return@l 9; it }
    println(f(1) + g(3) + g(1))
}

fun t15() {
    listOf(1, 2, 3).forEach { try { if (it == 2) return@forEach; println(it) } finally { println("f$it") } }
}

fun t16() {
    fun h(): Int { listOf(1, 2).forEach { if (it == 2) return@h it * 5 }; return 0 }
    println(h())
}

fun t17() {
    val x = listOf(1, 2, 3).fold(0) { a, v -> if (v == 2) return@fold a; a + v }
    println(x)
}

fun t18() {
    println(runCatching { if (listOf(1).size == 1) return@runCatching "q"; "w" }.getOrNull())
}

fun t19() {
    println(listOf(1, 2, 3).sumOf { val k = if (it == 2) return@sumOf 100 else it * 2; k + 1 })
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
}
