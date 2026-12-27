sealed interface R { class A(val n: Int) : R; class B(val s: String) : R }
fun f(s: String): R = s.toIntOrNull()?.let { R.A(it) } ?: R.B("no")
fun main() { println(when (val r = f("x")) { is R.A -> "a${r.n}"; is R.B -> r.s }) }
