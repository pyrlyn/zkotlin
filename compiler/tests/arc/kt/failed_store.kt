// Neither the temporary array nor the value should keep an item alive after a failed store.
class Item(val id: Int)

fun main() {
    val original = Item(1)
    val replacement = Item(2)
    val before = WeakReference(original)
    val after = WeakReference(replacement)
    try {
        arrayOf(original)[1] = replacement
    } catch (e: IndexOutOfBoundsException) {
        println("caught")
    }
    println(before.get() == null)
    println(after.get() == null)
}
