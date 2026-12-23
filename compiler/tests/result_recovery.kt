// The types of getOrElse, getOrDefault, recover and recoverCatching: common supertypes of the result and the lambda.


fun t0() {
    println(runCatching { "12".toInt() }.getOrElse { null })
}

fun t1() {
    println(runCatching { "zz".toInt() }.getOrElse { null })
}

fun t2() {
    println(runCatching { "zz".toInt() }.getOrDefault(null))
}

fun t3() {
    println(runCatching { "12".toInt() }.getOrDefault(7) + 1)
}

fun t4() {
    println(runCatching { "zz".toInt() }.getOrElse { "bad" })
}

fun t5() {
    println(runCatching { "zz".toInt() }.getOrDefault("bad"))
}

fun t6() {
    open class A(val n: Int)
    class B : A(1)
    class D : A(2)
    val x = runCatching { B() }.getOrElse { D() }
    println(x.n)
}

fun t7() {
    open class A(val n: Int)
    class B : A(1)
    class D : A(2)
    val x = runCatching { if (1 > 0) error("e"); B() }.getOrElse { D() }
    println(x.n)
}

fun t8() {
    open class A(val n: Int)
    class B : A(1)
    class D : A(2)
    println(runCatching { if (1 > 0) error("e"); B() }.recover { D() }.getOrThrow().n)
}

fun t9() {
    println(runCatching { "zz".toInt() }.recover { "r" })
}

fun t10() {
    println(runCatching { "zz".toInt() }.recoverCatching { null }.getOrNull())
}

fun t11() {
    println(runCatching { "zz".toInt() }.recoverCatching { if (1 > 0) error("again"); "s" }.exceptionOrNull()?.message)
}

fun t12() {
    val r = runCatching { error("x") }.getOrElse { 5 }
    println(r)
}

fun t13() {
    val r = runCatching { throw IllegalStateException("x") }.recover { "k" }
    println(r.getOrNull())
}

fun t14() {
    val r = runCatching { error("x") }.getOrDefault("d")
    println(r.length)
}

fun t15() {
    println(runCatching { error("x") }.exceptionOrNull()?.message)
}

fun t16() {
    fun f(s: String): Int { val v = runCatching { s.toInt() }.getOrElse { return -1 }; return v * 2 }
    println(f("4"))
    println(f("q"))
}

fun t17() {
    fun f(s: String): Int = runCatching { s.toInt() }.getOrElse { throw IllegalArgumentException("no $s") }
    println(f("4"))
    println(runCatching { f("q") }.exceptionOrNull()!!.message)
}

fun t18() {
    val l: Any = runCatching { 4 }.getOrElse { "s" }
    println(l)
}

fun t19() {
    val l: Long? = runCatching { 4L }.getOrElse { null }
    println(l)
}

fun t20() {
    println(runCatching { 4 }.fold({ "ok $it" }, { null }))
}

fun t21() {
    println(runCatching { println("u") }.getOrElse { "s" })
}

fun t22() {
    println(runCatching { listOf(1, 2) }.getOrElse { emptyList() }.size)
}

fun t23() {
    println(runCatching { listOf(1, 2) }.getOrDefault(emptyList()).size)
}

fun t24() {
    println(runCatching<Int?> { null }.getOrElse { 3 })
}

fun t25() {
    println(runCatching { "zz".toInt() }.getOrElse { if (it.message == null) return@getOrElse 1; 2 })
}

fun t26() {
    println(listOf("1", "x").map { s -> runCatching { s.toInt() }.getOrElse { null } })
}

fun t27() {
    println(runCatching { "zz".toInt() }.recoverCatching { e -> listOf(1, 2).map { it + e.message!!.length } }.getOrElse { null })
}

fun t28() {
    val s = runCatching { "zz".toInt() }.recover { null }.getOrElse { 5 }
    println(s)
}

fun t29() {
    val r = runCatching<Int?> { null }
    println(r.getOrThrow())
}

fun t30() {
    val r = Result.success<Int?>(null)
    println(r.getOrNull())
}

fun t31() {
    val r = runCatching<String?> { null }
    println(r.getOrThrow())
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
}
