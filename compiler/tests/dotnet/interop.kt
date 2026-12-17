external fun System_Math_Abs(n: Int): Int
external fun System_Math_AbsLong(n: Long): Long

fun answer(): Int = System_Math_Abs(-42)
fun answer(x: Int): Int = x + 1
private fun answer(x: Long): Int = x.toInt()
internal fun helper(): Int = answer(5L)
fun unused(): Int = helper()

var seed = 40
fun next(): Int { seed += 1; return seed }

fun main() {
    println(answer())
    println(answer(6))
    println(System_Math_AbsLong(-8))
    unused()
    next()
}
