// AutoCloseable and use: closed on success, failure and a return out of the block; suppressed exceptions; null resources.
class Res(val name: String, val failing: Boolean = false) : AutoCloseable {
    fun read(): String = "data of $name"
    override fun close() {
        println("close $name")
        if (failing) throw IllegalStateException("close failed")
    }
}

interface Counter : AutoCloseable { fun next(): Int }

class UpTo(val limit: Int) : Counter {
    var n = 0
    override fun next(): Int = if (n < limit) ++n else error("exhausted")
    override fun close() { println("closed at $n") }
}

fun first(xs: List<Int>): Int {
    Res("loop").use { for (x in xs) if (x > 1) return x }
    return -1
}

fun open(ok: Boolean): Res? = if (ok) Res("maybe") else null

fun main() {
    println(Res("a").use { it.read() })
    println(Res("n").use { r -> r.read().length })
    println(first(listOf(1, 2, 3)))
    println(first(listOf(1)))
    try { Res("b").use { println("in"); error("body") } } catch (e: IllegalStateException) { println("caught ${e.message}") }
    try { Res("c", true).use { println("in") } } catch (e: IllegalStateException) { println("caught ${e.message}") }
    try { Res("d", true).use { error("body") } } catch (e: IllegalStateException) { println("caught ${e.message} ${e.suppressedExceptions.size}") }
    println(open(true).use { it?.read() })
    println(open(false).use { it?.read() })
    Res("outer").use { a -> Res("inner").use { b -> println(a.name + b.name) } }
    val c = AutoCloseable { println("lambda closed") }
    c.use { println("using") }
    val xs: List<AutoCloseable> = listOf(Res("x"), Res("y"))
    for (x in xs) x.close()
    val counter: Counter = UpTo(2)
    println(counter.use { it.next() + it.next() })
    val e = IllegalStateException("main")
    e.addSuppressed(RuntimeException("first"))
    e.addSuppressed(IllegalArgumentException("second"))
    println(e.suppressedExceptions.map { it.message })
}
