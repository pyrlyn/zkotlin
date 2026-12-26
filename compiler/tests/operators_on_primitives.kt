data class V(val x: Double, val y: Double) { operator fun times(k: Double) = V(x * k, y * k) }
interface Unit2 { val n: Int }
class Meters(override val n: Int) : Unit2
operator fun Double.times(v: V): V = v * this
operator fun Int.plus(u: Unit2): Int = this + u.n
operator fun Int.compareTo(u: Unit2): Int = this.compareTo(u.n)
operator fun Int.minus(v: V): V = V(this - v.x, this - v.y)
operator fun String.times(n: Int): String = repeat(n)
operator fun Char.times(n: Int): String = this.toString().repeat(n)
fun make(): V = V(1.0, 2.0)
fun main() {
    println(2.0 * V(1.5, 2.0)); println(0.5 * make() * 2.0)
    val m = Meters(5); println(3 + m); println(3 + Meters(4) + 1)
    println(3 < m); println(9 <= m); println(1 - make())
    println("ab" * 3); println('c' * 2)
    var t = 1; t += m; println(t)
    println(2.0 * 3 + 1)
    println(listOf(V(1.0, 1.0), make()).map { 3.0 * it })
}
