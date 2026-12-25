interface Node { fun <R> accept(v: Visitor<R>): R; fun <A, B> both(f: (Node) -> A, g: (Node) -> B): Pair<A, B> = f(this) to g(this) }
interface Visitor<R> { fun num(n: Num): R; fun add(a: Add): R; fun neg(x: Neg): R }
class Num(val v: Int) : Node { override fun <R> accept(v: Visitor<R>): R = v.num(this) }
class Add(val l: Node, val r: Node) : Node { override fun <T> accept(v: Visitor<T>): T { return v.add(this) } }
class Neg(val x: Node) : Node { override fun <R> accept(v: Visitor<R>) = v.neg(this) }
class Eval : Visitor<Int> { override fun num(n: Num) = n.v; override fun add(a: Add) = a.l.accept(this) + a.r.accept(this); override fun neg(x: Neg) = -x.x.accept(this) }
class Show : Visitor<String> { override fun num(n: Num) = "${n.v}"; override fun add(a: Add) = "(" + a.l.accept(this) + "+" + a.r.accept(this) + ")"; override fun neg(x: Neg) = "-" + x.x.accept(this) }
class Leaves : Visitor<List<Int>> { override fun num(n: Num) = listOf(n.v); override fun add(a: Add) = a.l.accept(this) + a.r.accept(this); override fun neg(x: Neg) = x.x.accept(this) }
class Run(val out: StringBuilder) : Visitor<Unit> { override fun num(n: Num) { out.append(n.v) }; override fun add(a: Add) { a.l.accept(this); a.r.accept(this) }; override fun neg(x: Neg) { out.append('!'); x.x.accept(this) } }
open class Conv { open fun <T> wrap(x: T): List<T> = listOf(x); fun two(): String = wrap(1).toString() + wrap("s") }
class Twice : Conv() { override fun <T> wrap(x: T): List<T> = listOf(x, x) }
class Named : Conv() { val n = "n" }
abstract class Src { abstract fun <T : Any> read(k: String, d: T, parse: (String) -> T): T }
class MapSrc(val m: Map<String, String>) : Src() { override fun <T : Any> read(k: String, d: T, parse: (String) -> T): T = m[k]?.let(parse) ?: d }
object Empty : Src() { override fun <T : Any> read(k: String, d: T, parse: (String) -> T): T = d }
fun load(s: Src) = "${s.read("a", 0) { it.toInt() }} ${s.read("b", "none") { it }} ${s.read("a", 1.5, String::toDouble)}"
interface Tx { fun <T> run(block: () -> T): T }
class Log : Tx { val l = mutableListOf<String>(); override fun <T> run(block: () -> T): T { l += "begin"; try { return block() } finally { l += "end" } } }
class Service(private val tx: Tx) { fun go(n: Int): String = tx.run { if (n < 0) throw IllegalArgumentException("neg"); "r$n" }; fun len() = tx.run { go(5).length } }
fun main() {
    val e: Node = Add(Num(1), Neg(Add(Num(2), Num(3))))
    println(e.accept(Eval())); println(e.accept(Show())); println(e.accept(Leaves())); val sb = StringBuilder(); e.accept(Run(sb)); println(sb)
    println(e.accept(object : Visitor<Boolean> { override fun num(n: Num) = n.v > 2; override fun add(a: Add) = a.l.accept(this) || a.r.accept(this); override fun neg(x: Neg) = x.x.accept(this) }))
    println(e.both({ it.accept(Eval()) }, { it.accept(Show()).length }))
    for (c in listOf(Conv(), Twice(), Named())) println(c.two() + c.wrap(true)); println(Twice().wrap(2.5)); println(load(MapSrc(mapOf("a" to "7", "b" to "x")))); println(load(Empty))
    val log = Log(); val s = Service(log); println(s.go(2)); println(s.len()); println(runCatching { s.go(-1) }.exceptionOrNull()?.message); println(log.l)
}
