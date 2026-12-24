// Generators: sequence { }, iterator { }, yield, yieldAll; leaving one unfinished frees it. Output is that of kotlinc-jvm.


fun t0() {
    class R(val a: Int) : Iterable<Int> { override fun iterator(): Iterator<Int> = iterator { yield(a); yield(a + 1) } }
    for (x in R(1)) println(x)
    println(R(4).toList())
    println(R(5).map { it * 2 })
}

fun t1() {
    println(sequence { yield(1); yield(2) }.toList())
}

fun t2() {
    val s = sequence { var a = 0; var b = 1; while (true) { yield(a); val t = a + b; a = b; b = t } }
    println(s.take(10).toList())
    println(s.first { it > 50 })
}

fun t3() {
    val s = sequence { println("start"); yield("a" + 1); println("mid"); yield("b" + 2); println("end") }
    for (x in s) println(x)
    println(s.first())
}

fun t4() {
    println(sequence { yieldAll(listOf(1, 2)); yieldAll(sequenceOf(3)); yieldAll(4..5); yieldAll(listOf(6).iterator()) }.toList())
}

fun t5() {
    val s = sequence { try { yield("x" + 1); yield("y" + 2) } finally { println("fin") } }
    println(s.first())
    println(s.toList())
}

fun t6() {
    val s = sequence { try { yield("x" + 1); yield("y" + 2) } catch (e: Throwable) { println("caught") } }
    println(s.first())
    println(s.toList())
}

fun t7() {
    val s = sequence { yield(1); throw IllegalStateException("bad") }
    try { println(s.toList()) } catch (e: IllegalStateException) { println(e.message) }
}

fun t8() {
    fun walk(n: Int): Sequence<Int> = sequence { if (n > 0) { yieldAll(walk(n - 1)); yield(n); yieldAll(walk(n - 1)) } }
    println(walk(3).toList())
    println(walk(5).take(4).toList())
}

fun t9() {
    val it = iterator { yield(1); yield(2) }
    while (it.hasNext()) println(it.next())
}

fun t10() {
    val it = iterator<Int> { yield(1); yield(2) }
    println(it.next())
    println(it.next())
    println(it.hasNext())
    try { it.next() } catch (e: NoSuchElementException) { println("none") }
}

fun t11() {
    val s = sequence { for (i in 1..3) { val l = listOf("v$i", "w$i"); for (x in l) yield(x) } }
    for (x in s) { if (x == "w2") break; println(x) }
    println(s.zip(s.drop(1)).take(2).toList())
    println(s.map { it + "!" }.filter { "w" in it }.first())
}

fun t12() {
    val f = { s: Sequence<String> -> var r = ""; for (x in s) if (x.length > 2) { r = x; break }; r }
    println(f(sequence { var x = "a"; while (true) { yield(x); x += "b" } }))
}

fun t13() {
    val s = sequence { yield(listOf(1)); yield(listOf(2, 3)) }
    println(s.flatten().take(2).toList())
    println(s.flatMap { x -> sequence { for (y in x) { yield(y); yield(-y) } } }.take(3).toList())
}

fun t14() {
    val s = sequence { yield(1); try { yield(2) } finally { println("f") }; yield(3) }
    val i = s.iterator()
    println(i.next())
    println(i.next())
    println(i.next())
    println(i.hasNext())
}

fun t15() {
    val s = sequence<Any> { yield(1); yield("a") }
    println(s.toList())
    val e = sequence<Int> { }
    println(e.toList())
    println(e.none())
}

fun t16() {
    val s = sequence { yield(1); return@sequence }
    println(s.toList())
    for (i in 1..3) for (x in sequence { while (true) yield(i * 10) }) { if (i < 3) break; println(x); break }
}

fun t17() {
    val s = sequence { try { yield("a" + 1); yield("b" + 2) } finally { println("fin") } }
    run { for (x in s) { println(x); break } }
    try { for (x in s) { if (x == "b2") throw IllegalStateException("stop") else println(x) } } catch (e: IllegalStateException) { println(e.message) }
}

fun t18() {
    val inner = sequence { for (i in 1..9) yield("i$i") }
    val outer = sequence { for (x in inner) { yield(x + "o") } }
    println(outer.first())
    println(outer.map { it.length }.take(2).toList())
    println(outer.zip(inner).first())
}

fun t19() {
    val s = sequence { try { yield("a" + 1); yield("b" + 2) } catch (e: IllegalStateException) { println("never") } finally { println("done") } }
    for (x in s) { println(x) }
    println(s.any { it == "a1" })
    println(s.indexOf("b2"))
    println("a1" in s)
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
