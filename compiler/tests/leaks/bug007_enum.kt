// An enum initializer can assign a top-level reference before its own initializer runs.
var trace = ""

enum class Phase {
    FIRST;
    init { trace += "enum" }
    object Nested {
        init { trace += "nested" }
    }
}

fun main() {
    Phase.Nested
    println(trace)
}
