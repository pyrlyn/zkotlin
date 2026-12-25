// `check`, `require`, `error` and `repeat` of a class next to the built-in ones: the arguments tell them apart.
class Box(var n: Int) { fun check(s: String) = s.length == n; fun repeat(k: Int) = "r".repeat(k * n); fun error(c: Int) = c + n }
fun Box.both(s: String): () -> Boolean = { check(s) }
fun Box.plain(s: String): Boolean { check(n > 0) { "bad" }; return check(s) }
fun receivers() {
    val b = Box(2); println(b.both("ab")()); println(b.plain("abc")); println(with(b) { check("xy") }); println(b.run { repeat(2) }); println(b.run { listOf(1, 2).map { error(it) } })
    try { b.apply { n = 0 }.plain("") } catch (e: IllegalStateException) { println(e.message) }
}
class V(val lim: Int) { fun require(s: String): Boolean = s.length <= lim
  fun ok(x: Int): Int { require(x > 0) { "neg" }; if (require("abc")) return x; return -x }
  fun error(code: Int): String = "e$code"; fun boom(): Nothing = error("boom"); fun soft() = error(4) }
open class P { fun check(s: String) = s + "!" }
class Q : P() { fun t(): String { check(1 < 2); return check("q") } }
fun main() { println(V(2).ok(3)); println(V(3).ok(3)); println(V(1).soft()); try { V(1).boom() } catch (e: IllegalStateException) { println(e.message) }
  try { V(1).ok(0) } catch (e: IllegalArgumentException) { println(e.message) }; println(Q().t()); receivers() }
