// A lambda passed to a member with default arguments, from a plain lambda inside a receiver lambda: it still reaches
// the outer receiver.
class Outer(val n: Int) {
    fun send(x: Int) { println(n + x) }
    fun open(k: Int = 5, f: Inner.() -> Unit) { f(Inner(k)) }
    fun <T> pick(k: T, d: Int = 1, f: Inner.() -> T): T = f(Inner(d))
}
class Inner(val k: Int) {
    fun own(): Int = k
    fun nest(j: Int = 7, f: Inner.() -> Unit) { f(Inner(j)) }
}
fun each(f: (Int) -> Unit) { f(1) }
fun outer(f: Outer.() -> Unit) { f(Outer(100)) }

fun main() {
    outer { each { x -> open { send(x) } } }
    outer { each { x -> open { each { println(own()); send(x) } } } }
    outer { each { open { each { println(own()); println(k + n) } } } }
    outer { each { x -> open { nest { each { println(own() + it); send(x) } } } } }
    outer { each { x -> println(pick("s") { send(x); "t" + n + own() }) } }
}
