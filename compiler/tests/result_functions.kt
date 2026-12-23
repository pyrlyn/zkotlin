// The functions of Result, and runCatching with a receiver.

data class P(val n: String, val a: Int)

fun t0() {
    val r = runCatching { "12".toInt() }
    println(r.getOrElse { -1 })
    println(r)
    println(runCatching { "zz".toInt() }.getOrElse { -1 })
}

fun t1() {
    runCatching { 1 / 1 }.onSuccess { println("ok $it") }.onFailure { println("fail") }
    runCatching { error("boom") }.onSuccess { println("ok") }.onFailure { println("fail ${it.message}") }
}

fun t2() {
    println(runCatching { 4 }.map { it * 2 }.getOrThrow())
    println(runCatching { "a" }.map { it.length }.getOrNull())
    println(runCatching<Int> { throw IllegalStateException("x") }.map { it + 1 }.exceptionOrNull()?.message)
}

fun t3() {
    println(runCatching<Int> { throw IllegalStateException("x") }.recover { 7 }.getOrNull())
    println(runCatching { 3 }.recover { 7 }.getOrNull())
}

fun t4() {
    println("abc".runCatching { length }.getOrNull())
    println("abc".runCatching { this.toInt() }.isFailure)
}

fun t5() {
    println(runCatching { 1 }.mapCatching { if (it == 1) error("bad") else it }.exceptionOrNull()?.message)
    println(runCatching<Int> { error("a") }.recoverCatching { error("b") }.exceptionOrNull()?.message)
}

fun t6() {
    println(runCatching { 5 }.fold({ "v$it" }, { "e" }))
    println(runCatching<Int> { error("q") }.fold({ "v$it" }, { "e${it.message}" }))
}

fun t7() {
    println(runCatching<Int> { error("q") }.getOrDefault(3))
    println(Result.success(3).getOrElse { 0 })
    println(Result.failure<Int>(IllegalArgumentException("i")).getOrElse { it.message!!.length })
}

fun t8() {
    val r: Result<String> = runCatching { listOf("a", "b").first { it > "a" } }
    println(r.isSuccess)
    if (r.isSuccess) println(r.getOrThrow())
}

fun t9() {
    fun load(n: Int): Result<P> { return if (n > 0) Result.success(P("p", n)) else Result.failure(IllegalArgumentException("neg")) }
    println(load(1).map { it.a }.getOrElse { 0 })
    println(load(-1).getOrNull()?.n ?: "none")
    load(-2).onFailure { println(it.message) }
}

fun t10() {
    try { runCatching { error("again") }.getOrThrow() } catch (e: IllegalStateException) { println(e.message) }
}

fun t11() {
    runCatching { println("side") }.onSuccess { println("done") }
    println(runCatching { listOf(1, 2) }.map { it.sum() }.getOrElse { 0 })
}

fun t12() {
    println(runCatching<String?> { null }.getOrNull())
    println(runCatching<String?> { null }.isSuccess)
    println(runCatching<String> { throw Exception() }.getOrElse { it.message ?: "no message" })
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
}
