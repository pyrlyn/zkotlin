// Scope functions as values on nullable receivers, takeIf/takeUnless, checkNotNull/requireNotNull, if/when with a null branch.

data class P(val n: String, val a: Int)
enum class C { RED, GREEN, BLUE }

fun t0() {
    val s: String? = "ab"
    val r = if (s != null) s.length else null
    println(r)
}

fun t1() {
    val s: String? = "ab"
    val r = s?.let { it.length }
    println(r)
}

fun t2() {
    val s: String? = "ab"
    println(s?.let { it.length } ?: 0)
}

fun t3() {
    val s: String? = null
    println(s?.let { it.length } ?: 0)
}

fun t4() {
    val s: String? = "ab"
    println(s?.also { println(it) })
}

fun t5() {
    val s: String? = "ab"
    println(s?.run { length })
}

fun t6() {
    val s: String? = "ab"
    s?.run { println(length) }
}

fun t7() {
    val s: String? = "ab"
    println(s?.apply { println(length) })
}

fun t8() {
    val x: Int? = 5
    println(x?.let { it + 1 })
    x?.let { println(it) }
    println(x?.takeIf { it > 9 })
}

fun t9() {
    val x: Int? = null
    println(x?.let { it + 1 })
    x?.let { println(it) }
}

fun t10() {
    val s = "ab".apply { println(length) }
    println(s)
}

fun t11() {
    println("ab".run { length + 1 })
    println(with("abc") { length })
    println(5.let { it + 1 })
    println(5.run { this + 1 })
}

fun t12() {
    val l = mutableListOf<Int>().apply { add(1); add(2) }
    println(l)
}

fun t13() {
    val p = P("a", 1).also { println(it) }
    println(p.let { (n, a) -> n + a })
}

fun t14() {
    val s: String? = null
    val t = s?.let { it + "x" } ?: "none"
    println(t)
}

fun t15() {
    val s: String? = null
    val t = s ?: run { println("r"); "z" }
    println(t)
}

fun t16() {
    val p: P? = P("a", 1)
    println(p?.n?.let { it + "!" })
    println(p?.let { it.a })
    println(p?.let { P(it.n, 2) })
}

fun t17() {
    fun f(s: String?): Int? { return s?.let { if (it == "a") return 1; it.length } }
    println(f("a"))
    println(f("bcd"))
    println(f(null))
}

fun t18() {
    fun f(s: String?): String { s?.let { return it }; return "none" }
    println(f("a"))
    println(f(null))
}

fun t19() {
    val s: String? = "7"
    println(s?.let { it.toIntOrNull() }?.let { it * 2 })
    println(s?.let { null })
}

fun t20() {
    val m = mapOf("a" to 1)
    println(m["a"]?.let { it + 1 })
    m["b"]?.let { println(it) } ?: println("absent")
}

fun t21() {
    var c = 0
    val s: String? = "a"
    s?.let { c++ }
    println(c)
    println(s?.let { println(it) })
}

fun t22() {
    val l: List<Int>? = listOf(1, 2)
    println(l?.let { it.map { x -> x + 1 } })
    println(l?.takeIf { it.isNotEmpty() }?.first())
}

fun t23() {
    val s: String? = "a"
    val f = s?.let { v -> { v + "z" } }
    println(f?.invoke())
}

fun t24() {
    println(listOf("a", null, "b").mapNotNull { it?.let { x -> x + x } })
}

fun t25() {
    println("abc".takeIf { it.length > 5 } ?: "short")
    println(P("a", 1).takeIf { it.a == 1 })
    println(7.takeUnless { it == 7 })
}

fun t26() {
    fun g(s: String?): Int { return s?.let { it.length } ?: -1 }
    println(g("abc"))
    println(g(null))
}

fun t27() {
    val s: String? = "q"
    val n: Int = s?.let { v -> val k = v.length; k * 3 } ?: 4
    println(n)
}

fun t28() {
    val x: Int? = 3
    println(x?.let(fun(v: Int): Int { return v * 2 }))
    println(5.let { v -> if (v > 3) "big" else "small" })
}

fun t29() {
    val s: String? = "ab"
    println(s?.let(String::length))
    println("abc".let(String::length))
    println(listOf(1).let { it.size })
}

fun t30() {
    val s: String? = "a"
    s?.let { println(it) } ?: println("absent")
    val n: String? = null
    n?.let { println(it) } ?: println("absent")
}

fun t31() {
    val x: Int? = 3
    if (x != null) println(x.let { it + 1 })
    val y = x?.takeUnless { it == 3 }
    println(y)
    println(y == null)
}

fun t32() {
    fun f(x: Any): Int { require(x is String); return x.length }
    println(f("abc"))
    try { f(1) } catch (e: IllegalArgumentException) { println(e.message) }
}

fun t33() {
    fun f(x: Int?): Int { requireNotNull(x); return x + 1 }
    println(f(1))
    try { f(null) } catch (e: IllegalArgumentException) { println(e.message) }
}

fun t34() {
    fun f(x: Int?): Int { return checkNotNull(x) { "no " + "x" } * 2 }
    println(f(4))
    try { f(null) } catch (e: IllegalStateException) { println(e.message) }
}

fun t35() {
    fun f(x: P?): String { val p = checkNotNull(x); return p.n }
    println(f(P("z", 1)))
    println(requireNotNull("q").length)
}

fun t36() {
    fun <T : Any> f(x: T?): T { return requireNotNull(x) }
    println(f("a"))
    println(f(5))
}

fun t37() {
    val l = listOf("a", "bbb").firstOrNull { it.length > 2 }?.also { println("found " + it) }?.length ?: 0
    println(l)
}

fun t38() {
    val c: C? = C.RED
    println(c?.takeIf { it == C.RED }?.name)
    println(c?.let { when (it) { C.RED -> 1; else -> null } })
}

fun t39() {
    val d: Double? = 1.5
    println(d?.let { it * 2 })
    val b: Boolean? = true
    println(b?.let { !it })
    val ch: Char? = 'c'
    println(ch?.let { it + 1 })
    println(5L.takeIf { it > 1 })
}

fun t40() {
    val c = true
    val r = if (c) 5 else null
    println(r)
}

fun t41() {
    val c = true
    val r: Int? = if (c) 5 else null
    println(r)
}

fun t42() {
    val s: String? = "ab"
    val r: Int? = if (s != null) s.length else null
    println(r)
}

fun t43() {
    val s: String? = "ab"
    val r = if (s != null) { s.length } else null
    println(r)
}

fun t44() {
    val s = "ab"
    val r = if (s != "x") s.length else null
    println(r)
}

fun t45() {
    val s: String? = "ab"
    val r = if (s != null) s + "x" else null
    println(r)
}

fun t46() {
    val s: String? = "ab"
    val r = if (s == null) null else s.length
    println(r)
}

fun t47() {
    val s = "ab"
    val n: Int? = 4
    val r = if (s != "x") n else null
    println(r)
}

fun t48() {
    val s = "ab"
    val r = when { s == "x" -> null; else -> s.length }
    println(r)
}

fun t49() {
    val s = "ab"
    val r = when { s == "x" -> null; s == "y" -> 1; else -> 2 }
    println(r ?: 0)
}

fun t50() {
    val s = "ab"
    val r = if (s == "ab") Unit else null
    println(r)
}

fun t51() {
    val s: Int? = 3
    val r = if (s != null) s + 1 else null
    println(r)
}

fun t52() {
    val s: Int? = 3
    val r = if (s != null) (if (s > 5) s else null) else null
    println(r)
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
}
