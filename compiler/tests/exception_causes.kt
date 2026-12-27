class AppError(message: String, cause: Throwable? = null) : Exception(message, cause)
class Wrapped(cause: Throwable) : RuntimeException(cause)
class Plain : IllegalStateException()
class Coded(val code: Int, message: String?) : IllegalArgumentException(message)
class Named(why: Throwable) : IllegalStateException("named", why)
fun chain(e: Throwable?): String = if (e == null) "." else "${e::class.simpleName}(${e.message}) <- " + chain(e.cause)
fun fail(e: Throwable): String = try { throw e } catch (x: Exception) { chain(x) }
fun main() {
    val root = IllegalStateException("root")
    println(fail(AppError("app", root))); println(fail(AppError("alone")))
    println(fail(Plain())); println(fail(Coded(4, "coded"))); println(fail(Named(root)))
    println(fail(IllegalArgumentException("bad", root))); println(fail(RuntimeException())); println(fail(Exception("e", AppError("in", root))))
    println(fail(RuntimeException(root)))
    println(fail(Wrapped(root)))
    try { try { "x".toInt() } catch (e: NumberFormatException) { throw IllegalStateException("parse", e) } } catch (e: IllegalStateException) { println(e.cause is NumberFormatException) }
    try { throw Error("err", root) } catch (e: Error) { println(chain(e)) }
}
