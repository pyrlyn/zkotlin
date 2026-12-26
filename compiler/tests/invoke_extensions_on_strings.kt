// Strings and other values called through an extension `invoke`, as in builders of HTML.
operator fun String.invoke(n: Int) = "$this$n"
class H { operator fun String.invoke(n: Int, b: () -> Unit) { println("$this$n"); b() }; operator fun String.invoke(b: H.() -> Unit) { println("<$this>"); b(); println("</$this>") }; fun go() { "a"(1) { println("in") }; "b" { "c" { println("deep") } } } }
fun main() { more("s", Money(4)) { it + 1 }; println(shadow("9")); println("x"(3)); H().go(); with(H()) { "q" { "z"(4) { println(5) } } } }
class Money(val n: Int); operator fun Money.invoke(k: Int) = n * k
fun more(s: String, m: Money, f: (Int) -> Int) { println(s(7)); println(m(3)); println(f(1)); listOf(m).forEach { println(it(2)) }; val h = H(); with(h) { s { println("body") } } }
fun x(n: Int) = n; fun shadow(x: String) = x(2)
