fun twice(n: Int): Int { return n * 2 }
fun main() {
    var x = 0
    var i = 0
    while (i < 5) {
        x += twice(i)
        i++
    }
    if (x == 20) println("OK") else println("NO")
    println(x)
    println(-2147483647 - 2)
    println(9223372036854775807L + 1L)
}
