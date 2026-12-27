// `Failure : Outcome<Nothing>` beside extensions that take or give a `T`, and types named through their outer class.
sealed class Outcome<out T> {
    data class Success<T>(val value: T) : Outcome<T>()
    data class Failure(val reason: String) : Outcome<Nothing>()
}

fun <T, R> Outcome<T>.then(f: (T) -> Outcome<R>): Outcome<R> = when (this) { is Outcome.Success -> f(value); is Outcome.Failure -> this }
fun <T, R> Outcome<T>.map(f: (T) -> R): Outcome<R> = then { Outcome.Success(f(it)) }
fun <T> Outcome<T>.orElse(other: T): T = if (this is Outcome.Success) value else other
fun <T> Outcome<T>.count(f: (T) -> Int): Int = if (this is Outcome.Success) f(this.value) else 0
fun <T> Outcome<T>.same(other: Outcome<T>) = this == other

fun parse(s: String): Outcome<Int> = s.toIntOrNull()?.let { Outcome.Success(it) } ?: Outcome.Failure("not a number: $s")
fun half(n: Int): Outcome<Int> = if (n % 2 == 0) Outcome.Success(n / 2) else Outcome.Failure("odd $n")
fun show(s: Outcome.Success<Int>, f: Outcome.Failure): String = "${s.value} ${f.reason}"

open class Event(val time: Long)
class Key(time: Long, val char: Char) : Event(time)
class Click(time: Long, val x: Int) : Event(time)

inline fun <reified T : Event> List<Event>.lastOf(test: (T) -> Boolean = { true }): T? {
    for (i in indices.reversed()) { val e = this[i]; if (e is T && test(e)) return e }
    return null
}

fun main() {
    for (s in listOf("8", "3", "x")) {
        val r = parse(s)
        println("$r ${r.then(::half)} ${r.then(::half).then { half(it) }} ${r.map { "<$it>" }}")
        println("${r.orElse(-1)} ${r.then(::half).orElse(-2)} ${r.map { "<$it>" }.orElse("none")} ${r.count { it + 1 }} ${r.same(parse(s))}")
    }
    println(show(Outcome.Success(4), Outcome.Failure("bad")))
    val events = listOf(Key(1, 'a'), Click(2, 3), Key(3, 'b'), Event(4))
    println("${events.lastOf<Key>()?.char} ${events.lastOf<Key> { it.char == 'a' }?.time} ${events.lastOf<Click>()?.x}")
    println("${events.last()::class == Event::class} ${events.first()::class == Event::class} ${Event::class.simpleName}")
}
