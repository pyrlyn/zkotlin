// The shortest cycle: an object that refers to itself.
class Loop(val id: Int) {
    var me: Loop? = null
}

fun main() {
    val a = Loop(1)
    a.me = a
    val b = Loop(2)
    println(a.id + b.id)
}
