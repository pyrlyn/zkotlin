class Box

fun probe(s: String?) {
    println(s is Nothing?)
    println(s is String?)
}

fun main() {
    val n = null
    println(n is Box?)
    println(n !is Box)
    probe(null)
    probe("x")
}
