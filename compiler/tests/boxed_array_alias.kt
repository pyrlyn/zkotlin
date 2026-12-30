@Suppress("UNCHECKED_CAST")
fun main() {
    val source: Array<Int?> = arrayOfNulls<Int>(2)
    val ints: Array<Int> = source as Array<Int>
    ints[0] = 7
    source[1] = 8
    println(source[0])
    println(ints[1] + 1)
    var total = 0
    for (n in ints) total += n
    println(total)
}
