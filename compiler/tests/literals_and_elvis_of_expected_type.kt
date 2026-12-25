// Integer literals in the branches of an expression take its expected type; the sides of `?:` meet in it.
interface Animal { val name: String }
class Cat : Animal { override val name = "cat" }
class Dog : Animal { override val name = "dog" }

fun five() = 5L
fun long(c: Boolean): Long = if (c) 1 else five()
fun negative(c: Boolean): Long { return if (c) -1 else five() }
fun chosen(n: Int): Long = when (n) { 0 -> 10; 1 -> five(); else -> if (n > 5) 20 else -five() }
fun parsed(s: String): Long = try { s.toLong() } catch (e: NumberFormatException) { -7 }
fun maybe(n: Int): Long? = if (n == 0) null else if (n == 1) 1 else five()
fun byte(c: Boolean, b: Byte): Byte = if (c) 3 else b
fun paths(r: Int, c: Int, memo: HashMap<Pair<Int, Int>, Long>): Long =
    if (r == 0 || c == 0) 1 else memo.getOrPut(r to c) { paths(r - 1, c, memo) + paths(r, c - 1, memo) }
fun take(x: Long) = println("long $x")
fun orFive(n: Int?): Long = n?.toLong() ?: 5

fun animal(c: Cat?): Animal = c ?: Dog()
fun any(s: String?): Any = s ?: 5
fun list(l: List<Int>?): Any = l ?: "no list"

fun main() {
    println(listOf(long(true), long(false), negative(true), negative(false)))
    println(listOf(0, 1, 2, 9).map { chosen(it) })
    println("${parsed("12")} ${parsed("x")}")
    println("${maybe(0)} ${maybe(1)} ${maybe(2)}")
    println("${byte(true, 9)} ${byte(false, 9)}")
    println(paths(16, 16, HashMap()))
    take(if (long(true) == 1L) 8 else five())
    val x: Long = if (long(false) == 1L) 8 else five()
    var y = 0L
    y = if (x > 1) 3 else x
    println("$x $y ${orFive(null)} ${orFive(6)}")
    println("${animal(null).name} ${animal(Cat()).name}")
    println("${any(null)} ${any("s")} ${list(null)} ${list(listOf(1))}")
}
