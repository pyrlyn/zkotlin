// A `var` of a function type with a receiver that lambdas share: they see the value assigned last.
fun assigned() {
    var f: String.(Int) -> String = { this }
    val use = { x: String -> x.f(2) }
    f = { this.repeat(it) }
    println(use("ab"))
    println("c".f(3))
    var g: Int.() -> Int = { this + 1 }
    val h = { g = { this * 10 } }
    println(4.g())
    h()
    println(4.g())
    late()
}
fun late() {
    lateinit var f: Int.(Int) -> Int
    val g = { x: Int -> x.f(1) }
    f = { this + it }
    println(g(4))
    f = { this - it }
    println(g(4)); println(7.f(2)); println(f(7, 2))
}
class M(val n: Int) { fun twice() = n * 2 }
class P { var on: M.(Int) -> Int = { n + it }; fun run(m: M) = m.on(3) }
fun build(block: StringBuilder.() -> Unit): String { val sb = StringBuilder(); sb.block(); return sb.toString() }
fun implicit() {
    val p = P(); println(p.run(M(1))); p.on = { twice() * it }; println(p.run(M(4)))
    var extra: StringBuilder.() -> Unit = { append("a") }
    val both = { build { extra(); extra() } }
    println(both())
    extra = { append("bc") }
    println(both())
    var h: (String.() -> Int)? = null
    println(h?.invoke("abc"))
    h = { length }
    println(h?.invoke("abc"))
    var steps = 0
    fun loop(): Int { do { steps++; if (steps == 4) return steps } while (true) }
    println(loop())
    fun name(x: Int): String { while (true) { return when { x > 0 -> "pos"; else -> "neg" } } }
    println(name(1) + name(-1) + steps)
}
fun nested() {
    var extra: StringBuilder.() -> Unit = { append("a") }
    val g = { extra = { append("bc") } }
    val sb = StringBuilder()
    with(sb) { extra() }
    g()
    with(sb) { extra() }
    println(sb)
}
fun main() { assigned(); implicit(); nested() }
