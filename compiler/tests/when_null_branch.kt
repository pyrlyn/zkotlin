fun kind(p: Char?): String = when (val c = p) { null -> "n"; in '0'..'9' -> "d"; else -> if (c.isLetter()) "l" else "o$c" }
fun range(p: Int?): String = when (p) { null -> "n"; in 1..3 -> "r"; !in 4..9 -> "far"; else -> "m${p + 1}" }
fun text(p: String?): String = when (p) { null, "" -> "e"; in listOf("a") -> "a"; else -> p.uppercase() }
fun main() {
    println(kind('1') + kind(null) + kind('a') + kind('-')); println(range(1) + range(null) + range(5) + range(50)); println(text(null) + text("a") + text("b"))
}
