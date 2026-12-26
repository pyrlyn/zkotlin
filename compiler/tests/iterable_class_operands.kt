class Rng(val a: Int, val b: Int) : Iterable<Int> { override fun iterator() = (a..b).iterator() }
fun main() {
    println(setOf(3, 1, 2).sortedWith(compareByDescending { it })); println((1..4).sortedWith(compareBy { -it })); println(setOf(1, 2).withIndex().map { it.index + it.value }); println(ArrayDeque(listOf(1, 2)).sortedWith(reverseOrder()))
    val r = Rng(1, 3); println(listOf(9) + r); println(listOf(1, 9) - r); val m = mutableListOf(0); m.addAll(r); m += r; println(m); m.removeAll(r); println(m); println(listOf("a", "b") zip r); println(r zip r); println(setOf(1, 5) + r); println(setOf(1, 5) - r); println(setOf(1, 5).union(r)); println(listOf(listOf(1), listOf(2)).size)
    val s = mutableSetOf(1); s.addAll(r); println(s); println(r.toCollection(mutableListOf(7))); println(r.runningFold(0) { a, b -> a + b }); println(r.maxWith(naturalOrder())); println(r.minBy { -it }); println(r.reduce { a, b -> a * b })
    val it: Iterable<Int> = r; println(it.withIndex().toList()); println(it.sortedWith(compareByDescending { x -> x })); println(it.sum()); println(it + 5); val l: Iterable<Int> = listOf(4, 5); println(l.sortedWith(reverseOrder())); println(l.zip(it)); println(it.chunked(2)); println(it.groupBy { x -> x % 2 }); println(it.partition { x -> x > 1 })
}
