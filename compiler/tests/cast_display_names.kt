class Target

fun probe() {
    class Inner
    try {
        Inner() as Target
    } catch (e: ClassCastException) {
        println(e.message)
    }
    try {
        object {} as String
    } catch (e: ClassCastException) {
        println(e.message)
    }
}

fun main() = probe()
