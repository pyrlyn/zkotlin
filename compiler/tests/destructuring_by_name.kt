// Name-based destructuring (Kotlin 2.4: -Xname-based-destructuring=complete). The renamed entries of the short form
// make every short form of the file name-based.
class Plain(val first: String, val second: Int)

data class Point(val x: Int, var y: Int, val label: String?)

object Counter {
    var reads = 0
    val next: Int get() = ++reads
}

class Box<T>(val item: T, val spare: T?)

interface Shape { val area: Double }
class Square(val side: Double) : Shape { override val area: Double get() = side * side }

val String.half: Int get() = length / 2

fun shortForms(p: Plain): String {
    val (second) = p
    val (a = first, b = second) = p
    var (first, n = second) = p
    first += "!"
    n++
    return "$second $a $b $first $n"
}

fun fullForms(p: Plain): String {
    (val second, var start = first) = p
    start += "?"
    (
        val one = second,
        val two = second,
    ) = p
    return "$second $start ${one + two}"
}

fun positions(p: Point): String {
    val [a, b] = p
    [val c, var d] = p
    d += 10
    for ([i, s] in listOf("u", "v").withIndex()) d += i * s.length
    var [wide: Any, _] = p
    wide = "$wide!"
    return "$a $b $c $d $wide " + listOf(p).map { [u, _, w] -> "$u$w" }
}

fun typed(p: Point): String {
    val (any: Any = x, label: String?, y: Int) = p
    var (wide: Any = x) = p
    wide = "$wide and more"
    return "$any $label $y $wide"
}

fun area(s: Shape): String {
    val (area) = s
    if (s is Square) {
        val (side, whole = area) = s
        return "$area $side $whole"
    }
    return "$area"
}

fun main() {
    val p = Plain("one", 1)
    println(shortForms(p))
    println(fullForms(p))

    val q = Point(3, 4, null)
    println(positions(q))
    println(typed(q))
    // The names count, not the order of the constructor.
    val (y, x) = q
    println("$x $y")

    val (_ = next, seen = reads) = Counter
    (val _ = next) = Counter
    for ((_ = next) in listOf(Counter, Counter)) print("")
    listOf(Counter).forEach { (_ = next) -> print("") }
    println("$seen ${Counter.reads}")

    for ((value, index) in listOf("p", "q").withIndex()) print("$index$value ")
    for ((val i = index, val v = value) in arrayOf("p", "q").withIndex()) print("${v + i} ")
    for ((value: Char) in "ab".withIndex()) print("$value ")
    for ((key, v = value) in mapOf("k" to 1, "l" to 2)) print("$key=$v ")
    println()

    val points = listOf(Point(1, 2, "a"), Point(5, 6, null))
    println(points.map { (label, x) -> "$label$x" })
    println(points.sumOf { (val y, val left = x) -> y - left })
    println(points.fold(0) { sum, (y, left = x) -> sum + y * left })
    println(points.mapIndexed { i, (l = label) -> "$i:${l ?: "none"}" })
    println("in a template: ${points.map { (left = x) -> left }}")

    val (item, spare) = Box("s", null)
    val (number = item) = Box(7, 8)
    println("$item $spare ${number + 1}")
    println(area(Square(1.5)))
    val (length, h = half) = "sixsix"
    println("$length $h")
    val late = { val (y, x) = q; x * 10 + y }
    println(late())
}
