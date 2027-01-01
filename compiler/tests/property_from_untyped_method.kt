// Properties initialized by a call of a method without a declared result type, which may use other such properties.
class Name { val length = text().length; fun text() = "name" }
class Cell<T> { var v: T? = null; fun consume(t: T) { v = t } }
fun <T> build(f: Cell<T>.() -> Unit): Cell<T> { val c = Cell<T>(); c.f(); return c }
class Built { fun cell() = build { consume("x") }; val cell = cell() }
class Chain { val q = k(); val p = a(1); fun a(x: Int) = b(x) + 1; fun b(x: Int) = q * x; fun k() = 3 }
fun top(x: Int) = listOf(x, 2)
val global = top(1)
object Other { fun size() = top(4).size }
class Uses { val e = top(3); val f = Other.size() }
class Ext(val d: Uses) { val z = d.more() }
fun Uses.more() = f + 1
open class Base { open fun n() = "base"; val p = n() }
class Derived : Base() { override fun n() = "derived"; val q = super.n(); val r = this.n() }
class Generic<T>(val x: T) { fun get() = x; val p = get(); val l = listOf(get()) }
class Made(val x: Int) { fun next() = Made(x + 1); val s = text(); fun text() = "made $x"; companion object { val c = make(); fun make() = 42 } }
class Late { val p by lazy { calc() }; fun calc() = 5; val o = Made(1).next().s; val w = half().value(); fun half() = Half() }
class Half { fun value() = 7.5 }

fun main() {
    println(Name().length)
    println(Built().cell.v)
    println(Chain().p)
    println(global)
    println(Uses().e)
    println(Ext(Uses()).z)
    println(Derived().p + " " + Derived().q + " " + Derived().r)
    println(Generic(3).p + 1)
    println(Generic("a").l)
    println(Made.c)
    println(Late().p)
    println(Late().o)
    println(Late().w)
}
