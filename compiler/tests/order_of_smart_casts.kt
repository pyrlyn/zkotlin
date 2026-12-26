// A nullable `var` known not to be null here compares like its value.
fun largest(xs: List<Int>): Int? { var best: Int? = null; for (x in xs) if (best == null || x > best) best = x; return best }
fun smallest(xs: List<Double>): Double? { var best: Double? = null; for (x in xs) if (best == null || best > x) best = x; return best }
fun lastLetter(s: String): Char? { var best: Char? = null; for (c in s) if (best == null || c > best) best = c; return best }
fun firstLetter(s: String): Char? { var best: Char? = null; for (c in s) if (best == null || best >= c) best = c; return best }
fun longest(xs: List<Long>): Long { var best: Long? = null; for (x in xs) if (best == null || best <= x) best = x; return best ?: -1 }

fun main() {
    println(largest(listOf(1, 5, 2)))
    println(largest(emptyList()))
    println(smallest(listOf(1.0, 0.5, 3.0)))
    println(lastLetter("kotlin"))
    println(firstLetter("kotlin"))
    println(longest(listOf(3L, 8L, 8L, 1L)))
    var c: Char? = 'b'
    if (c != null && c > 'A' && 'z' > c) c = null
    println(c)
}
