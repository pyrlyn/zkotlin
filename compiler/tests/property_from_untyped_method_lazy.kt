// A lazy property initialized by a call of a method without a declared result type. The lambda holds the object that stores it.
class Late { val p by lazy { calc() }; fun calc() = 5 }

fun main() {
    println(Late().p + 1)
}
