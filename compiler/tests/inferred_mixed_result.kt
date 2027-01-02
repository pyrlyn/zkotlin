// A function whose branches have different types, in a program that does not name their common type anywhere else.
fun pick(first: Boolean) = if (first) 1 else "x"

fun main() {
    println(pick(true))
    println(pick(false))
}
