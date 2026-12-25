data class P(val name: String, val age: Int)
fun main() {
    val xs = listOf(5, 3, 8, 1); val ps = listOf(P("Ann", 30), P("Bob", 25), P("Cid", 30)); val none = listOf<Int>()
    println(xs.joinToString()); println(xs.joinToString("-", "<", ">")); println(xs.joinToString { "n" + it }); println(ps.joinToString("; ") { it.name }); println(xs.joinToString(limit = 2)); println(xs.joinToString(separator = "|", transform = { (it * 2).toString() }))
    println("${xs.any()} ${none.any()} ${xs.any { it > 7 }} ${xs.all { it > 0 }} ${none.none()} ${xs.none { it == 3 }}")
    println("${xs.first { it > 5 }} ${xs.last { it > 2 }} ${xs.firstOrNull { it > 9 }} ${xs.lastOrNull { it < 9 }} ${xs.find { it == 3 }} ${xs.findLast { it > 9 }} ${none.firstOrNull()} ${xs.first()} ${xs.last()}")
    println("${xs.getOrNull(9)} ${xs.getOrNull(0)} ${xs.getOrElse(7) { it * 10 }} ${listOf(4).single()} ${xs.singleOrNull()}")
    println(xs.fold(0) { a, b -> a + b }); println(xs.fold("") { a, b -> a + b }); println(xs.reduce { a, b -> a * b })
    println(xs.mapIndexed { i, x -> i * x }); println(xs.filterIndexed { i, _ -> i % 2 == 0 }); println(xs.filterNot { it > 4 }); println(xs.flatMap { listOf(it, it + 1) }); println(listOf(listOf(1), listOf(2, 3)).flatten())
    println("${xs.take(2)} ${xs.drop(2)} ${xs.takeLast(1)} ${xs.dropLast(3)} ${xs.take(9)} ${xs.takeWhile { it != 8 }} ${xs.dropWhile { it != 8 }} ${xs.subList(1, 3)}")
    println("${xs.chunked(3)} ${xs.windowed(2)} ${xs.windowed(3, 2, true)}"); println(xs.partition { it > 4 }); println(listOf(1, 2, 1, 3, 2).distinct()); println(ps.distinctBy { it.age })
    println(ps.groupBy { it.age }); println(ps.groupBy { it.name }["Bob"]); println(ps.associateBy { it.name }); println(xs.associateWith { it * it }); println(xs.associate { it to "v" + it }); println(listOf(1 to "a", 2 to "b").toMap())
    println("${xs.maxOrNull()} ${none.maxOrNull()} ${xs.min()} ${xs.max()} ${ps.maxBy { it.age }.name} ${ps.minBy { it.age }} ${ps.maxByOrNull { it.name }?.name} ${ps.maxOf { it.age }} ${ps.minOf { it.name }} ${xs.average()}")
    try { none.first { it > 0 } } catch (e: NoSuchElementException) { println(e.message) }
    try { none.reduce { a, b -> a + b } } catch (e: UnsupportedOperationException) { println(e.message) }
    val even = { x: Int -> x % 2 == 0 }; println(xs.any(even)); println(xs.first(even)); println(xs.onEach { print(it) }.size)
}
