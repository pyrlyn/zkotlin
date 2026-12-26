interface Event {
    val id: Int
    fun label() = "event $id"
    data class Click(override val id: Int, val x: Int) : Event { private fun secret() = x * 2; fun twice() = secret() }
    object Quit : Event { override val id = -1; override fun toString() = "Quit" }
    data object Idle : Event { override val id = 0 }
    enum class Level { LOW, HIGH; fun next() = entries[(ordinal + 1) % entries.size] }
    interface Handler { fun handle(e: Event): String; class Printer(val p: String) : Handler { override fun handle(e: Event) = "$p${e.label()}" } }
    companion object { val ZERO: Event = Click(0, 0); fun of(n: Int): Event = if (n < 0) Quit else Click(n, n) }
}
sealed interface Expr {
    data class Num(val v: Int) : Expr
    data class Sum(val l: Expr, val r: Expr) : Expr
    class Neg(val e: Expr) : Expr
}
fun eval(e: Expr): Int = when (e) { is Expr.Num -> e.v; is Expr.Sum -> eval(e.l) + eval(e.r); is Expr.Neg -> -eval(e.e) }
class Outer { private val secret = 5
    interface Part { fun go(): Int; class Impl(val n: Int) : Part { override fun go() = n + 1 } }
    fun make(): Part = Part.Impl(secret) }
sealed interface Result2<out T> { data class Ok<T>(val v: T) : Result2<T>; data class Err(val m: String) : Result2<Nothing> }
fun parse(s: String): Result2<Int> = s.toIntOrNull()?.let { Result2.Ok(it) } ?: Result2.Err("bad $s")
fun main() {
    val es = listOf(Event.Click(1, 2), Event.Quit, Event.Idle, Event.ZERO, Event.of(-3), Event.of(7))
    println(es); println(es.map { it.label() }); println(Event.Click(3, 4).twice())
    println(Event.Level.LOW.next()); println(Event.Handler.Printer("> ").handle(Event.Idle))
    println(eval(Expr.Sum(Expr.Num(3), Expr.Neg(Expr.Num(1)))))
    println(Outer().make().go()); println(listOf(1, 2).map(Expr::Num))
    for (s in listOf("12", "x")) println(when (val r = parse(s)) { is Result2.Ok -> "ok ${r.v}"; is Result2.Err -> r.m })
}
