fun stopMap(): Int {
    listOf(1, 2).map { n ->
        if (n == 2) return n
        "item" + n
    }
    return 0
}
fun main() {
    println(stopMap())
    try {
        listOf(1, 2).filter { n ->
            if (n == 2) throw IllegalStateException("stop")
            true
        }
    } catch (e: IllegalStateException) {
        println("caught")
    }
}
