// The expected type chooses the type arguments of a generic constructor: `Box<Int?>` from `Box(1)`.
interface Shape { val area: Int }
class Square(val side: Int) : Shape { override val area: Int get() = side * side }
class Box<T>(var value: T)
class Outer<T>(val inner: T)
fun <T> call(fn: () -> T) = fn()
fun show(b: Box<Int?>) = "box ${b.value}"
fun direct(n: Int): Box<Int?> = Box(n)
fun maybe(n: Int): Outer<Box<Int?>>? = if (n < 0) null else Outer(Box(n))

fun main() {
    val a: Box<Int?> = Box(1); println(a.value); a.value = null; println(a.value)
    println(show(Box(2))); println(show(call { Box(3) })); println(direct(4).value)
    println(maybe(-1) == null); println(maybe(5)!!.inner.value)
    val f: () -> Box<Int?> = { Box(6) }; println(f().value)
    val w: Box<Int?> = when (a.value) { null -> Box(7); else -> Box(null) }; println(w.value)
    val l: List<Box<Int?>> = listOf(Box(8), Box(null)); for (b in l) println(b.value)
    val s: Box<Shape> = Box(Square(3)); println(s.value.area)
    val n: Box<Long> = Box(9); println(n.value + 1L)
}
