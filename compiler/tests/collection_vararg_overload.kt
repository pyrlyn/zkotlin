class Picker<T> {
    fun first(vararg xs: T) = "all"
    fun first(xs: Iterable<T>) = "elements"
    fun second(xs: Any) = "any"
    fun second(vararg xs: Collection<T>) = "collections"
    fun third(vararg xs: Collection<String>) = "strings"
    fun third(xs: Collection<T>) = "wider"
}

fun main() {
    val picker = Picker<Any?>()
    println(picker.first(listOf("a")))
    println(picker.second(listOf("a")))
    println(picker.third(listOf("a")))
}
