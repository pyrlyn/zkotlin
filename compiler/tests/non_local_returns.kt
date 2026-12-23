// return in a lambda leaves the enclosing function.

data class P(val n: String, val a: Int)

fun t0() {
    fun f(l: List<Int>): Int { l.forEach { if (it > 1) return it }; return 0 }
    println(f(listOf(1, 2, 3)))
}

fun t1() {
    fun f(l: List<Int>): Int { val x = l.getOrElse(5) { return -1 }; return x }
    println(f(listOf(1, 2, 3)))
}

fun t2() {
    fun f(l: List<Int>): String { l.map { if (it > 1) return "big" else it }; return "none" }
    println(f(listOf(1, 2, 3)))
}

fun t3() {
    fun f(l: List<Int>): Boolean { l.any { if (it == 2) return true; false }; return false }
    println(f(listOf(1, 2, 3)))
}

fun t4() {
    fun f(m: Map<String, Int>): Int { val x = m.getOrElse("a") { return -1 }; return x }
    println(f(mapOf("b" to 1)))
}

fun t5() {
    fun f(m: MutableMap<String, Int>): Int { val x = m.getOrPut("a") { return -1 }; return x }
    println(f(mutableMapOf("b" to 1)))
}

fun t6() {
    fun f(l: List<Int>): Int { l.forEachIndexed { i, x -> if (x > 1) return i }; return -1 }
    println(f(listOf(1, 2, 3)))
}

fun t7() {
    fun f(): Int { runCatching { return 5 }; return 0 }
    println(f())
}

fun t9() {
    fun f(l: List<Int>): Int { l.fold(0) { a, x -> if (a > 2) return a else a + x }; return -1 }
    println(f(listOf(1, 2, 3, 4)))
}

fun t10() {
    fun f(l: List<Int>): P { val x = l.firstOrNull { if (it == 3) return P("r", it); false }; return P("n", x ?: 0) }
    println(f(listOf(1, 2, 3)))
    println(f(listOf(1)))
}

fun t12() {
    fun f(l: List<Int>): Int { val x = l.maxByOrNull { if (it == 2) return 100 else it }; return x!! }
    println(f(listOf(1, 2, 3)))
    println(f(listOf(1, 3)))
}

fun t13() {
    fun f(s: Set<Int>): Int { s.forEach { if (it == 2) return it * 10 }; return 1 }
    println(f(setOf(1, 2)))
}

fun t14() {
    fun f(x: Int): Int { val r = runCatching { x / 0 }.getOrElse { return -7 }; return r }
    println(f(1))
}

fun t15() {
    fun f(l: List<Int>): Int { for (i in 1..3) { l.forEach { if (it == i * 2) return i } }; return 0 }
    println(f(listOf(4, 9)))
}

fun t16() {
    fun f(l: List<Int>): List<Int> { return l.map { if (it < 0) return emptyList() else it * 2 } }
    println(f(listOf(1, 2)))
    println(f(listOf(1, -2)))
}

fun t17() {
    fun f(l: List<Int>): Unit { l.filter { if (it == 2) return; println(it); true } }
    f(listOf(1, 2, 3))
}

fun t18() {
    fun f(l: List<String>): String? { l.forEach { a -> l.forEach { b -> if (a + b == "yx") return a + b } }; return null }
    println(f(listOf("x", "y")))
    println(f(listOf("q")))
}

fun t19() {
    fun g(): Int { try { listOf(1, 2).any { if (it == 2) return 7; false } } catch (e: Throwable) { println("no") } finally { println("fin") }; return 5 }
    println(g())
}

fun t20() {
    fun g(): Int { listOf(1).any { try { return 3 } catch (e: Throwable) { println("caught") }; false }; return 5 }
    println(g())
}

fun t21() {
    fun g(): Int? { listOf(1).any { return null }; return 5 }
    println(g())
}

fun t22() {
    fun g(): Int? { listOf(1).any { return it }; return 5 }
    println(g())
}

fun t23() {
    fun g(): List<String> { listOf(1).any { return listOf("a") }; return emptyList() }
    println(g())
}

fun t24() {
    fun g(n: Int) { listOf(1, 2).any { x -> if (x == n) { println("hit"); return }; false }; println("end") }
    g(1)
    g(3)
}

fun t25() {
    fun g(): Any { listOf(1, 2).any { x -> listOf(3, 4).any { y -> if (x + y == 6) return "s$x$y"; false } }; return 1 }
    println(g())
}

