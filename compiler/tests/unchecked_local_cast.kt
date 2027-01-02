@Suppress("UNCHECKED_CAST")
fun <T> text(value: Any?): String {
    val direct = value as T
    val safe = value as? T
    return direct.toString() + "/" + safe.toString()
}

fun main() {
    println(text<String>(42))
    println(text<String>("value"))
    println(text<String>(null))
}
