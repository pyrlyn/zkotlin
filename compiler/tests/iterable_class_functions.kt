class Bag(private val xs: List<String>) : Iterable<String> { override fun iterator() = xs.iterator() }
class Rng(val a: Int, val b: Int) : Iterable<Int> { override fun iterator() = object : Iterator<Int> { var i = a; override fun hasNext() = i <= b; override fun next() = i++ } }
fun main() {
    val b = Bag(listOf("x", "yy", "zzz"))
    for ((i, s) in b.withIndex()) print("$i$s "); println(b.withIndex().map { it.value.length + it.index })
    println(b.forEachIndexed { i, s -> print("$i:$s ") }); println(b.toMutableList().size); println(b.reversed()); println(b.indexOf("yy")); println(b.contains("q")); println("x" in b); println(b.last()); println(b.elementAt(1)); println(b.single { it.length == 2 })
    println(b.zip(Rng(1, 9))); println(Rng(1, 5).sum()); println(Rng(1, 5).average()); println(Rng(1, 5).drop(2)); println(Rng(1, 5).windowed(2).size); println(Rng(1, 5).maxOrNull()); println(Rng(1, 4) + Rng(7, 8)); println(Rng(3, 1).firstOrNull()); println(Rng(1, 6).asSequence().filter { it % 2 == 0 }.toList()); println(Rng(1, 3).toHashSet().size); println(Rng(1, 4).foldIndexed(0) { i, a, x -> a + i * x }); println(Rng(1, 3).onEach { print(it) }.count()); println(Rng(1, 3).associateWith { it * it }); println(Rng(1, 5).minus(3)); println(Rng(1, 4).shuffled().size); println(Rng(1, 4).joinToString("-")); println(Rng(1, 4).filterNot { it == 2 }); println(Rng(1, 4).mapNotNull { if (it > 2) it else null }); println(Rng(1, 4).takeWhile { it < 3 }); println(Rng(1, 4).intersect(listOf(2, 9))); println(Rng(1, 4).distinctBy { it % 2 }); println(Rng(1,4).sortedByDescending { it })
}
