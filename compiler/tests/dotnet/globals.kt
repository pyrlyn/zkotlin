fun mark(n: Int): Int {
    println(n)
    return n * 10
}
var counter = mark(1)
val base = mark(2)
var wide = 9223372036854775807L
var small: Byte = 127
var fraction = 1.5
fun bump() {
    counter += base
    wide += 1L
    small = (small + 1).toByte()
    fraction *= 2.0
}
fun main() {
    println(counter)
    println(base)
    bump()
    println(counter)
    println(wide)
    println(small.toInt())
    println(fraction.toInt())
}
