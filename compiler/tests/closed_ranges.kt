// Ranges of values that are not iterated, `ClosedRange` as a type, and classes that implement it.
data class Version(val major: Int, val minor: Int) : Comparable<Version> {
    override fun compareTo(other: Version) = compareValuesBy(this, other, Version::major, Version::minor)
}
data class Day(val n: Int) : Comparable<Day> {
    override fun compareTo(other: Day) = n - other.n
    fun next() = Day(n + 1)
}
class Days(override val start: Day, override val endInclusive: Day) : ClosedRange<Day>, Iterable<Day> {
    override fun iterator(): Iterator<Day> = object : Iterator<Day> {
        var c = start
        override fun hasNext() = c <= endInclusive
        override fun next(): Day { val r = c; c = c.next(); return r }
    }
}
operator fun Day.rangeTo(last: Day) = Days(this, last)
class Clamp<T : Comparable<T>>(val range: ClosedRange<T>) {
    fun of(v: T): T = v.coerceIn(range)
    fun has(v: T) = v in range
}
fun <T : Comparable<T>> overlap(a: ClosedRange<T>, b: ClosedRange<T>) = a.start <= b.endInclusive && b.start <= a.endInclusive
fun width(r: ClosedFloatingPointRange<Double>) = r.endInclusive - r.start

fun main() {
    val unit = 0.0..1.0
    println(unit); println(0.5 in unit); println(1.5 !in 0.0..1.0); println(1.5f in 0f..2f); println(width(unit))
    println(Double.NaN in unit); println((0.0..Double.NaN).isEmpty()); println((2.0..1.0).isEmpty())
    val letters = "a".."f"
    println("c" in letters); println("z" in letters); println(letters.isEmpty())
    when (0.7) { in 0.0..0.5 -> println("low"); in 0.5..1.0 -> println("high") }
    when ("cat") { in "a".."b" -> println("ab"); in "c".."d" -> println("cd") }
    val versions = Version(1, 0)..Version(2, 0)
    println(Version(1, 5) in versions); println(Version(2, 1) in versions); println(versions)
    for (d in Day(1)..Day(3)) print("$d ")
    println()
    println(Day(2) in Day(1)..Day(3)); println((Day(3)..Day(1)).isEmpty()); println(Day(2).coerceIn(Day(3)..Day(4)))
    val clamp = Clamp(0..10)
    println(clamp.of(42)); println(clamp.has(3)); println(Clamp("b".."d").of("z")); println(Clamp(unit).of(-1.0))
    println(overlap(1..3, 3..5)); println(overlap("a".."b", "c".."d"))
    val ranges = listOf<ClosedRange<Int>>(1..2, 5..6)
    println(ranges.any { 5 in it }); println(ranges)
    println(300.coerceIn(0..255)); println(2.5.coerceIn(unit)); println('c'.coerceIn('d'..'f')); println(3u.coerceIn(5u..6u))
    try { 1.0.coerceIn(2.0..1.0) } catch (e: IllegalArgumentException) { println(e.message) }
}
