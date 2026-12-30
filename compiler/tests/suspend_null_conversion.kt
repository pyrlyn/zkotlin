class Worker {
    fun run() {}
}

fun missing(block: (suspend () -> Unit)?): Boolean = block == null
fun check(w: Worker?): Boolean = missing(if (w == null) null else w::run)

fun main() {
    println(check(null))
    println(check(Worker()))
}
