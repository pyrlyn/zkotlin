// The loop variable of `for` can have a declared type: a supertype, the nullable type or the element type itself.
interface Shape { fun area(): Int }
class Square(val a: Int) : Shape { override fun area() = a * a }
class Rect(val a: Int, val b: Int) : Shape { override fun area() = a * b }

class Countdown(private val from: Int) {
    operator fun iterator() = object : Iterator<Int> {
        private var n = from
        override fun hasNext() = n > 0
        override fun next() = n--
    }
}

fun show(x: Any?): String = when (x) { null -> "null"; is Int -> "Int $x"; is Char -> "Char $x"; is String -> "String $x"; else -> "other" }

fun <T> join(xs: List<T>): String {
    val sb = StringBuilder()
    for (x: T in xs) sb.append(x.toString()).append(';')
    return sb.toString()
}

fun total(squares: List<Square>): Int {
    var sum = 0
    for (s: Shape in squares) sum += s.area()
    return sum
}

fun main() {
    // Ranges and progressions, boxed by the declared type.
    for (i: Int in 1..3) print("$i ")
    for (i: Int? in 3 downTo 1) print("${i?.plus(10)} ")
    for (i: Any in 0 until 6 step 2) print("${show(i)} ")
    for (i: Long? in 1L..2L) print("${i == 2L} ")
    println()
    val range = 5..7
    for (i: Int? in range) print("$i ")
    for (u: UInt? in 1u..2u) print("$u ")
    for (c: Char? in 'a'..'c') print("$c ")
    println()

    // Arrays, strings and collections.
    for (x: Any in intArrayOf(4, 5)) print("${show(x)} ")
    for (i: Int? in arrayOf("p", "q").indices) print("$i ")
    for (c: Any? in "xy") print("${show(c)} ")
    for (s: String? in listOf("one", null, "two")) print("${s?.length} ")
    println()
    println(total(listOf(Square(2), Square(3))))
    for (s: Shape in listOf(Square(1), Rect(2, 3))) print("${s.area()} ")
    for (e: Map.Entry<String, Int> in mapOf("k" to 1, "l" to 2)) print("${e.key}=${e.value} ")
    for (i: Any in Countdown(2)) print("${show(i)} ")
    for (f: (Int) -> Int in listOf<(Int) -> Int>({ it + 1 }, { it * 5 })) print("${f(4)} ")
    println()
    println(join(listOf(1, 2)) + join(listOf("a", "b")))

    // The type does not change labels, shadowing or what a lambda captures.
    outer@ for (i: Int? in 1..3) {
        for (j: Int? in 1..3) {
            if (j == 2) continue@outer
            if (i == 3) break@outer
            print("$i$j ")
        }
    }
    val later = ArrayList<() -> Any?>()
    for (i: Any? in 1..3) later.add { i }
    for (f: () -> Any? in later) print("${f()} ")
    for (i: Int in 1..2) { val i = "s$i"; print("$i ") }
    val i = 9
    for (i: Int? in 1..1) print("$i ")
    println(i)
}
