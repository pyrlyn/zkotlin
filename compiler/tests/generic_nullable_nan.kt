fun <T> same(a: T, b: T): Boolean = a == b

fun main() {
    println(same<Double?>(Double.NaN, Double.NaN))
    println(same<Float?>(0f, -0f))
    println(same<Double?>(null, null))
    println(same<Double?>(null, Double.NaN))
    val n: Double? = Double.NaN
    val m = n
    println(n == m)
}
