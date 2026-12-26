// `flatMap` takes any collection from its lambda.
data class Row(val n: String, val tags: Set<String>, val sizes: Array<Int> = arrayOf(1, 2))

fun main() {
    val rows = listOf(Row("a", setOf("x", "y")), Row("b", setOf("x")))
    println(rows.flatMap { it.tags })
    println(rows.flatMap { it.tags }.groupingBy { it }.eachCount())
    println(rows.flatMap { r -> r.sizes.map { r.n + it } })
    println(rows.flatMap { mapOf(it.n to 1).keys })
}
