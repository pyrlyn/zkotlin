// Members of an enum class used without its name, in the class, its companion and the bodies of its entries.
enum class Suit(val symbol: String) {
    CLUB("c"), HEART("h");

    fun next() = entries[(ordinal + 1) % entries.size]
    fun others() = values().filter { it != this }
    fun parse(name: String) = valueOf(name)
    // A nearer declaration wins over the member of the enum class.
    fun shadowed(HEART: Int): Int { val entries = listOf(1, 2, 3); return entries.size + HEART }

    companion object {
        val symbols = entries.map { it.symbol }
        fun of(symbol: String) = entries.first { it.symbol == symbol }
        fun first() = CLUB
    }
}

enum class Step(val weight: Int = 3, vararg val labels: String) {
    LOW { override fun next() = MID; override fun score() = LIMIT },
    MID(5, "mid", "middle") { override fun next() = HIGH; override fun score() = labels.size },
    HIGH(10) { override fun next() = this; override fun score() = known() };

    abstract fun next(): Step
    abstract fun score(): Int

    companion object {
        const val LIMIT = 9
        val byName = values().associateBy { it.name }
        fun known() = byName.size
    }
}

// The parameter, the local variable and the lambda parameter hide the companion's `max`.
open class Limits(val base: Int) {
    fun parameter(max: Int) = max + base
    fun local(): Int { val max = 7; return max }
    fun lambda() = listOf(5, 6).map { max -> max * 2 }
    fun companion() = max

    companion object { val max = 1; fun twice(x: Int) = x * 2 }
}
class Sub(base: Int) : Limits(base) { fun sum() = max + twice(base) }

fun main() {
    println("${Suit.CLUB.next()} ${Suit.HEART.others()} ${Suit.CLUB.parse("HEART")} ${Suit.CLUB.shadowed(4)}")
    println("${Suit.symbols} ${Suit.of("h")} ${Suit.first()}")
    println(Suit.valueOf("CLUB"))
    try { Suit.valueOf("SPADE") } catch (e: IllegalArgumentException) { println(e.message) }
    println(Step.values().map { "${it.next()} ${it.score()} ${it.weight}" })
    val limits = Limits(1)
    println("${limits.parameter(5)} ${limits.local()} ${limits.lambda()} ${limits.companion()} ${Sub(4).sum()}")
}
