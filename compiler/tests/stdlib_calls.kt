// Library functions with several forms, and library functions called on an implicit receiver.
import kotlin.math.*

fun List<Int>.odd() = filterIndexed { i, _ -> i % 2 == 1 }

fun close(a: Double, b: Double) = abs(a - b) <= 1e-15 * max(1.0, abs(b))

fun main() {
    println("${hypot(3.0, 4.0)} ${hypot(3f, 4f)} ${close(hypot(3e200, 4e200) / 1e200, 5.0)} ${hypot(Double.NaN, Double.NEGATIVE_INFINITY)}")
    println("${cbrt(27.0)} ${cbrt(-8f)} ${cbrt(0.001)} ${cbrt(1e300)} ${cbrt(0.0)}")
    println("${close(expm1(1e-10), 1.00000000005e-10)} ${expm1(-800.0)} ${expm1(0.0)} ${close(ln1p(1e-10), 9.9999999995e-11)} ${ln1p(-1.0)}")
    println("${asinh(0.0)} ${asinh(-1.0) == -asinh(1.0)} ${close(sinh(asinh(2.0)), 2.0)} ${acosh(1.0)} ${acosh(0.5)} ${close(tanh(atanh(0.5)), 0.5)} ${atanh(1.0)}")
    println("${1.0.nextUp()} ${1.0.nextDown()} ${0.0.nextUp()} ${1.0.ulp} ${Double.MAX_VALUE.ulp} ${(-2.5).withSign(1)} ${2.5.withSign(-0.0)}")
    println("xx1xx".trim('x') + " " + "xx1xx".trimStart('x') + " " + "xyx1yx".trimEnd('x', 'y'))
    println("12ab34".trim { it.isDigit() } + " " + "12ab34".trimStart { it.isDigit() } + " " + "12ab34".trimEnd { it == '4' } + " [" + "  ".trim(' ') + "]")
    println("${(1..10).step(3).toList()} ${5.downTo(1).toList()} ${1.until(4).toList()} ${9L.downTo(1L).step(4L).toList()}")
    val (numbers, names) = listOf(1 to "a", 2 to "b").unzip()
    println("$numbers $names ${numbers.elementAtOrElse(7) { it * 2 }}")
    println(mutableListOf(1, 2, 3).apply { removeAll { it > 1 }; add(0, 9) })
    println(with(listOf(3, 1, 2)) { sortedBy { it } })
    println(listOf(5, 6, 7, 8).odd())
}
