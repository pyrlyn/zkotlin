package zkotlin

/** Ranges of values that are not iterated: `0.0..1.0`, `"a".."f"`, `Version(1, 0)..Version(2, 0)`. */
private const val CLOSED_RANGE = """
interface ClosedRange<T> {
    val start: T
    val endInclusive: T
}
fun <T> ClosedRange<T>.contains(value: T): Boolean = start <= value && value <= endInclusive
fun <T> ClosedRange<T>.isEmpty(): Boolean = !(start <= endInclusive)
class KxClosedRange<T>(override val start: T, override val endInclusive: T) : ClosedRange<T> {
    override fun toString(): String = "" + start + ".." + endInclusive
    override fun equals(other: Any?): Boolean = other is KxClosedRange<T> && (isEmpty() && other.isEmpty() || start == other.start && endInclusive == other.endInclusive)
    override fun hashCode(): Int = if (isEmpty()) -1 else 31 * start.hashCode() + endInclusive.hashCode()
}
fun <T> kt_rangeToO(a: T, b: T): ClosedRange<T> = KxClosedRange<T>(a, b)
"""

/** `coerceIn(range)` for the types without a progression, and for all types where [closedRanges] makes `IntRange` a `ClosedRange`. */
const val COERCE_CLOSED_RANGE = """
fun <T> T.kxa1_coerceIn(range: ClosedRange<T>): T { if (range.isEmpty()) throw IllegalArgumentException("Cannot coerce value to an empty range: " + range + "."); return if (this < range.start) range.start else if (this > range.endInclusive) range.endInclusive else this }
"""

private val PROGRESSION_CLASS = Regex("""class (\w+)(Range|Progression)\(.*\n""")

/** `equals` and `hashCode` for the classes of [progressions]: all empty ones are equal, and a range is no plain progression. */
private fun withEquality(progressions: String): String = PROGRESSION_CLASS.replace(progressions) { m ->
    val (element, kind) = m.destructured
    val hash = { v: String -> if (element.endsWith("Long")) "($v xor ($v shr 32)).toInt()" else if (element == "Char") "$v.code" else "$v.toInt()" }
    val range = kind == "Range"
    val ends = "31 * ${hash("first")} + ${hash("last")}"
    m.value +
        "    override fun equals(other: Any?): Boolean = other is $element$kind && (isEmpty() && other.isEmpty() || first == other.first && last == other.last" + (if (range) "" else " && step == other.step") + ")\n" +
        "    override fun hashCode(): Int = if (isEmpty()) -1 else " + (if (range) ends else "31 * ($ends) + " + if (element.endsWith("Long")) hash("step") else "step") + "\n"
}

private val CLOSED_RANGE_USE = Regex("""\bClosed(FloatingPoint)?Range\b""")
private val RANGE_CLASS = Regex("""class (\w+)Range\((start: (\w+), .*) \{\n((?: +override fun .*\n)*)( +)val start(.*)\n +val endInclusive""")

fun usesClosedRange(src: String): Boolean = CLOSED_RANGE_USE.containsMatchIn(src)

/**
 * [progressions] with `ClosedRange`. `IntRange` and the others implement it only in a program [src] that names the interface:
 * elsewhere nobody can see the difference, and the classes stay without virtual methods.
 */
fun closedRanges(src: String, any: Boolean, progressions: String): String {
    val classes = if (any) withEquality(progressions) else progressions
    // Without `Any` there is no `equals` to declare; comparing two ranges asks for it (NativeBackend.needRangeEquality).
    val closed = if (any) CLOSED_RANGE else CLOSED_RANGE.lines().filter { "override fun equals" !in it && "override fun hashCode" !in it }.joinToString("\n")
    if (!usesClosedRange(src)) return closed + classes
    return closed + RANGE_CLASS.replace(classes) { m ->
        val (name, head, element, methods, indent, init) = m.destructured
        "class ${name}Range($head, ClosedRange<$element> {\n$methods${indent}override val start$init\n${indent}override val endInclusive"
    }
}
