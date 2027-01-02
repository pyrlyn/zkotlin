// Star projections: in parameters, results of function parameters, casts, checks and local variables. A star stands for
// the type argument that the value has there.
open class Shape<T>(val tag: T) { fun get(): T = tag
 open fun name() = "shape" }
class Square<T>(tag: T, val side: Int) : Shape<T>(tag) { override fun name() = "square $side" }
class Circle<T>(tag: T) : Shape<T>(tag)
class Box<T>(val v: T) { fun same(o: Box<*>) = o.v == v }
interface Src<out T> { fun next(): T }
class Ints : Src<Int> { override fun next() = 4 }
fun show(b: Box<*>) = "box ${b.v}"
fun Box<*>.text(): String = "text $v"
fun size(l: List<*>, m: Map<*, *>): Int = l.size + m.size
fun first(l: List<*>) = l.firstOrNull()
fun orNone(b: Box<*>?): String = if (b == null) "none" else show(b)
fun <R> with2(b: Box<*>, f: (String) -> R): R = f(show(b))
fun pull(s: Src<*>) { println(s.next()) }
fun <T> made(f: () -> Pair<*, T>): T { val p = f(); println(p.first); return p.second }
fun kind(s: Shape<Int>): String {
    if (s is Square<*>) return "side ${s.side}"
    return when (s) { is Circle<*> -> "circle ${s.get()}"; else -> s.name() }
}
fun main() {
    println(show(Box(1))); println(show(Box("a"))); println(Box(2.5).text()); println(Box(Box(3)).v.text())
    println(size(listOf(1, 2), mapOf("a" to 1))); println(first(listOf("x")))
    println(orNone(null)); println(orNone(Box('c')))
    println(with2<Int>(Box(12)) { it.length })
    println(Box(1).same(Box(1))); println(Box(1).same(Box("1")))
    pull(Ints())
    println(made { Pair(1, "second") })
    val s: Shape<Int> = Square(7, 3)
    println(kind(s)); println(kind(Circle(5))); println(kind(Shape(1)))
    println((s as Square<*>).side)
    s as Square<*>
    println(s.side + s.get())
    val sh: Shape<*> = Square("t", 9)
    println(sh.name()); println(sh.get())
    val bad: Shape<String> = Circle("q")
    try { bad as Square<*>; println("no") } catch (e: ClassCastException) { println("cast") }
    println(bad as? Square<*>)
    println(what(Box(1))); println(what(Box("s"))); println(what(Box(null))); println(what(Box(Box(1))))
    println(asInt(Box(4))); println(asInt(Box("s")))
    println(eq(1, "1")); println(eq("a", "a"))
    val b: Box<*> = Box("local")
    println(b.v)
    val sq = Square(1, 6)
    if (sq is Shape<*>) println(sq.side)
}

fun what(b: Box<*>): String = when (b.v) { is Int -> "int"; is String -> "string " + b.v; null -> "null"; else -> "other" }
fun asInt(b: Box<*>): Int = try { b.v as Int } catch (e: ClassCastException) { -1 }
fun <A, B> eq(a: A, b: B) = a == b
