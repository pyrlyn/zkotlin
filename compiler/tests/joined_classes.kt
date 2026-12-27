interface R
class A(val n: Int) : R
class B(val s: String) : R
fun g(n: Int): A? = if (n > 0) A(n) else null
fun main() { val r = g(0) ?: B("b"); println(r is A); println((r as B).s); val q: R = g(1) ?: B("c"); println((q as A).n); val o = g(0) ?: "text"; println(o) }
