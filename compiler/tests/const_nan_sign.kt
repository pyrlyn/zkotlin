const val zero = 0.0
const val zeroSingle = 0.0f
const val positive = zero / 0.0
const val negative = -(zero / 0.0)
const val single = -(zeroSingle / 0.0f)

fun main() {
    println(negative.toRawBits() == positive.toRawBits())
    println(single.toRawBits() == Float.NaN.toRawBits())
    println((-0.0).toRawBits() == 0.0.toRawBits())
}
