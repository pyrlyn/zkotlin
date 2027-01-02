// Star projections in collections, arrays, pairs and nullable values, and as the result of `as?`.
class Cell<T>(var v: T) { fun get(): T = v; fun isNull() = v == null }
interface Src<out T> { fun next(): T; val size: Int }
class One<T>(val x: T) : Src<T> { override fun next(): T = x; override val size: Int get() = 1 }
class Holder(val c: Cell<*>) { var s: Src<*> = One(1) }
data class P<A, B>(val a: A, val b: B)
enum class E { A, B }
class Tree<T>(val v: T, val kids: List<Tree<T>>) { fun depth(): Int = 1 + (kids.maxOfOrNull { it.depth() } ?: 0) }
class Wrap<T : Any>(val o: T?) { fun orNull(): T? = o; fun map(): Wrap<T> = this }
fun make(n: Int): Cell<*> = if (n == 0) Cell(1) else if (n == 1) Cell("s") else Cell<String?>(null)
fun any(x: Any): String = when (x) { is Cell<*> -> "cell ${x.v}"; is P<*, *> -> "p ${x.a}"; is Src<*> -> "src ${x.next()}"; else -> "?" }
fun opt(c: Cell<*>?): String = c?.get()?.toString() ?: "nil"
fun main() {
    val h = Holder(Cell(5)); println(h.c.v); println(h.s.next()); h.s = One("z"); println(h.s.next()); println(h.s.size)
    for (i in 0..2) { val c = make(i); println("${c.get()} ${c.isNull()} ${opt(c)}") }
    println(opt(null)); println(any(Cell(E.B))); println(any(P(1.5, 2))); println(any(One(listOf(1))))
    val l = mutableListOf<P<*, *>>(); l.add(P(1, "a")); l += P("b", null); l.add(P(E.A, 2L)); println(l); println(l.map { it.b }); println(l[0] == P(1, "a"))
    val m = HashMap<String, Cell<*>>(); m["a"] = Cell(1); m["b"] = Cell(2.5); println(m["b"]?.v); println(m["zz"]?.v)
    val t: Tree<*> = Tree("r", listOf(Tree("k", emptyList<Tree<String>>()))); println(t.depth()); println(t.v)
    val ts: List<Tree<*>> = listOf(t, Tree(1, emptyList<Tree<Int>>())); println(ts.sumOf { it.depth() }); println(ts.map { it.v })
    val w: List<Wrap<*>> = listOf(Wrap(1), Wrap<String>(null)); println(w.map { it.orNull() }); println(w[0].map().o)
    val s = setOf<Any>(Cell(1)); println(s.filterIsInstance<Cell<*>>().size)
    val cs = arrayOf<Cell<*>>(Cell(1), Cell("q")); println(cs.map { it.v }); println(cs.size)
    val x: Any = Cell(7); val y = x as? Cell<*>; println(y?.v); val z = "s" as Any as? Cell<*>; println(z)
    val g: Src<*> = object : Src<Int> { override fun next() = 3; override val size = 0 }; println(g.next())
    try { val q = ("s" as Any) as Cell<*>; println(q.v) } catch (e: ClassCastException) { println("cce") }
    val pr = make(0) to make(1); println(pr.first.v); println(pr.second.v)
    val lz by lazy { make(1) }; println(lz.v)
}
