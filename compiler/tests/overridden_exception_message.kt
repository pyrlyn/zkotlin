class AppError(override val message: String, override val cause: Throwable? = null) : Exception(message, cause) { override fun toString() = "AppError($message)" }
sealed class Api(open val code: Int) : Exception() { class Gone(val id: String) : Api(410) { override val message get() = "gone $id" }; object Down : Api(503) { override val message = "down"; private fun readResolve(): Any = Down } }
open class Base(message: String) : Exception(message)
class Wrapped(val inner: Exception) : Base("w: " + inner.message) { override val cause: Throwable get() = inner }
fun main() {
    for (e in listOf(AppError("a", IllegalStateException("c")), Api.Gone("7"), Api.Down, Base("b"), Wrapped(Base("in")))) {
        try { throw e } catch (x: Exception) { println(x.message); println(x.cause?.message); println(x is Api && x.code > 500) }
    }
    println(AppError("q")); println(runCatching { error("plain") }.exceptionOrNull()?.message)
}
