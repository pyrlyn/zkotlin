// `C::equals` without an expected function type, and `is Unit` on a value of the type `Unit`.
class Plain
data class Point(val x: Int)
data class Holder(val value: Unit)

fun main() {
    println((Plain::equals).let { it(Plain(), Plain()) })
    println((Point::equals).let { it(Point(1), Point(1)) })
    println((Point::equals).let { it(Point(1), "text") })
    println(Holder(Unit).component1() is Unit)
}
