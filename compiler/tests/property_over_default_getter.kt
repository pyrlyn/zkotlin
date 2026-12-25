interface I { val y: Int get() = 1; val z: String get() = "i" }
class D : I { override val y = 2 }
open class B : I { fun show() = "$y $z" }
class E : B() { override val y = 3; override val z = "e" }
class F(override val y: Int) : B()
fun main() { val i: I = D(); println(i.y); println(E().show()); println(F(8).show()); println(B().show()); val k: I = F(9); println(k.y) }
