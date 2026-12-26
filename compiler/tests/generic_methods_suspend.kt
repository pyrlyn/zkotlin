import kotlinx.coroutines.*
interface Db { suspend fun <T> tx(block: suspend (Conn) -> T): T }
class Conn(val id: Int) { suspend fun q(s: String): Int { delay(1); return s.length + id } }
class RealDb : Db { var n = 0; override suspend fun <T> tx(block: suspend (Conn) -> T): T { val c = Conn(++n); return try { block(c) } finally { println("close ${c.id}") } } }
class FakeDb : Db { override suspend fun <T> tx(block: suspend (Conn) -> T): T = block(Conn(100)) }
sealed class Opt<out A> { abstract fun <B> map(f: (A) -> B): Opt<B>; abstract fun <B> flat(f: (A) -> Opt<B>): Opt<B> }
data class So<A>(val a: A) : Opt<A>() { override fun <B> map(f: (A) -> B): Opt<B> = So(f(a)); override fun <B> flat(f: (A) -> Opt<B>): Opt<B> = f(a) }
class No<A> : Opt<A>() { override fun <B> map(f: (A) -> B): Opt<B> = No(); override fun <B> flat(f: (A) -> Opt<B>): Opt<B> = No(); override fun toString() = "No" }
fun half(n: Int): Opt<Int> = if (n % 2 == 0) So(n / 2) else No()
fun main() = runBlocking {
    for (db in listOf(RealDb(), FakeDb())) { println(db.tx { it.q("abc") }); println(db.tx { c -> "s" + c.q("x") }) }
    println(half(8).map { it + 1 }); println(half(8).flat(::half).map { "v$it" }); println(half(3).map { it * 2 }.map { "$it" })
}
