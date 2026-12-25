// Overloads of methods: virtual, inherited, generic, of operators, of objects and next to generated members.
interface Shape { fun scale(k: Int): String; fun scale(k: Double): String; fun name() = "shape" }
open class Base(val n: Int) : Shape {
    override fun scale(k: Int) = "int ${k * n}"
    override fun scale(k: Double) = "double ${k * n}"
    open fun put(x: Int): String = "put $x"
    open fun put(x: String): String = "put '$x'"
    open fun put(x: Int, y: Int = 7): String = "put $x,$y"
    fun put(xs: List<Int>) = "list ${xs.size}"
    fun all() = put(1) + put("a") + put(1, 2) + put(listOf(1))
}
class Derived : Base(3) {
    override fun put(x: String) = "derived " + super.put(x)
    override fun scale(k: Double) = "d" + super.scale(k)
    fun put(x: Boolean) = "bool $x"
    override fun name() = "derived"
    fun name(p: String) = p + name()
}
class Vec(val x: Int, val y: Int) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y)
    operator fun plus(k: Int) = Vec(x + k, y + k)
    operator fun times(k: Int) = Vec(x * k, y * k)
    operator fun times(o: Vec) = x * o.x + y * o.y
    operator fun get(i: Int) = if (i == 0) x else y
    operator fun get(s: String) = if (s == "x") x else y
    override fun toString() = "($x, $y)"
    fun toString(sep: String) = "$x$sep$y"
    override fun equals(other: Any?) = other is Vec && other.x == x && other.y == y
    fun equals(other: Vec, eps: Int) = other.x - x <= eps && other.y - y <= eps
    fun equals(other: Vec) = true
    override fun hashCode() = x * 31 + y
}
object Log { var n = 0
    fun log() { n++ }
    fun log(s: String) { n += s.length }
    fun log(s: String, t: Int) { n += s.length * t } }
class C { companion object { fun of() = "none"; fun of(x: Int) = "one $x"; fun of(vararg xs: Int) = "many ${xs.size}" } }
class Box<T>(var v: T) {
    fun set(x: T) { v = x }
    fun set(x: T, twice: Boolean) { v = x; if (twice) v = x }
    fun <R> map(f: (T) -> R): Box<R> = Box(f(v))
    fun <R> map(d: R, f: (T, R) -> R): Box<R> = Box(f(v, d))
}
interface Sink<T> { fun send(x: T); fun send(x: T, n: Int) }
class IntSink : Sink<Int> { val got = ArrayList<Int>(); override fun send(x: Int) { got.add(x) }; override fun send(x: Int, n: Int) { repeat(n) { got.add(x) } } }
private fun first() {
    val s: Shape = Derived()
    println(s.scale(2)); println(s.scale(1.5)); println(s.name())
    val b: Base = Derived()
    println(b.put(1)); println(b.put("x")); println(b.put(1, 2)); println(b.put(listOf(1, 2))); println(b.all())
    println(Derived().put(true)); println(Derived().name("my ")); println(Base(2).put(5)); println(b.put(x = 4, y = 5))
    val v = Vec(1, 2)
    println(v + v); println(v + 5); println(v * 3); println(v * v); println(v[1]); println(v["x"]); println(v.toString("-")); println("$v")
    println(v == Vec(1, 2)); println(v == Vec(3, 2)); println(v.equals(Vec(3, 2))); println(v.equals(Vec(3, 2), 1))
    Log.log(); Log.log("abc"); Log.log("ab", 5); println(Log.n)
    println(C.of()); println(C.of(5)); println(C.of(1, 2, 3))
    val x = Box(1); x.set(5); println(x.v); x.set(6, true); println(x.v); println(x.map { it + 1 }.v); println(x.map("a") { a, r -> r + a }.v)
    val k: Sink<Int> = IntSink(); k.send(1); k.send(2, 3); println((k as IntSink).got)
    val f: (String) -> String = b::put; println(f("ref"))
    println(listOf(1, 2).map { v.plus(it) })
}

abstract class Node { abstract fun visit(v: Visitor): String }
class Num(val v: Int) : Node() { override fun visit(v: Visitor) = v.visit(this) }
class Add(val a: Node, val b: Node) : Node() { override fun visit(v: Visitor) = v.visit(this) }
interface Visitor { fun visit(n: Num): String; fun visit(n: Add): String; fun visit(n: Node): String = "node" }
class Show : Visitor {
    override fun visit(n: Num) = "${n.v}"
    override fun visit(n: Add) = "(" + n.a.visit(this) + "+" + n.b.visit(this) + ")"
}
interface Named { fun label(x: Int): String }
interface Labeled { fun label(x: Int): String; fun label(x: String): String }
class Both : Named, Labeled { override fun label(x: Int) = "i$x"; override fun label(x: String) = "s$x" }
class Money(val c: Long) : Comparable<Money> {
    override fun compareTo(other: Money) = c.compareTo(other.c)
    operator fun compareTo(k: Int) = c.compareTo(k.toLong())
}
data class P(val x: Int, val y: String) { fun copy(z: Boolean) = if (z) "yes" else "no"; fun toString(n: Int) = "P$n" }
enum class Op { ADD { override fun run(a: Int) = a + 1 }, NEG { override fun run(a: Int) = -a }; abstract fun run(a: Int): Int; fun run(a: Int, b: Int) = run(a) + run(b) }
class Sel { fun pick(f: (Int) -> Int) = "fn1 ${f(1)}"; fun pick(f: (Int, Int) -> Int) = "fn2 ${f(1, 2)}"; fun pick(x: Any?) = "any $x"
    fun pick(s: String?) = "str $s"; fun opt(a: Int, b: String = "d") = "$a$b"; fun opt(a: String, vararg r: Int) = a + r.size
    private fun hid(x: Int) = x; private fun hid(x: String) = x.length; fun h() = hid(3) + hid("four") }
open class G<T> { open fun f(x: T) = "T"; open fun f(x: T, k: Int) = "T$k" }
class GI : G<String>() { override fun f(x: String) = "S" + super.f(x); fun f(x: Int) = "I$x" }
suspend fun <T> id(x: T) = x
private fun second() {
    val t = Add(Num(1), Add(Num(2), Num(3))); println(t.visit(Show())); val n: Node = Num(9); println(Show().visit(n)); println(Show().visit(Num(4)))
    val a: Named = Both(); val b: Labeled = Both(); println(a.label(1) + b.label(2) + b.label("x"))
    println(Money(5) < Money(7)); println(Money(5) > 7); println(listOf(Money(3), Money(1)).sorted().map { it.c }); println(maxOf(Money(3), Money(8)).c)
    val p = P(1, "a"); println(p); println(p.copy(y = "b")); println(p.copy(true)); println(p.toString(3)); println(p == P(1, "a"))
    println(Op.ADD.run(1)); println(Op.NEG.run(1, 2))
    val s = Sel(); println(s.pick { it + 1 }); println(s.pick { x, y -> x + y }); println(s.pick(4)); println(s.pick("q")); println(s.pick(null)); println(s.opt(1)); println(s.opt("z", 1, 2)); println(s.h())
    val g: G<String> = GI(); println(g.f("a")); println(g.f("a", 2)); println(GI().f(5))
    val o: Named? = a; println(o?.label(8)); with(s) { println(opt(b = "w", a = 2)); println(pick("in")) }
    val an = object : Labeled { override fun label(x: Int) = "o$x"; override fun label(x: String) = "O$x" }; println(an.label(1) + an.label("k"))
}

fun main() { first(); second() }
