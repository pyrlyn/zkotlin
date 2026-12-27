open class B { open var y: Int = 2; fun show() = y }
class D : B() { override var y: Int = 4 }
class E : B() { override var y: Int = 4; set(v) { field = v * 2 } }
fun main() { val b: B = D(); b.y = 9; println(b.show()); val e: B = E(); e.y = 3; println(e.show()); println(B().show()) }
