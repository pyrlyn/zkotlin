// Which receiver `this` and a call without a receiver mean in lambdas inside each other.
class Base(val k: Int) {
    val length = 100
    fun f(xs: List<Int>) = xs.fold("") { a, x -> a + buildString { append(x); append(this.length + k) } }
    fun g(xs: List<Int>) = xs.fold(0) { a, x -> a + "abc".run { this.length + k + x } }
    fun h(xs: List<Int>) = xs.fold(0) { a, x -> a + with("ab") { this.length } + this.length + x }
    fun self(): () -> Base = { this }
    fun deep(): () -> (() -> Int) = { { this.k } }
    override fun toString() = "Base$k"
}
fun Int.on(f: Int.() -> Int): Int = f(this)
class Inner(val z: Int) {
    fun b(xs: List<Int>) = xs.fold(0) { s, x -> s + x.on { listOf(1).fold(this) { p, q -> p + this + q + z } } }
}

// Members of the library's types.
fun List<Int>.total(): () -> Int = { sum() + size + first() }
fun List<Int>.each(): List<() -> Int> = map { x -> { fold(0) { a, y -> a + this.size + x + "q".let { this.size } } } }
fun String.loud(): () -> (() -> String) = { { uppercase() + length } }
fun String.parts(): () -> String = { listOf(1, 2).fold("") { a, x -> a + substring(x) + length } }
fun String.twice() = this + this
val String.half get() = substring(length / 2)
fun String.own(): () -> (() -> String) = { { twice() + half } }
fun build(f: StringBuilder.() -> Unit) = StringBuilder().apply(f).toString()
fun mixed(xs: List<Int>) = build { append("a"); xs.forEach { append(it) }; val g = { append("z"); append("y") }; g(); append(length) }

// Functions with receiver that a lambda captured, called without one.
class Log { val s = StringBuilder(); fun put(x: Any?) { s.append(x) } }
class Lines { val all = mutableListOf<Log>(); fun line(f: Log.() -> Unit) { val l = Log(); l.f(); all.add(l) } }
fun later(f: () -> Unit) = f()
fun lines(items: List<Any?>, f: Log.(Any?) -> Unit) = Lines().apply { items.forEach { x -> line { f(x); this.f("!") } } }
fun Log.now(f: Log.(Int) -> Unit) { later { f(5) }; later { later { f(6) } } }
class Writer(val f: Log.(Int) -> Unit) {
    fun go(l: Log) { with(l) { f(1) }; l.f(2); val g = { l.f(3) }; g() }
    fun on(l: Log) = l.apply { val g = { f(4) }; g() }
}

fun main() {
    val b = Base(7)
    println(b.f(listOf(1, 2))); println(b.g(listOf(1, 2))); println(b.h(listOf(1, 2))); println(b.self()()); println(b.deep()()())
    println(Inner(2).b(listOf(1, 2)))
    println(listOf(4, 5).total()()); println(listOf(1, 2, 3).each().map { it() })
    println("abc".loud()()()); println("abc".parts()()); println("abcd".own()()()); println(mixed(listOf(1, 2)))
    println(lines(listOf(1, "a", null)) { put(it) }.all.map { it.s.toString() })
    val l = Log()
    l.now { put(it) }
    Writer { put(it) }.go(l)
    Writer { put(it) }.on(l)
    println(l.s)
}
