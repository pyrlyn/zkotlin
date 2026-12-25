// Lists, sets and maps of values of different types take their common type, or the expected one.
sealed interface Shape { val area: Int }
data class Circle(val r: Int) : Shape { override val area: Int get() = 3 * r * r }
data class Square(val a: Int) : Shape { override val area: Int get() = a * a }
object Empty : Shape { override val area: Int get() = 0; override fun toString() = "Empty" }
open class Animal(val name: String) { open fun say() = "..." }
class Dog : Animal("dog") { override fun say() = "woof" }
class Cat : Animal("cat") { override fun say() = "meow" }

fun total(shapes: List<Shape>): Int { var s = 0; for (x in shapes) s += x.area; return s }
fun names(m: Map<String, Shape>): String { var s = ""; for ((k, v) in m) s += k + v.area + ";"; return s }
fun show(xs: List<Any?>) { for (x in xs) print("" + x + " "); println() }
fun shapes(): List<Shape> = listOf(Square(2), Empty)
class Zoo(val animals: List<Animal>)

fun main() {
    val mixed = listOf(1, "two", 3.5, 'c', true, 6L)
    println(mixed); println(mixed.size); println(mixed[1] == "two"); println("two" in mixed)
    for (x in mixed) print(when (x) { is Int -> "int "; is String -> "str "; is Double -> "dbl "; else -> "? " }); println()
    val s = listOf(Circle(1), Square(2), Empty); println(s); println(total(s)); println(s[0].area)
    println(total(listOf(Circle(1)))); println(total(listOf(Circle(1), Square(3)))); println(total(shapes()))
    val circles = listOf(Circle(1), Circle(2)); println(total(circles))
    val a = listOf(Dog(), Cat()); for (x in a) print(x.name + ":" + x.say() + " "); println()
    println(Zoo(listOf(Dog())).animals[0].say())
    val m = mapOf("a" to 1, "b" to "x", "c" to null); println(m); println(m["b"])
    println(names(mapOf("c" to Circle(1), "s" to Square(2)))); println(names(mapOf("c" to Circle(2))))
    val any: Map<String, Any> = mapOf("n" to 1); println(any)
    val l: List<Any> = listOf(1, 2); println(l); show(listOf(1, null, "z")); show(listOf("only"))
    val n = listOf(1, null, 3); println(n); var sum = 0; for (x in n) sum += x ?: 0; println(sum)
    val nn = listOf(null, "a"); println(nn); val na = listOf(null, Circle(4)); println(na[1]?.r)
    println(listOf(1.5, 1)); println(listOf(1L, 2)); println(listOf(1, 2L, -3))
    val longs: List<Long> = listOf(1, 2); println(longs[0] + 3000000000L)
    val fs: List<(Int) -> Int> = listOf({ it + 1 }, { it * 2 }); println(fs[1](21))
    val nested: List<List<Shape>> = listOf(listOf(Circle(1)), listOf(Empty, Square(1))); println(nested); println(total(nested[1]))
    val ml = mutableListOf<Shape>(Circle(1)); ml.add(Empty); println(ml)
    val st = setOf(1, "a", 1); println(st); println(setOf(Circle(1), Square(1), Circle(1)).size)
    val arr = arrayOf<Any>(1, "b"); println(arr.size); println(arr[1])
}
