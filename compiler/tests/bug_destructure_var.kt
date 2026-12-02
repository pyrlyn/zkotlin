// `[var a]` in a for header and a lambda parameter used to bind a val, so `a = ...` was rejected.
class Box(val n: Int) {
    operator fun component1() = n
}

fun main() {
    for ([var a] in listOf(Box(1))) { a = 2; println(a) }
    listOf(Box(3)).forEach { [var b] -> b = 4; println(b) }
    val [var c] = Box(5)
    c = 6
    println(c)
}
