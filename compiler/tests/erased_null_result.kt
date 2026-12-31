@Suppress("UNCHECKED_CAST")
fun <T> absent(): T = null as T

fun main() {
    val i: Int? = absent<Int>()
    println(i)
    val b: Boolean? = absent<Boolean>()
    println(b)
    println(i ?: 42)
}
