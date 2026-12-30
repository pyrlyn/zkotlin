const val positive = 0.0 / 0.0
const val negative = -(0.0 / 0.0)
const val single = -(0.0f / 0.0f)

fun main() {
    println(negative.toRawBits() == positive.toRawBits())
    println(single.toRawBits() == Float.NaN.toRawBits())
    println((-0.0).toRawBits() == 0.0.toRawBits())
}
