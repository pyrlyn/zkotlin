// Local classes and anonymous objects use the members of the classes around them, as in Kotlin: from methods, property
// initializers, init blocks, getters, delegates and interface default methods; nearer names win.
interface I { fun a(): Int }
interface Named { val name: String; fun tag(): Any = object { override fun toString() = "<$name ${hello()}>" }; fun hello() = "hi $name" }
class N(override val name: String) : Named

class S(var n: Int, p: Int) {
    val i: I = object : I { override fun a() = n }
    val f = { n }
    val j: I = object : I { override fun a() = p }
    val k: I
    init { k = object : I { override fun a() = n * 100 } }
    fun h() = n + 1
    val l: I by lazy { object : I { override fun a() = h() } }
    val g: I get() = object : I { override fun a() = n - 1 }
    fun inc(): () -> Unit { val o = object { fun a() { n++ } }; return { o.a() } }
    fun set(v: Int) { class W { fun go() { n = v; this@S.n += 1 } }; W().go() }
}

open class Base { open val size = 7; fun h() = "base" }
class C(val size: Int) {
    fun h() = "C"
    fun g() = object : Base() { override fun toString() = "$size ${h()} ${this@C.size} ${this@C.h()}" }.toString()
}

fun h2() = "top"
fun max(a: Int, b: Int) = a + b
class D { fun h2() = "D"; val max = 5; fun g(h: Int) = object { override fun toString() = "$h ${h2()} ${max(1, 2)} $max" }.toString() }

fun String.ext(): Any = object { override fun toString() = "$length ${this@ext}" }
class E(val x: Int) { fun Int.m(): Any = object { override fun toString() = "$x ${this@m} ${this@E.x}" }; fun q() = 5.m() }
fun E.top(): Any = object { override fun toString() = "$x" }

class Outer(val id: Int) {
    companion object { val K = 3; fun z() = 4 }
    inner class Inner(val w: Int) { fun both(): Any = object { override fun toString() = "$id $w ${this@Outer.id} ${this@Inner.w}" } }
    fun inner(): Any = object {
        val i = Inner(9)
        override fun toString() = i.both().toString()
    }
    fun comp(): Any = object { override fun toString() = "$K ${z()} $id" }
    fun nested(): Any = object {
        val own = 1
        fun deep(): Any = object { override fun toString() = "$own $id" }
        override fun toString(): String {
            fun loc() = id + own
            return "${deep()} ${loc()}"
        }
    }
    fun shadow(id: String): Any = object { override fun toString() = "$id ${this@Outer.id}" }
}

class Box<T>(val v: T, val show: (T) -> String) {
    fun view(): Any = object { override fun toString() = "[" + show(v) + "]" }
    fun other(t: T): Box<T> { class Pair2 { fun mk() = Box(t, show) }; return Pair2().mk() }
}

object Single { val s = 7; fun g(): Any = object { override fun toString() = "single $s" } }

class Node(val label: String) {
    val children = ArrayList<Node>()
    fun visitor(): Any = object {
        fun walk(n: Node, d: Int): String { var r = "$d" + n.label; for (c in n.children) r += walk(c, d + 1); return r }
        override fun toString() = walk(this@Node, 0) }
}

fun main() {
    val s = S(1, 2); s.n = 5
    println("${s.i.a()} ${s.f()} ${s.j.a()} ${s.k.a()} ${s.l.a()} ${s.g.a()}")
    s.inc()(); println(s.n); s.set(20); println(s.n)
    println(C(3).g()); println(D().g(9)); println("ab".ext()); println(E(4).q()); println(E(6).top())
    val o = Outer(8)
    println(o.inner()); println(o.comp()); println(o.nested()); println(o.shadow("arg"))
    println(Box<Int>(5, { "n$it" }).view()); println(Box<String>("s", { it + "!" }).other("t").view())
    println(Single.g()); println(N("ann").tag())
    val t = Node("a"); t.children.add(Node("b")); t.children.add(Node("c")); println(t.visitor())
    val k = 30
    class L(val n: Int) { val i: I = object : I { override fun a() = n + k } }
    println(L(4).i.a())
}
