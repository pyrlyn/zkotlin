fun main() {
    val a: Long = -9223372036854775808L
    val b = -9223372036854775808
    println(a)
    println(b)
    println(a == Long.MIN_VALUE)
    println(b == Long.MIN_VALUE)
    println(a + 1L)
}
