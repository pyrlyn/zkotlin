// startsWith(prefix, startIndex): an index outside the string is false, not an exception.
fun main() {
    val s = "hello world"
    println(s.startsWith("world", 6))
    println(s.startsWith("World", 6))
    println(s.startsWith("World", 6, ignoreCase = true))
    println(s.startsWith("lo", startIndex = 3))
    println(s.startsWith("hello", -1))
    println(s.startsWith("", 11))
    println(s.startsWith("", 12))
    println(s.startsWith("HE", ignoreCase = true))
    println(s.startsWith("HE", true))
}
