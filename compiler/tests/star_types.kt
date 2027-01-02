// `Box<*>` as a type of its own: results, lists of different boxes, properties, function types and casts from `Any`.
class Box<T>(val v: T) { fun show() = "Box"; fun get(): T = v; fun put(x: T) {}; fun self(): Box<T> = this; fun add(n: Int, k: Int = 2): Int = n + k }
open class Base<T>(val b: T) { open fun name(): String = "base $b" }
class Derived<T>(b: T, val d: Int) : Base<T>(b) { override fun name(): String = "derived $b $d" }
interface Src<out T> { fun next(): T; val size: Int }
class Ints(val n: Int) : Src<Int> { override fun next() = n; override val size: Int get() = 1 }
class Gen<T>(val x: T) : Src<T> { override fun next(): T = x; override val size = 2 }
data class Two<A, B>(val a: A, val b: B)
class Holder(val box: Box<*>) { var other: Box<*>? = null; fun both(): String = "${box.v} ${other?.v}" }
fun f(x: Any): String { val b = x as Box<*>; return b.show() + b.v }
fun h(x: Any): String = if (x is Box<*>) "box " + x.v else "no"
fun w(x: Any?): String = when (x) { is Box<*> -> "box ${x.get()}"; is Base<*> -> x.name(); is Src<*> -> "src ${x.next()} ${x.size}"; is Two<*, *> -> "${x.a}/${x.b}"; else -> "none" }
fun make(n: Int): Box<*> = if (n == 0) Box("zero") else Box(n)
fun run1(f: (Box<*>) -> String): String = f(Box(1)) + f(Box("s"))
fun run2(f: () -> Box<*>): String = f().v.toString()
fun run3(f: Box<*>.() -> String): String = Box(3).f()
fun show(b: Box<*>) = "show ${b.v}"
fun Box<*>.ext(): String = "ext $v"
fun main() {
    println(f(Box(1))); println(f(Box("s"))); println(h(Box(2))); println(h(3))
    println(w(Box(2.5))); println(w(Derived('c', 3))); println(w(Base(1))); println(w(Ints(4))); println(w(Gen("g"))); println(w(Two(1, "b"))); println(w(null))
    println(make(0).v); println(make(7).v); println(make(7).add(3)); println(make(1).add(3, 4))
    val l: List<Box<*>> = listOf(Box(1), Box("two"), Box(null))
    for (b in l) println(b.v)
    println(l.map { it.v }.joinToString())
    println(run1 { b -> "v" + b.v }); println(run2 { Box(5) }); println(run3 { "r" + v })
    println(show(make(3))); println(make(4).ext()); println(show(l[1]))
    val p: Box<*> = Box(1)
    println(p.v == 1L); println(p.v == 1)
    var q: Box<*> = Box(1); q = Box("other"); println(q.v)
    val hold = Holder(Box(1)); println(hold.both()); hold.other = Box("x"); println(hold.both())
    println(make(5).self().v)
    val t: Two<*, *> = Two(1, 2); println(t); println(t == Two(1, 2)); println(t.hashCode() == Two(1, 2).hashCode())
    val bases: List<Base<*>> = listOf(Base("x"), Derived(1, 2))
    for (b in bases) { println(b.name()); if (b is Derived<*>) println(b.d) }
    val d: Derived<*> = Derived(true, 1)
    val up: Base<*> = d
    println(up.name() + up.b)
    val srcs: Array<Src<*>> = arrayOf(Ints(1), Gen('c'))
    println(srcs.map { it.next() })
    val m = mutableMapOf<String, Box<*>>(); m["a"] = Box(1); m["b"] = Box("b"); println(m["a"]!!.v); println(m.values.map { it.v })
    try { println((3 as Any as Box<*>).v) } catch (e: ClassCastException) { println("cast") }
    println((3 as Any as? Box<*>)?.v)
}
