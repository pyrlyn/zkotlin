// Extensions of sets and maps with a given element type.
fun Set<Int>.both(o: Set<Int>) = this intersect o
fun Set<String>.kind() = "strings"
fun <T> Set<T>.first2() = this.take(2)
fun MutableSet<Int>.put(vararg xs: Int) { for (x in xs) add(x) }
fun Map<String, Int>.total() = values.sum()
fun main() { println(setOf(1, 2).both(setOf(2, 3))); println(setOf("a").kind()); println(setOf(1, 2, 3).first2()); println(mapOf("a" to 1).total()); val s = mutableSetOf(5); s.put(6, 7); println(s) }
