// `x is Comparable<*>` holds for numbers, strings, characters, booleans, enum entries and classes that implement it.
class Version(val n: Int) : Comparable<Version> { override fun compareTo(other: Version) = n - other.n }
open class Base
class Ranked(val r: Int) : Base(), Comparable<Ranked> { override fun compareTo(other: Ranked) = r - other.r }
enum class Level { LOW, HIGH { override fun label() = "top" }; open fun label() = "level" }
class Plain
interface Marker
enum class Marked : Marker { ONE }
object Other : Marker

fun cmp(x: Any?): Boolean = x is Comparable<*>
fun orNull(x: Any?): Boolean = x is Comparable<*>?
fun <T> generic(x: T): Boolean = x is Comparable<*>
fun kind(x: Any?): String = when (x) {
    null -> "null"
    !is Comparable<*> -> "no"
    is String -> "text"
    is Comparable<*> -> "yes"
    else -> "other"
}

fun main() {
    println("${1 is Comparable<*>} ${2L is Comparable<*>} ${1.5 is Comparable<*>} ${1.5f is Comparable<*>} ${'c' is Comparable<*>}")
    println("${true is Comparable<*>} ${"s" is Comparable<*>} ${3u is Comparable<*>} ${1.toByte() is Comparable<*>} ${1 !is Comparable<*>}")
    println(listOf(1, 2L, 1.5, 1.5f, 'c', true, "s", 3u, 4uL, 1.toByte()).map { cmp(it) })
    println("${cmp(Version(1))} ${cmp(Ranked(1))} ${cmp(Level.LOW)} ${cmp(Level.HIGH)} ${cmp(Marked.ONE)}")
    println("${cmp(Plain())} ${cmp(Base())} ${cmp(Other)} ${cmp(listOf(1))} ${cmp(1 to 2)} ${cmp(intArrayOf(1))} ${cmp(null)}")
    println("${orNull(null)} ${orNull(1)} ${orNull(Plain())}")
    println("${generic(1)} ${generic("s")} ${generic(Version(2))} ${generic(Plain())} ${generic(Level.LOW)}")

    val some: Int? = 5
    val none: Int? = null
    val text: String? = null
    println("${some is Comparable<*>} ${none is Comparable<*>} ${text is Comparable<*>} ${text is Comparable<*>?}")
    val bases = listOf(Base(), Ranked(2))
    println(bases.map { it is Comparable<*> })
    val marks = listOf<Marker>(Marked.ONE, Other)
    println(marks.map { it is Comparable<*> })
    println(Level.HIGH is Comparable<*>)
    println(listOf(null, 1, "s", Plain(), Version(3)).map { kind(it) })
}
