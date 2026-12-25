sealed class Load<out T>(val code: Int, val data: T?, val history: List<T>) {
    open fun title(): String = "load $code"
    fun size() = history.size
    class Done<T>(data: T, history: List<T>) : Load<T>(1, data, history)
    class Failed(val why: String) : Load<Nothing>(2, null, emptyList()) { override fun title() = "failed: $why" }
    object Busy : Load<Nothing>(3, null, emptyList())
}
interface Source<out T> { fun next(): T?; val name: String }
class Ints(var n: Int) : Source<Int> { override fun next(): Int? = if (n > 0) n-- else null; override val name = "ints" }
class Words(val w: List<String>) : Source<String> { var i = 0; override fun next(): String? = w.getOrNull(i++); override val name get() = "words $i" }
object Empty : Source<Nothing> { override fun next(): Nothing? = null; override val name = "empty" }
fun <T> drain(s: Source<T>): List<T> { val r = mutableListOf<T>(); while (true) r.add(s.next() ?: break); return r }
fun ints(n: Int): Source<Int> = if (n > 0) Ints(n) else Empty
fun words(s: String): Source<String> = if (s.isEmpty()) Empty else Words(s.split(" "))
fun load(n: Int): Load<String> = when { n == 0 -> Load.Busy; n < 0 -> Load.Failed("n=$n"); else -> Load.Done("v$n", listOf("a", "b")) }
fun loadInt(n: Int): Load<Int> = if (n < 0) Load.Failed("int") else Load.Done(n, listOf(n, n + 1))
fun half(n: Int): Shape<Int, String> = if (n % 2 == 0) Shape.A(n / 2) else Shape.B("odd $n")
sealed interface Shape<out L, out R> { data class A<L>(val a: L) : Shape<L, Nothing>; data class B<R>(val b: R) : Shape<Nothing, R> }
fun main() {
    println(drain(ints(3))); println(ints(0).next()); println(words("").name); println(drain(words("x y"))); println(words("a").name)
    for (n in listOf(-1, 0, 5)) { val l = load(n); println("${l.title()} ${l.code} ${l.data} ${l.size()} ${l.history}")
        println(when (l) { is Load.Busy -> "busy"; is Load.Done -> l.data!!.uppercase(); is Load.Failed -> l.why }) }
    val i = loadInt(4); println((i.data ?: 0) + i.history.sum()); println(loadInt(-4).data == null)
    for (n in 1..4) when (val h = half(n)) { is Shape.A -> println(h.a + 1); is Shape.B -> println(h.b.length) }
    val r = half(3); if (r is Shape.B) println(r.b); val q = half(8) as Shape.A; println(q.a); println(half(8) as? Shape.B)
    val loads: List<Load<Int>> = listOf(loadInt(1), Load.Busy, Load.Failed("z")); println(loads.map { it.title() })
    val x = if (n0 > 1) Load.Busy else Load.Failed("k"); println(x.title())
}
val n0 = 1
