fun main() {
    val sb = StringBuilder()
    sb.append('\uD800')
    val text = sb.toString()
    val bytes = text.encodeToByteArray()
    println(text.length)
    println(text.hashCode())
    println(bytes[0].toInt())
    println(bytes[1].toInt())
    println(bytes[2].toInt())
    println("\uD800".length)
}
