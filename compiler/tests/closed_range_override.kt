// A class can replace `contains` and `isEmpty` of `ClosedRange`, also when it is used as the interface.
class Level(val n: Int) : Comparable<Level> {
    override fun compareTo(other: Level): Int = n.compareTo(other.n)
}

class Only42(override val start: Level, override val endInclusive: Level) : ClosedRange<Level> {
    override fun contains(value: Level): Boolean = value.n == 42
    override fun isEmpty(): Boolean = false
}

class Plain(override val start: Level, override val endInclusive: Level) : ClosedRange<Level>

open class Upward<T : Comparable<T>>(override val start: T, override val endInclusive: T) : ClosedRange<T>
class Steps(first: Level, last: Level) : Upward<Level>(first, last) {
    override fun contains(value: Level): Boolean = super.contains(value) && value.n % 2 == 0
}

operator fun Level.rangeTo(other: Level): ClosedRange<Level> = Only42(this, other)

fun check(r: ClosedRange<Level>) = println("${Level(42) in r} ${Level(2) in r} ${r.isEmpty()}")

fun main() {
    println(Level(42) in Level(1)..Level(2))
    println(Level(2) in Level(1)..Level(3))
    check(Only42(Level(3), Level(1)))
    check(Plain(Level(1), Level(3)))
    check(Plain(Level(3), Level(1)))
    check(Upward(Level(1), Level(3)))
    check(Steps(Level(1), Level(50)))
    check(Steps(Level(3), Level(5)))
    val ints: ClosedRange<Int> = 1..5
    println("${3 in ints} ${6 in ints} ${ints.isEmpty()}")
    val doubles: ClosedRange<Double> = 0.0..1.0
    println("${-0.0 in doubles} ${Double.NaN in doubles} ${doubles.isEmpty()}")
}
