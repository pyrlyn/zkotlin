fun main() {
    val s = setOf(3, 1, 2)
    println(s.any { it > 2 }); println(s.joinToString("-")); println(s.map { it * 2 }); println(s.sorted()); println(s.filter { it > 1 }); println(s.maxOrNull()); println(s.sum())
    println((1..4).map { it * it }); println((1..4).filter { it % 2 == 0 }); println((1..4).joinToString("") { "<$it>" }); println((1..4).fold(1) { a, b -> a * b }); println((1..4).sum()); println((1..10).chunked(4))
    println(('a'..'e').joinToString("")); println((4 downTo 1).toList()); println((1..9 step 3).map { it })
    val a = intArrayOf(4, 2, 6); println(a.joinToString()); println(a.map { it + 1 }); println(a.max()); println(a.sum()); println(a.sorted()); println(a.any { it == 2 }); println(doubleArrayOf(1.5, 2.5).average())
    val t = "hello world"
    println(t.filter { it != 'l' }); println(t.count { it == 'o' }); println(t.map { it + 1 }); println(t.toList().size); println(t.take(3) + "|" + t.drop(8) + "|" + t.takeLast(2) + "|" + t.dropLast(9)); println(t.takeWhile { it != ' ' } + t.dropWhile { it != ' ' }); println(t.reversed()); println(t.chunked(4)); println(t.any { it == 'w' }); println(t.groupBy { it }['l']); println(t.first()); println(t.indexOfFirst { it == 'w' })
    val m = mapOf("a" to 1, "b" to 2, "c" to 3)
    println(m.map { it.key + it.value }); println(m.map { (k, v) -> k + (v + 1) }); println(m.filter { it.value > 1 }); println(m.filterKeys { it != "b" }); println(m.filterValues { it < 3 }); println(m.mapValues { it.value * 10 }); println(m.mapKeys { it.key + "!" })
    println(m.any { it.value == 3 }); println(m.all { (_, v) -> v > 0 }); println(m.count { it.value > 1 }); println(m.toList()); println(m.entries.first().value); println(m.entries.map { it.key }); println(m.maxByOrNull { it.value }?.key); println(m.entries.sortedByDescending { it.value }.joinToString { it.key }); println(m.entries)
    for (e in m.entries) print(e.key + e.value + " "); for ((k, v) in m.entries) print("$k$v "); println()
    println(listOf(1, 2, 3).mapNotNull { if (it > 1) "n$it" else null })
    println(listOf("b", "a").sortedBy { it }); println(listOf(1, 5, 3).sortedByDescending { it }); println(m.keys.joinToString("")); println(m.values.sum())
}
