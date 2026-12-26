sealed interface Outcome<out T> {
    fun get(): T
    fun orNull(): T?
    data class Ok<T>(val v: T) : Outcome<T> { override fun get() = v; override fun orNull(): T? = v }
    data class Bad(val why: String) : Outcome<Nothing> { override fun get(): Nothing = throw IllegalStateException(why); override fun orNull(): Nothing? = null }
}
sealed class Opt<out T> { abstract fun value(): T; fun describe(): String = if (this is Some) "some ${value()}" else "none"
    class Some<T>(val x: T) : Opt<T>() { override fun value(): T = x }
    object None : Opt<Nothing>() { override fun value(): Nothing = throw NoSuchElementException("none") }
}
fun num(s: String): Outcome<Int> = s.toIntOrNull()?.let { Outcome.Ok(it) } ?: Outcome.Bad("not a number: $s")
fun dbl(s: String): Outcome<Double> = if (s == "") Outcome.Bad("empty") else Outcome.Ok(1.5)
fun str(b: Boolean): Outcome<String> = if (b) Outcome.Ok("s" + b) else Outcome.Bad("no string")
fun opt(n: Int): Opt<Long> = if (n > 0) Opt.Some(n.toLong()) else Opt.None
inline fun <T, R> Outcome<T>.map(f: (T) -> R): Outcome<R> = when (this) { is Outcome.Ok -> Outcome.Ok(f(v)); is Outcome.Bad -> this }
fun <T> Outcome<T>.or(d: T): T = if (this is Outcome.Ok) v else d
fun main() {
    println(num("4").get()); println(num("x").orNull()); println(num("x").or(7)); println(num("5").map { it * 2 }.get())
    println(num("y").map { "v$it" }); println(dbl("a").get()); println(str(true).get().length)
    try { println(num("q").get()) } catch (e: IllegalStateException) { println(e.message) }
    try { println(dbl("").get()) } catch (e: IllegalStateException) { println(e.message) }
    try { println(str(false).get()) } catch (e: IllegalStateException) { println(e.message) }
    println(opt(3).describe()); println(opt(0).describe()); println(opt(4).value() + 1)
    try { println(opt(0).value()) } catch (e: NoSuchElementException) { println(e.message) }
}
