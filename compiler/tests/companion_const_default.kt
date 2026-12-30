open class Label(val text: String = FALLBACK) {
    companion object : Label() {
        const val FALLBACK = "default"
    }
}

fun main() {
    println(Label.text)
    println(Label().text)
    println(Label("given").text)
}
