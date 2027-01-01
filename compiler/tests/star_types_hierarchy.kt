// Star projections of interfaces, abstract and sealed classes, and of a class that mentions its own star.
fun interface Act<T> { fun run(): T }
interface Handler<T> { val name: String; fun handle(x: T): String; fun last(): T? }
abstract class Shape<T> { abstract fun area(): T; fun twice(): String = "${area()}${area()}"; abstract val tag: String }
class Sq(val a: Int) : Shape<Int>() { override fun area(): Int = a * a; override val tag: String = "sq" }
class Txt(val s: String) : Shape<String>() { override fun area(): String = s; override val tag: String get() = "txt$s" }
class Node<T>(val v: T, var next: Node<*>?) { var count: Int = 0; fun sum(): Int = 1 + (next?.sum() ?: 0) }
class Up : Act<Node<*>> { override fun run(): Node<*> = Node("up", null) }
class Str : Handler<String> { var l: String? = null; override val name: String = "str"; override fun handle(x: String): String { l = x; return "s$x" }; override fun last(): String? = l }
class Int2 : Handler<Int> { var l: Int? = null; override val name = "int"; override fun handle(x: Int): String { l = x; return "i$x" }; override fun last(): Int? = l }
sealed class Res<out T>
class Ok<T>(val value: T) : Res<T>()
class Err(val msg: String) : Res<Nothing>()
open class Plain(val id: Int) { fun pid(): String = "p$id" }
class Sub<T>(val t: T, id: Int) : Plain(id), Comparable<Sub<*>> { override fun compareTo(other: Sub<*>): Int = id - other.id }
fun res(r: Res<*>): String = when (r) { is Ok<*> -> "ok ${r.value}"; is Err -> r.msg }
fun <T> keep(x: T): List<T> = listOf(x)
fun total(ns: List<Node<*>>): Int { var n = 0; for (x in ns) n += x.sum(); return n }
val table: Map<String, Handler<*>> = mapOf("s" to Str(), "i" to Int2())
fun pick(n: Int): Act<*> = when (n) { 0 -> Act<String> { "lam" }; 1 -> object : Act<Int> { override fun run(): Int = 11 }; else -> Up() }
fun main() {
    val acts: List<Act<*>> = listOf(Act<Int> { 1 }, Act<String> { "two" }, Up())
    println((acts[0].run() as Int) + 1); println(acts[1].run()); println((acts[2].run() as Node<*>).v)
    println(pick(0).run()); println(pick(1).run())
    val shapes: List<Shape<*>> = listOf(Sq(3), Txt("x"))
    println(shapes.joinToString { it.tag + it.twice() + it.area() })
    println(shapes.map { it.area() })
    val a = Node(1, null); val b = Node("b", a); val c = Node(null, b); a.next = null
    println(c.sum()); println(c.next!!.v); println(c.next!!.next!!.v); println(total(listOf(a, b, c)))
    println((table["s"] as Str).handle("q")); println(table["s"]!!.last()); println(table["i"]!!.last()); println(table.values.map { it.name })
    println(res(Ok(3))); println(res(Err("bad")))
    val rs: List<Res<*>> = listOf(Ok("z"), Err("e"), Ok(1.5)); for (r in rs) println(res(r))
    val s: List<Sub<*>> = listOf(Sub("b", 2), Sub(1, 1)); println(s.sorted().map { it.t }); println(s[0].pid() + s[1].id)
    println(keep(pick(1))[0].run())
    val p: Any = Pair(1, "x"); if (p is Pair<*, *>) println("${p.first} ${p.second}")
    val (x, y) = p as Pair<*, *>; println("$x$y")
    val any: Any = Sq(2); println((any as Shape<*>).area())
    val f: (Node<*>) -> Any? = { it.v }; println(f(a)); println(f(b))
    var cur: Node<*>? = c; while (cur != null) { print("${cur.v} "); cur = cur.next }; println()
    println(c == c.next); println(b === c.next); println(shapes[0] is Sq); println((shapes[0] as Sq).a)
}
