interface I { fun ff(): String }
interface J { fun gg(): Int }
class A : I, J { override fun ff() = "A"; override fun gg() = 1 }
class B : J, I { override fun ff() = "B"; override fun gg() = 2 }
fun pick(b: Boolean): String { val v = if (b) A() else B(); return v.ff() + v.gg() }
fun f(i: I) = i.ff()
fun main() { println(pick(true)); println(pick(false)); val w = if (pick(true) == "x") A() else B(); println(f(w)); println(w is J); more() }
interface D { val name: String; fun hi() = "hi $name" }
interface Sz { val size: Int get() = name2.length; val name2: String }
data class X(override val name: String) : D, Sz { override val name2 = "x$name" }
class Y : Sz, D { override val name = "y"; override val name2 = "yy"; override fun hi() = "yo" }
fun more() { for (k in 0..2) { val j = when (k) { 0 -> X("q"); 1 -> Y(); else -> X("z") }; println(j.hi() + j.size + j.name); println(f2(j)) }; println(listOf(X("a"), Y()).map { it.hi() + it.size }) }
fun f2(s: Sz) = s.name2
