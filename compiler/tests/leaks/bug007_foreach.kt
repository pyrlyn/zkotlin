// A non-local return bypasses the normal end of the inlined forEach loop.
fun pick(): String {
    listOf("first", "second").forEach { value ->
        repeat(1) {
            return value
        }
    }
    return "missing"
}

fun main() {
    println(pick())
}
