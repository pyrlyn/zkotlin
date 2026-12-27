import kotlin.math.pow

fun Int.pow() = this * this

class Counter {
    var value: Int by kotlin.properties.Delegates.observable(1) { property, old, new -> println("${property.name}: $old -> $new") }
}

fun capitalized(text: String) = text[0].uppercaseChar() + text.drop(1)

fun main() {
    println(5.pow()); println(2.0.pow(10)); println(2.0.pow(0.5))
    println(capitalized("word")); println('a' + "b" + 'c'); println('a' + 1)
    val c = Counter(); c.value = 4; c.value += 1
}
