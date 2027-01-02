// A call evaluates its receiver, then its arguments in the order they are written, then the missing defaults: with named
// and spread arguments, constructors, enum entries and safe calls.
var log = ""
fun <T> t(s: String, v: T): T { log += s; return v }
fun i(n: Int): Int { log += "$n;"; return n }
fun show(name: String, r: Any?) { println("$name: $r | $log"); log = "" }

fun named(a: Int = i(90), vararg v: Int, z: Int = i(91)): String = "$a ${v.toList()} $z"
fun strs(vararg s: String, tail: String): String = s.joinToString("") + tail
fun arr(n: Int): IntArray { log += "arr$n;"; return intArrayOf(n, n) }
fun sarr(n: Int): Array<String> { log += "arr$n;"; return arrayOf("$n", "$n") }

open class Base(val a: Int = i(80), vararg val v: Int, val z: Int = i(81)) {
    fun m(x: Int = i(70), y: Int = i(71), vararg r: Int): String = "$a$x$y${r.toList()}"
    fun u(x: Int, y: Int) { log += "u;" }
    open fun o(x: Int, y: Int): String = "base $x $y"
}
class D2 : Base(1) {
    override fun o(x: Int, y: Int): String = super.o(y = x, x = y)
    fun p(): String = super.o(y = i(1), x = i(2))
}
class D3 : Base {
    constructor(q: Int) : super(z = i(q), v = arr(2), a = i(3))
    constructor() : this(q = i(7))
}
class D4 : Base {
    constructor(k: Int, j: Int, s: String) : super(i(k), *arr(j), z = i(5))
    constructor(s: String) : this(s = t("s", s), j = i(4), k = i(5))
}
fun p(n: Int): Int { println("enum $n"); return n }
enum class E(val a: Int, val b: Int) { X(b = p(1), a = p(2)), Y(a = p(3), b = p(4)) { override fun toString() = "y$b" } }
class V(val k: Int) { operator fun invoke(a: Int, b: Int): Int = k * 100 + a * 10 + b }
class Holder {
    var b = Base(5)
    fun swap(n: Int): Int { b = Base(n); return n }
    fun run(): String = b.m(y = swap(6), x = i(1)) + b.m(y = swap(7), x = i(2))
}
var global = Base(1)
fun swap(n: Int): Int { global = Base(n); return n }
fun mv(): V { log += "mv;"; return V(3) }
fun anys(vararg v: Any?, z: Int): String = "${v.toList()}$z"
fun mk(): Base { log += "mk;"; return Base(1, z = 2) }
fun mkn(): Base? { log += "mkn;"; return null }
fun mkq(): Base? { log += "mkq;"; return Base(1, z = 2) }
fun <T> gen(a: T, b: T): String = "$a$b"
class G<T>(val a: T, val b: T)
fun Int.ext(a: Int, b: Int): String = "$this $a $b"
fun withL(a: Int = i(60), b: Int, f: () -> Int): String { log += "body;"; return "$a $b ${f()}" }

fun main() {
    println("${E.X.a} ${E.X.b} ${E.Y}")
    show("spread then named", named(z = i(1), a = i(2), v = arr(3)))
    show("named then spread", named(z = i(1), v = arr(2), a = i(3)))
    show("pos spread named", named(i(1), *arr(2), z = i(3)))
    show("pos mixed named", named(i(1), i(2), *arr(3), i(4), z = i(5)))
    show("named spread star", named(z = i(1), v = *arr(2)))
    show("defaults", named(z = i(1)))
    show("defaults2", named(v = arr(1)))
    show("strs", strs(tail = t("t;", "T"), s = sarr(1)))
    show("strs2", strs(*sarr(1), "x", *sarr(2), tail = t("t;", "T")))
    show("ctor", Base(z = i(1), v = arr(2), a = i(3)).v.toList())
    show("D2.o", D2().let { log = ""; it.o(1, 2) })
    show("D2.p", D2().let { log = ""; it.p() })
    show("D3", D3(1).z)
    show("D3b", D3().z)
    show("D3c", D4(1, 2, "").z)
    show("D3d", D4("").z)
    show("recv", mk().m(y = i(1), x = i(2)))
    show("recv2", mk().m(r = arr(0), y = i(1), x = i(2)))
    show("recv3", mk().m(i(1), i(2), *arr(3)))
    show("safe null", mkn()?.m(y = i(1), x = i(2)))
    show("safe", mkq()?.m(y = i(1), x = i(2)))
    show("generic", gen<Int>(b = i(1), a = i(2)))
    show("generic ctor", G<Int>(b = i(1), a = i(2)).a)
    show("ext", i(5).ext(b = i(1), a = i(2)))
    show("lambda", withL(b = i(1)) { i(2) })
    show("lambda2", withL(f = { i(2) }, b = i(1)))
    var b = mk(); log = ""
    show("recv var", b.m(y = run { b = Base(5, z = 5); i(1) }, x = i(2)))
    var x = 1
    show("var", gen(b = x, a = run { x = 2; x }))
    var xs = intArrayOf(1)
    show("spread var", named(v = xs, z = run { xs = intArrayOf(2); i(3) }))
    show("spread var2", named(1, *xs, z = run { xs = intArrayOf(4); i(3) }))
    show("spread mut", named(1, *xs, z = run { xs[0] = 9; i(3) }))
    val arr0 = intArrayOf(1)
    show("anys", anys(z = i(1), v = arrayOf<Any?>(i(1), i(2))) + anys(*arrayOf<Any?>(i(1), "s"), z = i(3)))
    show("list of", listOf(*sarr(1), t("t;", "u"), *sarr(2)))
    val nb: Base? = mk()
    show("safe var", nb?.m(y = i(1), x = i(2)))
    mkn()?.u(y = i(1), x = i(2)); show("safe stmt", 0)
    show("spread mut2", named(z = i(1), v = arr0))
    show("invoke", mv()(b = i(1), a = i(2)))
    var f = V(1)
    show("called variable", f(b = run { f = V(2); i(4) }, a = i(5)))
    var n = 1
    log = ""
    show("property receiver", Holder().run())
    show("global receiver", global.m(y = swap(2), x = i(1)) + global.a)
    show("increments", "" + gen(b = n++, a = ++n) + gen(b = n, a = n++))
    fun local(x: Int, y: Int = i(9), vararg z: Int): String = "$x$y${z.toList()}"
    show("local", local(z = intArrayOf(i(1)), x = i(2)))
    show("empty", strs(*arrayOf(), tail = t("t;", "T")))
    show("empty2", strs(*emptyArray(), tail = t("t;", "T")))
}
