// The extension of the most specific type is called
interface A1; interface B1 : A1; class C1 : B1
fun A1.f(x: Int) = "a$x"; fun B1.f(x: Int) = "b$x"
fun main1() { val b: B1 = C1(); val a: A1 = b; println(b.f(1)); println(a.f(1)); println(C1().f(2)); val r: (Int) -> String = b::f; println(r(3)); val q: B1.(Int) -> String = B1::f; println(b.q(4)); val s: (A1, Int) -> String = A1::f; println(s(b, 5)) }
interface A2; interface B2 : A2; open class C2 : B2; class D2 : C2(); class G2<T>(val v: T) : A2
fun A2.f(x: Int) = "a$x"; fun B2.f(x: Int) = "b$x"; fun D2.f(x: Int) = "d$x"
fun Any.who() = "any"; fun A2.who() = "A2"; fun D2.who() = "D2"; fun <T> T.id2() = "T"; fun C2.id2() = "C2"
val A2.p get() = "pa"; val C2.p get() = "pc"
operator fun A2.plus(x: Int) = "a+$x"; operator fun C2.plus(x: Int) = "c+$x"
fun main2() {
    val d = D2(); val c: C2 = d; val b: B2 = d; val a: A2 = d
    println(d.f(1) + c.f(2) + b.f(3) + a.f(4)); println(d.who() + c.who() + a.who() + 1.who() + "x".who() + G2(1).who()); println(d.id2() + a.id2() + 1.id2())
    println(d.p + c.p + b.p + a.p); println((d + 1) + (c + 2) + (a + 3))
    println(listOf<A2>(d, C2(), G2("x")).map { it.f(0) + it.who() }); println(listOf(d).map { it.f(0) })
    with(d) { println(f(5) + who()) }; println(d.run { f(6) })
}

fun main() { main1(); main2() }
