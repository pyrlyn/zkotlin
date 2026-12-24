// kotlin.random: a seed gives the same numbers as in Kotlin; results of the default generator are only checked for their range.
import kotlin.random.*

class Fixed : Random() { override fun nextBits(bitCount: Int) = 5 and ((1 shl bitCount) - 1) }
fun roll(r: Random = Random.Default) = r.nextInt(1, 7)
fun roll2(r: Random = Random) = r.nextInt(1, 7) in 1..6
private fun part0() {
    val r = Random(42); println(r.nextInt()); println(r.nextInt(10)); println(r.nextInt(5, 9)); println(r.nextInt(16)); println(r.nextInt(1..6)); println(r.nextInt(Int.MIN_VALUE, Int.MAX_VALUE))
    println(r.nextLong()); println(r.nextLong(1000L)); println(r.nextLong(5L, 1L shl 40)); println(r.nextLong(0L, 1L shl 35)); println(r.nextLong(0L, 1L shl 32)); println(r.nextLong(Long.MIN_VALUE, Long.MAX_VALUE)); println(r.nextLong(1L..3L))
    println(r.nextBoolean()); println(r.nextDouble()); println(r.nextDouble(5.0)); println(r.nextDouble(-1.0, 1.0)); println(r.nextFloat()); println(r.nextBytes(7).toList()); println(r.nextBits(0)); println(r.nextBits(3))
    val s = Random(-7L); println(s.nextInt()); println(Random(1234567890123L).nextInt(100))
    println(listOf(1, 2, 3, 4, 5, 6).shuffled(Random(1))); println(listOf("a", "b", "c").random(Random(3))); println((1..100).random(Random(9)))
    val m = mutableListOf(1, 2, 3, 4); m.shuffle(Random(5)); println(m)
    println(Fixed().nextInt()); println(Fixed().nextInt(8)); println(roll() in 1..6); println(roll2()); println(Random.nextInt(3) in 0..2); println(Random.nextDouble() < 1.0)
    try { r.nextInt(5, 5) } catch (e: IllegalArgumentException) { println(e.message) }
    try { r.nextDouble(1.0, 0.5) } catch (e: IllegalArgumentException) { println(e.message) }
    val d: Random = Random; println(d.nextInt(1))
}

class Dice(private val rng: Random = Random.Default) { fun roll() = rng.nextInt(1..6) }
private fun part1() {
    val r = Random(7)
    println(listOf(3, 1, 2).shuffled().sorted()); println((1..5).shuffled(r)); println(setOf(1, 2, 3).random(r)); println("hello".random(r)); println(arrayOf("x", "y").random(r)); println(intArrayOf(5, 6, 7).random(r))
    println(('a'..'z').random(r)); println((1L..9L).random(r)); println((5..3).randomOrNull(r)); println((1..3).random() in 1..3); println(Dice().roll() in 1..6); println(Dice(Random(2)).roll())
    println(kotlin.random.Random.nextInt(1)); println(List(5) { r.nextInt(0, 100) }); val m = mutableListOf("a", "b", "c", "d"); m.shuffle(r); println(m)
    try { emptyList<Int>().random() } catch (e: NoSuchElementException) { println(e.message) }
    val fixed = object : Random() { override fun nextBits(bitCount: Int) = 1; override fun nextInt() = 77 }; println(fixed.nextInt()); println(fixed.nextInt(50)); println(fixed.nextBoolean())
}

object Cfg { val seed = 3; fun make() = Random(seed) }
class Game(seed: Long) { private val rnd = Random(seed); val deck = (1..10).toList().shuffled(rnd); fun next(random: Random = rnd) = random.nextInt(100) }
fun <T> pick(xs: List<T>, random: Random) = xs[random.nextInt(xs.size)]
private fun part2() { println(Cfg.make().nextInt(10)); val g = Game(11L); println(g.deck); println(g.next()); println(pick(listOf("p", "q", "r"), Random(5)))
    val a = arrayOf(1, 2, 3, 4); a.shuffle(Random(1)); println(a.toList()); val b = intArrayOf(1, 2, 3, 4); b.shuffle(Random(1)); println(b.toList()); println(Random(1).nextUInt()); println(Random(1).nextULong()); println(listOf<Int>().randomOrNull()) }

private fun part3() {
    for (x in listOf(1.5, -0.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MAX_VALUE, Double.MIN_VALUE)) println("$x ${x.isNaN()} ${x.isInfinite()} ${x.isFinite()} ${x.toBits()} ${Double.fromBits(x.toRawBits())}")
    val f = 2.5f; println("${f.isNaN()} ${f.toBits()} ${f.toRawBits()} ${Float.fromBits(1078530011)} ${(0f / 0f).toBits()} ${(1f / 0f).isInfinite()} ${(1f / 0f).isFinite()}")
}

fun main() { part0(); part1(); part2(); part3() }
