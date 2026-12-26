// After a branch `!is T` or `null` the branches below see the subject as T.
fun f(x: Any): String = when (x) { !is Int -> "no"; in 1..4 -> "low"; else -> "hi" }
fun g(x: Any): Int { if (x !is String) return 0; return x.length }
fun h(x: Any?): String = when (x) { null -> "null"; !is String -> "other"; "a" -> "A"; else -> x + x.length }
fun main() { println(f(5)); println(f(2)); println(f("s")); println(g("abc")); println(h("a")); println(h("bc")); println(h(null)); println(h(1)) }
