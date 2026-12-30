fun stop(block: () -> String): Nothing = error(block())
fun abort(): Nothing = error("abort")

fun main() {
    val first = ::stop
    val second = ::abort
    println(first is (Nothing) -> Nothing)
    println(second is () -> Nothing)
}
