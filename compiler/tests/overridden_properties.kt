open class Shape(open val name: String = "shape") { fun text() = "<$name>" }
data class Sq(override val name: String, val side: Int) : Shape()
open class Box<T>(open val v: T) { fun get() = v }
class IntBox(override val v: Int) : Box<Int>(v + 1)
enum class Op(open val sign: String) { ADD("+") { override val sign = "plus" }, SUB("-") }
sealed class R { open val code: Int = 0; object Ok : R(); class Err(override val code: Int) : R(); }
open class A1 { open val p: Int = 1; open val q get() = p * 10 }
open class A2 : A1() { override val p: Int = 2; fun up() = super.p }
class A3 : A2() { override val p: Int get() = super.p + 100; fun up2() = super.p }
open class Cnt { open var n: Int = 0; fun inc() { n++; n += 2 } }
class Log : Cnt() { val seen = mutableListOf<Int>(); override var n: Int = 5; set(v) { seen.add(v); field = v } }
fun main() {
    val s = Sq("sq", 3); println(s); val sh: Shape = s; println(sh.text()); println(s.copy(side = 4)); println(s == Sq("sq", 3)); val (n, d) = s; println("$n $d")
    println(IntBox(4).get()); println(Box("x").get())
    for (o in Op.values()) println("${o.name} ${o.sign}")
    for (r in listOf(R.Ok, R.Err(5))) println(r.code)
    for (a in listOf(A1(), A2(), A3())) println("${a.p} ${a.q}")
    println(A2().up()); println(A3().up()); println(A3().up2())
    val l = Log(); l.inc(); println(l.n); println(l.seen)
    val o = object : A1() { override val p = 77 }; println(o.q)
    val sh2 = object : Shape("base") { override val name = "anon" + super.name }; println(sh2.text())
}
