fun classify(value: Any): String = when (value) {
    !is Float -> "other"
    0.0 -> "zero"
    else -> "float"
}

fun main() {
    println(classify(-0.0f))
    println(classify(0.0))
    println(classify(1.0f))
}
