object First {
    val early = readLater()
    val viaSecond = Second.value
    val later = 42
}

fun readLater(): Int = First.later

object Second {
    val value = First.later + 5
}

fun main() {
    println(First.early)
    println(First.viaSecond)
    println(readLater())
}
