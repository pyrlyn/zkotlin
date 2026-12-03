fun mask(x: Int, y: Int): Int {
    var n = 0
    if (x < y) n += 1
    if (x <= y) n += 2
    if (x > y) n += 4
    if (x >= y) n += 8
    if (x == y) n += 16
    if (x != y) n += 32
    return n
}
fun maskLong(x: Long, y: Long): Int {
    var n = 0
    if (x < y) n += 1
    if (x <= y) n += 2
    if (x > y) n += 4
    if (x >= y) n += 8
    if (x == y) n += 16
    if (x != y) n += 32
    return n
}
fun fib(n: Int): Int {
    if (n <= 1) return n
    return fib(n - 1) + fib(n - 2)
}
fun main() {
    val lo = -2147483647 - 1
    val hi = 2147483647
    println(mask(lo, hi))
    println(mask(hi, lo))
    println(mask(lo, lo))
    val loLong = -9223372036854775807L - 1L
    val hiLong = 9223372036854775807L
    println(maskLong(loLong, hiLong))
    println(maskLong(hiLong, loLong))
    println(maskLong(loLong, loLong))
    println(fib(10))
}
