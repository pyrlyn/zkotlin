// Local `lateinit` and delegated variables used by local functions, classes and objects, and names that hide them.
import kotlin.reflect.KProperty

class D(var v: Int) {
    operator fun getValue(t: Any?, p: KProperty<*>): Int = v
    operator fun setValue(t: Any?, p: KProperty<*>, x: Int) { v = x }
}
interface R { fun r(): String }

fun delegated() {
    lateinit var s: String
    fun len() = s.length
    fun set(x: String) { s = x }
    fun own(s: Int) = s + 1
    fun inner(): Int { val s = 7; return s }
    set("four")
    println(len()); println(own(1)); println(inner())
    var d by D(3)
    fun up() { d = d + 1 }
    up(); up()
    println(d)
    val lz by lazy { println("once"); 9 }
    fun z() = lz + 1
    println(z()); println(z())
    class C : R { override fun r() = s + d }
    println(C().r())
    val o = object : R { override fun r() = s + lz }
    println(o.r())
}
fun hidden() {
    lateinit var s: String
    s = "late"
    println(listOf("a", "b").map { s -> s + s })
    listOf(1, 2).forEach { s -> println(s) }
    for (s in 1..2) println(s)
    run { val s = 5; println(s) }
    println(s)
}
fun functions() {
    lateinit var e: () -> Int
    var n = 3
    fun atom(): Int { n--; return if (n > 0) e() + 1 else 0 }
    e = { atom() + 10 }
    println(e())
    lateinit var h: String.(Int) -> String
    fun use(s: String) = s.h(2)
    h = { this.repeat(it) }
    println(use("ab"))
    var k: (Int) -> Int = { it }
    fun twice(x: Int) = k(k(x))
    k = { it * 3 }
    println(twice(2))
}
fun endless() {
    var p = 0
    fun term(): Int { while (true) { p++; if (p > 3) { return p } } }
    fun other(): Int { var v = 1; while (true) { val r = p; if (r > 5) { v = v * r } else { p++; continue }; return v } }
    println(term()); println(other())
}
fun parse(s: String): Int { var p = 0; fun ws() { while (p < s.length && s[p] == ' ') p++ }; lateinit var e: () -> Int
    fun atom(): Int { ws(); if (s[p] == '(') { p++; val v = e(); ws(); p++; return v }; val st = p; while (p < s.length && s[p].isDigit()) p++; return s.substring(st, p).toInt() }
    fun term(): Int { var v = atom(); while (true) { ws(); if (p < s.length && s[p] in "*/") { val o = s[p++]; val r = atom(); v = if (o == '*') v * r else v / r } else return v } }
    e = { var v = term(); var go = true; while (go) { ws(); if (p < s.length && s[p] in "+-") { val o = s[p++]; val r = term(); if (o == '+') v += r else v -= r } else go = false }; v }
    return e() }

fun main() {
    delegated(); hidden(); functions(); endless()
    println(parse("2 * (3 + 4) - 10 / 5"))
}
