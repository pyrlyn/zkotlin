// kotlin.math, maxOf and minOf of floating-point numbers, floor division and the bits of integers.
import kotlin.math.*


fun t0() {
    println(max(1, 2))
    println(min(1.5, 0.5))
    println(max(1, 2L))
    println(max(Double.NaN, 1.0))
    println(maxOf(1.0, Double.NaN))
    println(min(-0.0, 0.0))
    println(maxOf(1.0f, 2.0f))
    println(maxOf("a", "b"))
    println(maxOf(1, 5, 3))
    println(kotlin.math.max(3, 4))
    println(kotlin.math.PI)
}

fun t1() {
    println(PI)
    println(E)
    fun p(x: Double) { println((x * 1e9).roundToLong()) }
    p(sin(1.0))
    p(cos(1.0))
    p(tan(1.0))
    p(asin(0.5))
    p(acos(0.5))
    p(atan(0.5))
    p(atan2(1.0, 2.0))
    p(sinh(1.0))
    p(cosh(1.0))
    p(tanh(1.0))
    p(exp(1.0))
    p(ln(10.0))
    p(2.0.pow(0.5))
}

fun t2() {
    println(floor(-1.5))
    println(ceil(1.2))
    println(round(2.5))
    println(round(3.5))
    println(round(-0.4))
    println(truncate(-1.7))
    println(log2(8.0))
    println(log10(1000.0))
    println(log(8.0, 2.0))
    println(log(8.0, 1.0))
    println(ln(-1.0))
}

fun t3() {
    println(2.0.pow(10))
    println(2.0f.pow(3))
    println(sqrt(2.0))
    println(sqrt(2.0f))
    println((sin(1.0f) * 1000).roundToInt())
    println(floor(1.5f))
    println(10.0.pow(2))
}

fun t4() {
    println(2.5.roundToInt())
    println((-2.5).roundToInt())
    println(0.49999999999999994.roundToInt())
    println(1e20.roundToInt())
    println(1e10.roundToLong())
    println(2.4f.roundToInt())
    try { Double.NaN.roundToInt() } catch (e: IllegalArgumentException) { println(e.message) }
}

fun t5() {
    println((-5).absoluteValue)
    println((-5.5).absoluteValue)
    println((-3L).sign)
    println((-2.5).sign)
    println(sign(-2.0))
    println(0.sign)
    println(5.sign)
    println((-7L).absoluteValue)
    println(abs(-3))
    println(abs(-3L))
}

fun t6() {
    println((-7).mod(3))
    println(7.mod(-3))
    println((-7).floorDiv(2))
    println(7.floorDiv(2))
    println((-8L).floorDiv(2L))
    println((-7.5).mod(2.0))
    println((-6).mod(3))
    println((-7L).mod(4L))
    println(Int.MIN_VALUE.floorDiv(3))
}

fun t7() {
    println(10.countOneBits())
    println(8.countLeadingZeroBits())
    println(0.countLeadingZeroBits())
    println(8.countTrailingZeroBits())
    println(0.countTrailingZeroBits())
    println(5.takeHighestOneBit())
    println(12.takeLowestOneBit())
    println(1.rotateLeft(33))
    println(1.rotateRight(1))
    println((-1).countOneBits())
    println((-1L).countOneBits())
    println(1L.rotateLeft(65))
    println((1L shl 40).countTrailingZeroBits())
    println(1L.countLeadingZeroBits())
    println((-1).takeHighestOneBit())
    println(Int.SIZE_BITS)
    println(Long.SIZE_BYTES)
}

fun t8() {
    fun dist(x: Double, y: Double): Double { return sqrt(x * x + y * y) }
    println(dist(3.0, 4.0))
    val m = listOf(1.5, 2.5).maxOf { it }
    println(m)
    println(listOf(3, 4).map { it.toDouble().pow(2) }.sum())
    println((1..3).map { sin(it * PI / 2) }.map { it.roundToInt() })
}

fun main() {
    t0()
    t1()
    t2()
    t3()
    t4()
    t5()
    t6()
    t7()
    t8()
}
