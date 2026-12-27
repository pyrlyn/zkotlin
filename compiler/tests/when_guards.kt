sealed interface Shape
data class Circle(val r: Double) : Shape
data class Rect(val w: Double, val h: Double) : Shape
data object Empty : Shape
enum class Color { RED, GREEN, BLUE }
fun describe(s: Shape): String = when (s) {
    is Circle if s.r > 10.0 -> "big circle"
    is Circle -> "circle ${s.r}"
    is Rect if s.w == s.h && s.w > 1.0 -> "square ${s.w}"
    is Rect -> "rect"
    Empty -> "empty"
}
fun color(c: Color, dark: Boolean) = when (c) { Color.RED if dark -> "maroon"; Color.RED -> "red"; Color.GREEN -> "green"; Color.BLUE -> "blue" }
fun late(c: Color, dark: Boolean) = when (c) { Color.RED -> "red"; Color.GREEN -> "green"; Color.BLUE -> "blue"; Color.RED if dark -> "never" }
fun kind(x: Any?, limit: Int): String = when (x) {
    null -> "null"
    is String if x.length > limit -> "long " + x.uppercase()
    is Int if x in 1..limit -> "small ${x + 1}"
    else if limit > 5 -> "generous"
    is String -> "short $x"
    else -> "other"
}
fun number(n: Int, odd: () -> Boolean) = when (n) { 1, 2 -> "few"; 3 if odd() -> "odd three"; in 4..9 if n % 2 == 0 -> "even"; !in 0..100 if n < 0 -> "negative"; else -> "n" }
fun main() {
    for (s in listOf(Circle(1.0), Circle(11.0), Rect(2.0, 2.0), Rect(1.0, 1.0), Rect(1.0, 2.0), Empty)) println(describe(s))
    println(Color.entries.map { color(it, true) + " " + color(it, false) + " " + late(it, true) })
    println(listOf(null, "abcd", "ab", 2, 9).map { kind(it, 3) })
    println(listOf(null, "abcdefg", "ab", 2, 9).map { kind(it, 6) })
    println(listOf(1, 3, 4, 5, -1, 101).map { number(it) { println("asked"); true } })
    val o: Any = "text"
    val r = when (val y = o) { is String if y.startsWith("t") && y.length == 4 -> y.reversed(); else -> "no" }
    println(r)
    when (o) { is Int -> println("int"); is String if o.isEmpty() -> println("empty") }
}
