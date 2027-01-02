// Named and spread arguments in the super call of a class header: evaluated in the order they are written, before the defaults.
var log = ""
fun <T> t(s: String, v: T): T { log += s; return v }
fun i(n: Int): Int { log += "$n;"; return n }
fun arr(n: Int): IntArray { log += "arr$n;"; return intArrayOf(n, n) }
fun sarr(n: Int): Array<String> { log += "arr$n;"; return arrayOf("$n", "$n") }
fun show(name: String, r: Any?) { println("$name: $r | $log"); log = "" }

open class Base(val a: Int = i(80), vararg val v: Int, val z: Int = i(81)) {
    init { log += "base;" }
    fun all(): String = "$a ${v.toList()} $z"
}
class Named(val own: Int = i(70)) : Base(z = i(1), a = i(2))
class Spread : Base(i(1), *arr(2), i(3), z = i(4))
class Defaults : Base(z = i(1), v = arr(2))
class Plain(n: Int) : Base(z = n, a = n + 1)
object Single : Base(z = i(1), v = arr(2), a = i(3))

open class Names(val first: String, vararg val more: String, val last: String)
class Full(x: String) : Names(last = t("l;", x + "l"), more = sarr(2), first = t("f;", x + "f"))
open class Two<A, B>(val a: A, val b: B)
class Generic : Two<String, Int>(b = i(1), a = t("a;", "s"))
class OfParameter<T>(x: T, y: T) : Two<T, T>(b = t("b;", y), a = t("a;", x))

fun main() {
    show("named", Named().let { it.all() + " " + it.own })
    show("spread", Spread().all())
    show("defaults", Defaults().all())
    show("plain", Plain(5).all())
    show("object", Single.all())
    show("strings", Full("x").let { it.first + it.more.toList() + it.last })
    show("generic", Generic().let { it.a + it.b })
    show("type parameter", OfParameter("p", "q").let { it.a + it.b })
    val k = 6
    show("anonymous", object : Base(z = i(k), v = arr(2), a = i(k + 1)) {}.all())
    show("anonymous strings", object : Names(last = t("l;", "z$k"), first = t("f;", "a")) {}.let { it.first + it.last })
}
