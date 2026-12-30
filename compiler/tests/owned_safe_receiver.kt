fun shifted(x: Int?): Int? = x?.plus(1)

fun main() {
    val n: Int? = 20
    println(shifted(n)?.times(2))
    println(shifted(null)?.times(2))
    println(n?.toByte()?.hashCode())
    println(n)
}
