fun side(n: Int): Int {
    println(n)
    return n
}
fun route(x: Int): Int = when (x) {
    -7 -> 11
    3 -> 22
    10000 -> 33
    else -> 44
}
fun pick(x: Int): Long = if (x > 0) 123456789012L else -987654321012L
fun main() {
    println(pick(1))
    println(pick(-1))
    println(route(-7))
    println(route(3))
    println(route(10000))
    println(route(0))
    if (side(1) > 0 && side(2) > 0) println(77)
    if (side(-1) > 0 && side(99) > 0) println(88) else println(55)
}
