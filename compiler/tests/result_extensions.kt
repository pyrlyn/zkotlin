// The program's own extensions called like functions of Result: they win, as in Kotlin, where those are extensions too.
fun <T, R> T.map(f: (T) -> R): R = f(this)
fun <T> Result<T>.getOrElse(x: T): T = getOrNull() ?: x
fun main() {
    println(Result.success("OK").map { it.getOrNull() })
    println(runCatching { "a" }.getOrElse("b"))
    println(runCatching { if (1 > 0) throw IllegalStateException("x"); "a" }.getOrElse("b"))
    println(runCatching { 1 }.onSuccess { println(it) }.isSuccess)
}
