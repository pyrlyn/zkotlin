// `super.f()` and `super<I>.f()` that call a default method or property of an interface.
interface A { fun f() = "A"; val tag: String get() = "a"; fun g(x: Int): Int = x + 1 }
interface B { fun f() = "B"; fun <T> h(x: T): List<T> = listOf(x) }
interface D : A { override fun f(): String = super.f() + "D"; override val tag: String get() = super.tag + "d" }
interface G<T> { val v: T; fun show(p: String): String = p + v }
open class Base { open fun k() = "base"; open fun f() = "basef" }
class AB : A, B {
    override fun f() = super<A>.f() + super<B>.f()
    override fun g(x: Int) = super.g(x) * 2
    override fun <T> h(x: T): List<T> = super.h(x) + super.h(x)
}
class E : D { override fun f() = super.f() + "E"; override val tag get() = super.tag + "e" }
class F : Base(), D {
    override fun f() = super<Base>.f() + super<D>.f() + super.k()
    override fun k() = super.k() + "F"
}
class H(override val v: Int) : G<Int> { override fun show(p: String) = "<" + super.show(p) + ">" }
class I : D
open class J : A { override fun f() = "J" + super.f() }
class K : J() {
    override fun f() = "K" + super.f()
    override fun g(x: Int) = super.g(x) + 100
    fun m() = listOf(1, 2).map { super.g(it) }
}

fun main() {
    val ab = AB()
    println(ab.f()); println(ab.g(3)); println(ab.h("x"))
    println(E().f()); println(E().tag)
    println(F().f()); println(F().k()); println(H(5).show("p"))
    println(I().f()); println(I().tag)
    println(K().f()); println(K().g(1)); println(K().m())
    val all: List<A> = listOf(ab, E(), I(), K())
    println(all.map { it.f() })
}
