// A generic call as the argument of another: the type parameters of both that an invariant type argument links take the
// bound of one of them where nothing else says what they are.
open class P { override fun toString() = "P" }
class Q : P()
class G<A, B>(val a: A? = null, val b: B? = null) { fun name() = "G($a, $b)" }
class H<A : Any, B>
class Owner<T> {
    fun <X> tie(g: G<X, T>): G<X, T> = g
}
fun <OT> build(f: Owner<OT>.() -> G<*, OT>): String = Owner<OT>().f().name()
fun <Y : Any> src(): G<Y, Int> { println("src"); return G() }
fun <Y : P> parents(): G<Y, Int> = G()
fun <Y> open(): G<Y, Int> = G()
fun <X> take(g: G<X, Int>): String = g.name()
fun <X : Any> same(g: G<X, Int>): G<X, Int> = g
fun <X> id(g: G<X, Int>): G<X, Int> = g
fun <X> two(g: G<X, Int>, h: G<X, Int>): String = g.name() + h.name()
fun <X> second(x: X, g: G<X, Int>): String = "$x " + g.name()
fun <X> each(g: G<X, Int>, f: (X?) -> String): String = f(g.a)
fun <X : Any> h2(g: H<X, Int>) = "h2"
fun <Y> noted(y: Y): G<Y, Int> { println("noted $y"); return G(y) }
fun main() {
    println(take(src()))
    println(take(parents()))
    println(same(open()).name())
    println(take(id(src())))
    println(take(id(same(G()))))
    val r: G<String, Int> = same(src())
    println(r.name())
    println(two(src(), src()))
    println(two(src(), G("s")))
    println(two(src(), noted("s")))
    println(two(G(), noted("t")))
    println(second(1, open()))
    println(each(parents()) { if (it == null) "none" else "some" })
    println(h2(H()))
    println(build { tie(src()) })
    println(build { tie(G(null, "b")) })
}
