class Holder {
    fun touch() { println("touched") }
}
fun probe(h: Holder?) {
    val result = h?.touch()
    println(result == null)
}
fun main() {
    probe(null)
    probe(Holder())
}
