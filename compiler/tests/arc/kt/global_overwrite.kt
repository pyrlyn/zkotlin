// The enum stores a reference before the top-level initializer replaces it.
class Record(val id: Int)
var current = Record(0)

enum class Setup {
    START;
    val previous: WeakReference<Record>
    init {
        current = Record(1)
        previous = WeakReference(current)
    }
}

fun main() {
    println(current.id)
    println(Setup.START.previous.get() == null)
}
