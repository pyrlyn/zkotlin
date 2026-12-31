fun main() {
    val xs = mutableListOf("A", "B", "C")
    try {
        for (x in xs) {
            println(x)
            xs.remove(x)
        }
    } catch (e: ConcurrentModificationException) {
        println("changed")
    }
    for (x in xs) {
        xs[1] = "D"
        println(x)
    }
}
