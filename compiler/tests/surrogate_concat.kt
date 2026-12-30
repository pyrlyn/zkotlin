fun join(s: String): String = "\ud83c" + s + "\udf09"
fun high(): String = "\ud83c"
fun low(): String = "\udf09"
fun main() {
    println(join("") == "🌉")
    println(join("x") == "🌉")
    val l = low()
    println("a" + high() + l + "b")
    println(high() + low() + high() + low())
}
