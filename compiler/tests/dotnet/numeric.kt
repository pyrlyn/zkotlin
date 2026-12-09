fun intShift(n: Int) {
    println(1 shl n)
    println(-16 shr n)
    println(-16 ushr n)
}
fun longShift(n: Int) {
    println(1L shl n)
    println(-16L shr n)
    println(-16L ushr n)
}
fun divide(a: Int, b: Int) {
    println(a / b)
    println(a % b)
}
fun divideLong(a: Long, b: Long) {
    println(a / b)
    println(a % b)
}
fun unsigned(a: UInt, b: UInt) {
    println((a / b).toLong())
    println((a % b).toLong())
    println(if (a > b) 1 else 0)
}
fun floatTest(a: Float, b: Float) {
    println((a + b).toInt())
    println((a * b).toLong())
    println((a / b).toInt())
    println((a % b).toInt())
    println(if (a == b) 1 else 0)
    println(if (a < b) 1 else 0)
    println(if (a >= b) 1 else 0)
}
fun main() {
    println(255.toByte().toInt())
    println(40000.toShort().toInt())
    println((-1).toUByte().toInt())
    intShift(-1); intShift(0); intShift(32); intShift(33)
    longShift(-1); longShift(0); longShift(64); longShift(65)
    divide(Int.MIN_VALUE, -1); divide(-17, 5)
    divideLong(Long.MIN_VALUE, -1L); divideLong(-17L, 5L)
    unsigned(0xFFFFFFFFu, 3u)
    floatTest(5.5f, 2f)
    floatTest(Float.NaN, 1f)
    println(Double.NaN.toInt())
    println(Double.POSITIVE_INFINITY.toLong())
    println(Double.NEGATIVE_INFINITY.toLong())
    println((-1e20).toInt())
    println((3.9).toInt())
    println(if (1.0 / -0.0 == Double.NEGATIVE_INFINITY) 1 else 0)
    println(if (0xFFFFFFFFu.toDouble() == 4294967295.0) 1 else 0)
}
