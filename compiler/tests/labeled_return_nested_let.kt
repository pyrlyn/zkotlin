// `return@label` with a value out of a lambda nested in the labelled one, and `null.also { }` as the value.
data class Row(val name: String, val pay: Int)
fun parse(lines: List<String>) = lines.mapIndexedNotNull { i, line ->
    line.split(",").takeIf { it.size == 2 }?.let { (n, s) -> Row(n, s.trim().toIntOrNull() ?: return@mapIndexedNotNull null.also { println("row ${i + 1}: bad pay '$s'") }) }
}
fun size(xs: List<String>) = xs.map { l -> l.toIntOrNull()?.let { n -> if (n > 5) return@map "big"; "small $n" } ?: "none" }
fun total(xs: List<List<Int>>): List<Int> = xs.map { row -> var sum = 0; row.forEach { if (it < 0) return@map -1; sum += it }; sum }
fun deep(xs: List<String?>): List<Int?> = xs.map { s -> s?.let { a -> a.toIntOrNull()?.also { if (it == 0) return@map null } ?: return@map -a.length } }
fun last(x: Int?): String? = if (x != null) "x$x" else null.also { println("nothing, $it") }
fun main() {
    println(parse(listOf("ann,100", "bob,x", "bad", "dan, 90")))
    println(size(listOf("1", "x", "7")))
    println(total(listOf(listOf(1, 2), listOf(3, -1, 4), emptyList())))
    println(deep(listOf("5", null, "0", "abc")))
    println(last(1)); println(last(null))
    val counted = run { var n = 0; val r = listOf(1, 2, 3).map { x -> x.let { n++; if (it == 2) return@map 20 }; x }; r to n }
    println(counted)
}
