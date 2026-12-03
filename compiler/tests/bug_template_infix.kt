infix fun Int.plusTwice(other: Int): Int = this + other * 2

fun main() {
    println(3 plusTwice 4)
    println("${3 plusTwice 4}")
    println("""${3 plusTwice 4}""")
    println("${"nested ${3 plusTwice 4}"}")
}
