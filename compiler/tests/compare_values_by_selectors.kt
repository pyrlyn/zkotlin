// `compareValuesBy` with several selectors: a later one is called only when the earlier ones are equal.
class P(val a: Int, val b: String?, val c: Double)
fun loud(p: P): Double { println("c"); return p.c }
fun order(x: P, y: P) = compareValuesBy(x, y, { it.a }, { it.b }, { loud(it) })
fun main() {
    println(order(P(1, "x", 1.0), P(2, "x", 1.0))); println(order(P(1, null, 1.0), P(1, "x", 1.0)))
    println(order(P(1, "x", 2.0), P(1, "x", 1.0))); println(compareValuesBy(P(1, "x", 2.0), P(1, "x", 1.0), P::a, P::b))
}
