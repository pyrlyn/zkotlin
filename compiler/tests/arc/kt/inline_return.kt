// Returning the weak handle must not keep the temporary list's element alive.
class Entry(val id: Int)

fun select(): WeakReference<Entry> {
    listOf(Entry(1)).forEach { item ->
        repeat(1) { return WeakReference(item) }
    }
    return WeakReference(Entry(0))
}

fun main() {
    println(select().get() == null)
}
