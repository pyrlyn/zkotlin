// Infix functions named like the built-in ones, and implicit calls of members named like built-in functions.
fun interface Rule { fun check(s: String): Boolean }
infix fun Rule.and(o: Rule) = Rule { check(it) && o.check(it) }
fun rules() { val long = Rule { it.length > 3 }; val a = Rule { it.startsWith("a") }; val r = long and a; println(r.check("abcd")); println(r.check("bcde")) }
class P(val v: Int)
infix fun P.or(o: P) = P(v + o.v)
infix fun P.shl(n: Int) = P(v shl n)
operator fun P.not() = P(-v)
fun main() { println((P(1) or P(2)).v); println((P(1) shl 3).v); println((!P(4)).v); println((P(1) or !P(2)).v); println(true and !false); println(6 and 3 or 8); more(); rules() }
class Day(val n: Int) : Comparable<Day> { override fun compareTo(other: Day) = n - other.n }
infix fun Day.until(o: Day): List<Int> = (n until o.n).toList()
infix fun String.xor(o: String) = this + "^" + o
infix fun Set<Int>.and(o: Set<Int>) = this intersect o
fun more() { println(Day(1) until Day(4)); for (i in 1 until 3) print(i); println(); println((1 until 4).sum()); println("a" xor "b"); println(5 xor 1); println(setOf(1, 2) and setOf(2, 3)); var x = 1; x = x shl 4 or 1; println(x); println(true xor false); println(1L shl 40 and -1L); val f = (x > 3) and (x < 100); println(f)
    println(intArrayOf(1) contentEquals intArrayOf(1)) }
