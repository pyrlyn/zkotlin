// The same shapes with the cycle taken apart before the last reference goes: nothing leaks.
class Loop(val id: Int) {
    var me: Loop? = null
}

class Button(val label: String) {
    var clicks = 0
    var onClick: (() -> Unit)? = null

    fun wire() { onClick = { clicks++ } }
    fun dispose() { onClick = null }
}

fun main() {
    val a = Loop(1)
    a.me = a
    println(a.me!!.id)
    a.me = null
    val b = Button("ok")
    b.wire()
    b.onClick?.invoke()
    b.dispose()
    println(b.label + " " + b.clicks)
}
