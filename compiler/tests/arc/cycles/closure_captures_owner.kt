// A cycle the source does not spell out: the lambda stored in the object captures the object.
class Button(val label: String) {
    var clicks = 0
    var onClick: (() -> Unit)? = null

    fun wire() { onClick = { clicks++ } }
}

fun main() {
    val b = Button("ok")
    b.wire()
    b.onClick?.invoke()
    println(b.label + " " + b.clicks)
}
