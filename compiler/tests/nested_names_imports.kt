import ApiResult.*
import Event.Error as EventError
sealed class ApiResult<out T> { data class Success<T>(val value: T) : ApiResult<T>(); data class Error(val code: Int) : ApiResult<Nothing>() }
sealed class Event { abstract val id: Int; data class Click(override val id: Int) : Event(); data class Error(override val id: Int, val why: String = "?") : Event() { override fun toString(): String = "Event.Error($id, $why, ${Error::class.simpleName})" }
    companion object { fun bad(id: Int): Event = Error(id, "bad") } }
class AppError { class Exception(message: String) : RuntimeException(message) { class Info(val n: Int) }
   fun go(): Int = try { throw Exception("app") } catch (e: Exception) { println(e.message); 7 } }
fun call(n: Int): ApiResult<Int> = if (n > 0) Success(n) else Error(404)
fun main() {
    for (n in listOf(1, 0)) when (val r = call(n)) { is Success -> println("ok ${r.value}"); is Error -> println("code ${r.code} $r") }
    println(Event.bad(3)); println(EventError(4)); println(AppError().go()); println(AppError.Exception.Info(6).n)
    try { throw IllegalArgumentException("std") } catch (e: Exception) { println(e.message) }
    try { throw AppError.Exception("mine") } catch (e: AppError.Exception) { println(e.message) }
}
