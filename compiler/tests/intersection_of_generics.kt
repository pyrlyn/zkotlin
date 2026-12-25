interface K { fun k() = 1 }
interface I : K { val i: Int }
interface J : K
class A(override val i: Int) : I { override fun k() = i }
class B : J
fun a(): I = A(5)
fun b(): J = B()
fun main() { val l = listOf(a(), b()); println(l.sumOf { it.k() }); val m = mapOf("a" to A(1), "b" to B()); println(m.values.map { it.k() }); val x = if (l.size > 1) a() else b(); println(x.k()) }
