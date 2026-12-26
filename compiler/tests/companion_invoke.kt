class P private constructor(val s: String) { companion object { operator fun invoke(n: Int): P? = if (n > 0) P("n$n") else null }; override fun toString() = s }
class Q(val n: Int) { companion object { operator fun invoke(s: String) = Q(s.length); operator fun invoke(a: Int, b: Int) = Q(a * b) }; override fun toString() = "Q$n" }
interface Shape { val area: Double; companion object { operator fun invoke(r: Double): Shape = object : Shape { override val area = r * 2 } } }
fun main() { println(P(3)); println(P(-1)); println(Q(1)); println(Q("abc")); println(Q(2, 3)); println(Shape(2.0).area) }
