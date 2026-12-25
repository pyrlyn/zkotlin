sealed class Expr {
    data class Num(val v: Int) : Expr() { fun double() = v * 2 }
    data class Add(val l: Expr, val r: Expr) : Expr()
    data class Neg(val e: Expr) : Expr()
    data object Zero : Expr()
    val name: String get() = when (this) { is Num -> "num$v"; is Add -> "add"; is Neg -> "neg"; Zero -> "zero" }
    fun size(): Int = when (this) { is Num, Zero -> 1; is Add -> l.size() + r.size(); is Neg -> 1 + e.size() }
    fun twice(): Int { if (this !is Num) return -1; return double() + v }
    fun kids(): List<Expr> = when (this) { is Add -> listOf(l, r).filter { it != this }; is Neg -> listOf(1).map { e }; else -> emptyList() }
}
fun Expr.eval(): Int = when (this) { is Expr.Num -> v; is Expr.Add -> l.eval() + r.eval(); is Expr.Neg -> -e.eval(); Expr.Zero -> 0 }
fun Expr.show(): String = when (this) { is Expr.Num -> "$v"; is Expr.Add -> "(${l.show()} + ${r.show()})"; is Expr.Neg -> "-${e.show()}"; is Expr.Zero -> "0" }
interface Shape { fun area(): Int }
class Sq(val a: Int) : Shape { override fun area() = a * a; fun grow() = Sq(a + 1) }
class Two(val x: Shape, val y: Shape) : Shape { override fun area() = x.area() + y.area() }
fun Shape.info(): String = if (this is Sq && a > 1) "sq $a ${grow().area()}" else if (this is Two) x.info() + y.info() + area() else "other"
open class Base { var n = 1; open fun hi() = "base"; fun test(): String { if (this is Kid && extra > 2) { n += extra; extra++; return hi() + only() + n + extra }; return hi() } }
class Kid(var extra: Int) : Base() { override fun hi() = "kid"; fun only() = "!" }
fun Any.len(): Int = if (this is String) length else if (this is Int) this + 1 else 0
fun main() {
    val e = Expr.Add(Expr.Num(2), Expr.Neg(Expr.Add(Expr.Num(5), Expr.Zero)))
    println("${e.eval()} ${e.show()} ${e.size()} ${e.name} ${e.kids()} ${e.r.kids()} ${e.r.name}")
    println("${Expr.Num(4).twice()} ${e.twice()}")
    println(Two(Sq(1), Sq(3)).info())
    println(Kid(3).test() + Kid(1).test() + Base().test())
    println(listOf("abc".len(), 5.len(), 2.0.len()))
}
