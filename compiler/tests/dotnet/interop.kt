external fun System_Math_Abs(n: Int): Int
external fun System_Math_AbsLong(n: Long): Long

fun answer(): Int = System_Math_Abs(-42)
fun answer(x: Int): Int = x + 1
fun unused(): Int = 5

fun main() {
    println(answer())
    println(answer(6))
    println(System_Math_AbsLong(-8))
    unused()
}