fun t26() {
    fun g(): Int { listOf(1, 2).forEach { x -> listOf(3, 4).any { y -> if (x + y == 6) return x * y; false } }; return 1 }
    println(g())
}

fun t27() {
    fun g(): Int { listOf(1, 2).any { x -> listOf(3, 4).forEach { y -> if (x + y == 6) return x * y }; false }; return 1 }
    println(g())
}

fun t28() {
    fun g(k: Int): Int { listOf(1).any { if (k == 0) return 100; val r = g(k - 1); println(r); return r + k }; return 1 }
    println(g(3))
}

fun t29() {
    fun <T> first(xs: List<T>): T { xs.any { return it }; error("none") }
    println(first(listOf(3)))
    println(first(listOf("s")))
}

fun t30() {
    class K(val z: Int) { fun m(xs: List<Int>): Int { xs.any { if (it == z) return it + z; false }; return -1 } }
    println(K(2).m(listOf(1, 2)))
    println(K(9).m(listOf(1)))
}

fun t31() {
    fun g(): P { P("a", 1).apply { if (a == 1) return this }; return P("b", 2) }
    println(g())
}

fun t32() {
    fun g(s: String?): Int { s?.apply { return length }; return 0 }
    println(g("abc"))
    println(g(null))
}

fun t33() {
    fun g(): Boolean { val s = StringBuilder(); s.apply { append("x"); if (length == 1) return true }; return false }
    println(g())
}

fun t34() {
    fun g(): Double { listOf(1).fold(0) { a, b -> return 2.5 }; return 1.0 }
    println(g())
}

fun t35() {
    fun g(): (Int) -> Int { listOf(1).any { k -> return { it + k } }; return { it } }
    println(g()(4))
}

fun t36() {
    fun f(x: Int): String { val r = runCatching { x / 0 }.getOrElse { e -> return "E " + e.message }; return "$r" }
    println(f(1))
}

fun t37() {
    fun f(x: Int): Int { val r = runCatching { x + 1 }.onFailure { return -1 }.getOrThrow(); return r }
    println(f(1))
}

fun t38() {
    fun f(x: Int): Int { runCatching { if (x > 1) return 8; error("e") }.onFailure { println(it.message) }; return 0 }
    println(f(1))
    println(f(2))
}

fun t39() {
    fun f(m: Map<String, Int>): Int { val v = m["a"] ?: run { return -5 }; return v }
    println(f(mapOf("b" to 1)))
}

fun t40() {
    fun f(): Int { val c = listOf(1, 2, 3).count { if (it == 9) return 0; it > 1 }; return c }
    println(f())
}

fun t41() {
    fun f(): Int { repeat(5) { i -> listOf(1, 2, 3).none { if (it * i == 6) return i * 100 + it; false } }; return 0 }
    println(f())
}

fun t42() {
    fun g(): Int { listOf(1, 2).any o@{ x -> listOf(3).any { y -> if (x + y == 5) return x * y; false } }; return 1 }
    println(g())
}

fun t43() {
    fun g(): Int { listOf(5).forEachIndexed { i, x -> if (i == 0) return x }; return 1 }
    println(g())
}

inline fun each(n: Int, f: (Int) -> Unit) { for (i in 0 until n) f(i) }
inline fun <T> pick(xs: List<T>, p: (T) -> Boolean): T? { for (x in xs) if (p(x)) return x; return null }
inline fun guarded(f: () -> Unit) { try { f() } finally { println("cleanup") } }
class Res(val n: String) { fun close() { println("close $n") } }
inline fun <R> Res.using(f: (Res) -> R): R { try { return f(this) } catch (e: Throwable) { println("failed"); throw e } finally { close() } }

fun inEach(): Int { each(5) { if (it == 3) return it * 10 }; return 0 }
fun inPick(): String { pick(listOf("a", "b")) { if (it == "b") return "got $it"; false }; return "no" }
fun inGuarded(): Int { guarded { return 4 }; return 5 }
fun nested(): Int { guarded { each(3) { i -> guarded { if (i == 1) return i } } }; return 5 }
fun inUsing(fail: Boolean): String { val r = Res("r").using { if (!fail) return it.n; if (fail) error("bad"); 3 }; return "$r" }

fun userInline() {
    println(inEach()); println(inPick()); println(inGuarded()); println(nested()); println(inUsing(false))
    println(runCatching { inUsing(true) }.exceptionOrNull()?.message)
}

fun main() {
    userInline()
    t0()
    t1()
    t2()
    t3()
    t4()
    t5()
    t6()
    t7()
        t9()
    t10()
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
}
