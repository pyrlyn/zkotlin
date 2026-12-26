open class B(private val x: Int) { private val t = "bt"; fun show() = "$x $t" }
class D(val x: Int) : B(x * 2) { val t = "dt"; fun mine() = "$x $t" }
open class G { private val x: Int get() = 1; fun show() = x }
class H : G() { val x = 2 }
fun main() { val d = D(4); println(d.show()); println(d.mine()); println(d.x); println(d.t); val h = H(); println(h.show()); println(h.x) }
