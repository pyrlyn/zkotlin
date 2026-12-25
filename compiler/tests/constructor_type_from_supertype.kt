sealed class Opt<out A>
data class So<A>(val a: A) : Opt<A>()
class No<A> : Opt<A>() { fun <B> m(f: (A) -> B): Opt<B> = No(); override fun toString() = "No" }
fun half(n: Int): Opt<Int> = if (n % 2 == 0) So(n / 2) else No()
fun q(n: Int): Opt<Int> = No()
fun main() { println(half(3)); println(q(1)); println(No<Int>().m { "$it" }) }
