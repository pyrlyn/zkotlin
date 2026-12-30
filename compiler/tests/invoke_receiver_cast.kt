operator fun String.invoke(x: Any) = "any"
operator fun String.invoke(x: String) = "string"
operator fun Any.invoke(x: String) = "original"

fun main() {
    val a: Any = "a"
    println((a as String)(a))
    val b: Any = "b"
    println((b as String).invoke(b))
    val c: Any = "c"
    println(c(c as String))
}
