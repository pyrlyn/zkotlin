// A `}` inside a nested block comment must not end the template.
fun main() {
    println("${/* outer /* inner */ } */ 4}")
}
