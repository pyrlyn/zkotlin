fun g(): () -> Unit = {}
fun main() { println(g() === g()) }
