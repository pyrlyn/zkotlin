// `when (val x = ...)`: the variable is seen in the `when` only, also in the lambdas of its branches.
sealed class S; class A(val x: Int) : S(); class B(val s: String) : S()
fun next(i: Int): Any? = if (i == 0) null else if (i % 2 == 0) i else "s$i"
fun f(i: Int): String = when (val r = next(i)) { null -> "none"; is Int -> "int " + (r + 1); is String -> "str " + r.length; else -> "?" }
fun g(s: S) = when (val q = s) { is A -> q.x; is B -> q.s.length }
enum class E { P, Q }
fun main() {
    for (i in 0..3) println(f(i))
    println(g(A(4)) + g(B("abc")))
    val r = 10
    when (val r: Long = r * 2L) { 20L -> println("twenty $r"); in 30L..40L -> println("range") }
    println(r)
    var n = 0
    while (true) { when (val k = n++) { 0, 1 -> continue; 3 -> break; else -> println("k$k") } }
    val fs = ArrayList<() -> Int>()
    for (i in 1..3) when (val d = i * i) { 4 -> fs.add { -d }; else -> fs.add { d } }
    println(fs.map { it() })
    val e = when (val x = E.entries.last()) { E.P -> "p"; E.Q -> x.name.lowercase() }
    println(e)
    fun early(i: Int): Int { when (val z = i + 1) { 2 -> return z * 10; else -> if (z > 3) return z }; return 0 }
    println("${early(1)} ${early(5)} ${early(0)}")
    println(when (val c = "x" + r) { "x10" -> { val t = c + c; t }; else -> "no" })
}
