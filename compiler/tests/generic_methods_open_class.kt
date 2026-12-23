open class Shape(val name: String) {
    var calls = 0
    open fun area(): Int = 0
    fun <T> tagged(value: T, wrap: (T) -> String): String { calls++; return name + ":" + area() + ":" + wrap(value) }
}
open class Square(val side: Int) : Shape("square") {
    override fun area(): Int = side * side
    fun <T> twice(value: T): List<T> = listOf(value, value)
}
class Big(side: Int) : Square(side) { override fun area(): Int = super.area() * 10 }
abstract class Source { abstract fun text(): String; fun <R> use(f: (String) -> R): R = f(text()) }
class Word(val w: String) : Source() { override fun text(): String = w }

interface Bag { operator fun iterator(): BagIterator }
class BagIterator(var left: Int) { operator fun hasNext(): Boolean = left > 0; operator fun next(): Int = left-- }
class Three : Bag { override fun iterator(): BagIterator = BagIterator(3) }

fun main() {
    val shapes = listOf(Shape("point"), Square(2), Big(3))
    for (s in shapes) println(s.tagged(s.calls) { "n$it" } + " " + s.tagged("s") { it + it } + " " + s.calls)
    println(Big(1).twice("x").size + Square(1).twice(2)[1])
    val src: Source = Word("hello")
    println(src.use { it.length })
    println(src.use { it + "!" })
    val bag: Bag = Three()
    for (x in bag) print("$x ")
    println()
}
