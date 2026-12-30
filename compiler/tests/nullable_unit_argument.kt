fun missing(x: Unit?): Boolean = x == null

fun main() {
    val none: () -> Unit? = { null }
    println(missing(none()))
    println(missing(Unit))
    println(missing(null))
}
