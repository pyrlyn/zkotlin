interface Titled { val title: String get() = "T"; fun ping() = "ping" }
open class Base(val name: String) : Titled { fun hi() = "hi $name"; var count = 0; private set
    fun bump() { count++ } }
class Outer(name: String) : Base(name) {
    val own = 7
    inner class Part { fun show() = "$name $title $own ${hi()} ${ping()} $count"; fun go() { bump() } }
    inner class Named(val name: String) { fun show() = "$name of ${this@Outer.name}" }
}
class Other(val name: String) { inner class Sub : Base("inherited") { fun show() = name + hi() } }
fun main() {
    val o = Outer("rex"); val p = o.Part(); p.go(); p.go()
    println(p.show()); println(o.Named("tail").show()); println(Other("outer").Sub().show())
}
