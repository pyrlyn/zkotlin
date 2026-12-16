// A failed set must drop both the temporary array and the value that was never stored.
class Shelf {
    val items: Array<String> get() = Array(1) { "empty" }
}

fun main() {
    val shelf = Shelf()
    try {
        shelf.items[1] = "item" + shelf.items.size
    } catch (e: IndexOutOfBoundsException) {
        println("caught")
    }
}
