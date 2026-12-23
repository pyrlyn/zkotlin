// Suspend calls in lambdas of inline functions: the library's, the program's own, nested ones, with returns and exceptions.
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*

suspend fun late(x: Int): Int { delay(1); return x }
suspend fun odd(x: Int): Int { delay(1); if (x % 2 == 0) throw IllegalStateException("even $x"); return x }

inline fun twice(f: () -> Unit) { f(); f() }
inline fun plusOne(f: () -> Int): Int = f() + 1
inline fun forwarded(f: () -> Int): Int = plusOne(f) * 2
inline fun wrapped(f: () -> Int): Int = plusOne { f() } * 3
inline fun chain(x: Int, f: (Int) -> Int, g: (Int) -> Int): Int = g(f(x))
inline fun <T> timed(name: String, f: () -> T): T {
    println("start $name")
    try { return f() } finally { println("end $name") }
}

class Box(val v: Int) {
    inline fun <R> read(f: (Int) -> R): R = f(v)
    inline fun each(f: (Int) -> Unit) { for (i in 1..v) f(i) }
}

suspend fun collections() {
    val xs = listOf(1, 2, 3)
    println(xs.any { delay(1); it > 2 })
    println(xs.all { late(it) < 3 })
    println(xs.none { late(it) == 5 })
    println(xs.fold(0) { a, b -> delay(1); a + b })
    println(xs.mapIndexed { i, x -> late(x) + i })
    println(xs.firstOrNull { late(it) == 2 })
    println(xs.flatMap { listOf(late(it), it) })
    println(xs.associateWith { late(it) + 1 })
    println(xs.partition { late(it) > 1 })
    println(xs.maxOf { late(it) })
    println(xs.takeWhile { late(it) < 3 })
    println(listOf("a", "bb", "c").groupBy { late(it.length) })
    println(mapOf("a" to 1).mapValues { late(it.value) + 1 })
    println(mapOf("a" to 1, "b" to 2).filter { (_, v) -> late(v) > 1 })
    println(listOf(listOf(1, 2), listOf(3)).any { l -> l.any { late(it) == 3 } })
    println((1..3).any { late(it) == 3 })
    println("abc".any { delay(1); it == 'c' })
    listOf("a", "b").forEachIndexed { i, s -> delay(1); println("$i$s") }
    val m = HashMap<String, Int>()
    println(m.getOrPut("a") { late(5) })
    println(m)
}

suspend fun scopes() {
    println("x".let { delay(1); it + "y" })
    println("z".also { delay(1) })
    println(with("q") { delay(1); length })
    println("w".run { delay(1); this + "!" })
    println(StringBuilder("k").apply { delay(1); append("l") })
    println(buildString { append("a"); delay(1); append("b") })
    println(buildList { add(1); delay(1); add(2) })
}

suspend fun early(): String {
    val r = runCatching { delay(1); return "early" }
    return "late $r"
}

suspend fun find(xs: List<Int>): String {
    val r = xs.map { delay(1); if (it > 2) return "big $it"; it + 1 }
    return r.toString()
}

suspend fun results() {
    println(runCatching { late(3) }.getOrNull())
    println(runCatching { odd(1) }.isSuccess)
    println(runCatching { odd(2) }.exceptionOrNull()!!.message)
    println(runCatching { odd(4) }.getOrElse { late(-1) })
    println(early())
    println(find(listOf(1, 2, 3)))
    println(find(listOf(0)))
    try {
        listOf(1, 2).any { odd(it) == 5 }
    } catch (e: IllegalStateException) {
        println(e.message)
    } finally {
        println("finally")
    }
}

suspend fun own() {
    var n = 0
    twice { delay(1); n++ }
    println(n)
    println(plusOne { late(5) })
    println(plusOne { 6 })
    println(forwarded { late(5) })
    println(wrapped { late(5) })
    println(chain(1, { late(it) + 1 }, { it * 10 }))
    println(chain(1, { it + 1 }, { late(it) * 10 }))
    println(timed("a") { delay(1); timed("b") { late(4) } })
    println(Box(3).read { late(it) * 2 })
    Box(2).each { delay(1); println(it) }
}

fun main() = runBlocking {
    collections()
    scopes()
    results()
    own()
    val a = async { listOf(1, 2).sumOf { late(it) } }
    val b = async { listOf(3, 4).sumOf { late(it) } }
    println(a.await() + b.await())
    println(listOf(1, 2).map { i -> async { late(i) * 2 } }.sumOf { it.await() })
    val job = launch { try { listOf(1).any { delay(100000); true } } finally { println("cancelled") } }
    delay(5)
    job.cancel()
    job.join()
    println(withTimeoutOrNull(5000) { listOf(1, 2).any { late(it) == 2 } })
    println(coroutineScope { listOf(1).all { late(it) == 1 } })
    flowOf(1, 2).collect { x -> println(listOf(x).any { late(it) == 2 }) }
    val c = Channel<Int>(3)
    c.send(1); c.send(2)
    println(listOf(0, 0).mapIndexed { i, _ -> c.receive() + i })
}
