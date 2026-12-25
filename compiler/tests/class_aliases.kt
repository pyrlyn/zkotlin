// Constructors through type aliases, exceptions as values, `when` of a nullable sealed, enum or Boolean subject
// matrices, ranges, bit operations, number formats
typealias Row1 = DoubleArray
class Matrix1(val rows: Int, val cols: Int, init: (Int, Int) -> Double = { _, _ -> 0.0 }) { private val d = Array(rows) { r -> Row1(cols) { c -> init(r, c) } }
  operator fun get(r: Int, c: Int) = d[r][c]; operator fun set(r: Int, c: Int, v: Double) { d[r][c] = v }
  operator fun times(o: Matrix1): Matrix1 { require(cols == o.rows) { "$cols != ${o.rows}" }; return Matrix1(rows, o.cols) { r, c -> (0 until cols).sumOf { this[r, it] * o[it, c] } } }
  fun transposed() = Matrix1(cols, rows) { r, c -> this[c, r] }; override fun equals(other: Any?) = other is Matrix1 && rows == other.rows && cols == other.cols && d.indices.all { d[it].contentEquals(other.d[it]) }; override fun hashCode() = d.contentDeepHashCode()
  override fun toString() = d.joinToString("\n") { r -> r.joinToString(" ") { "%6.2f".format(it) } }
  companion object { fun identity(n: Int) = Matrix1(n, n) { r, c -> if (r == c) 1.0 else 0.0 } } }
fun Int.bits() = toString(2).padStart(8, '0'); fun gray1(n: Int) = n xor (n shr 1)
fun main1() { val m = Matrix1(2, 3) { r, c -> r * 3 + c + 0.5 }; println(m); println(m * m.transposed()); println(m * Matrix1.identity(3) == m); println(m.transposed() == m); m[0, 0] += 10.0; m[1, 2] *= 2.0; println(m); println(runCatching { m * m }.exceptionOrNull()?.message)
  println((0..7).map { gray1(it).bits().takeLast(3) }); println(Int.MAX_VALUE + 1); println(-17 / 5); println(-17 % 5); println((-17).mod(5)); println((-17).floorDiv(5)); println(0b1011.countOneBits()); println(1 shl 33); println(-1 ushr 28); println(0xFF.inv() and 0xFFFF); println(5.0 / 3); println(5f / 3); println(1e10); println(1.0E-5); println(100.0); println(123456789.123); println(0.1 + 0.2); println(1.0f * 0.1f); println(Double.MAX_VALUE); println((3.7).toInt()); println((-3.7).toInt()); println(3.5.let { kotlin.math.round(it) }); println(kotlin.math.round(2.5)); println(Long.MIN_VALUE); println('a' + 1); println('z' - 'a'); println(('a'..'e' step 2).toList()); println((10 downTo 1 step 3).toList()); println(255.toString(16).uppercase()); println("ff".toInt(16)); println("%05d|%-5s|%+d|%x|%e".format(42, "ab", 7, 255, 1234.5)) }
typealias Row2 = DoubleArray
typealias Ns2 = ArrayList<Int>
typealias SB2 = StringBuilder
typealias Im2 = IntArray
typealias Err2 = IllegalStateException
fun main2() { val r = Row2(2) { it + 0.5 }; println(r.toList()); println(Row2(2).size); val n = Ns2(); n.add(1); println(n); val s = SB2("x"); s.append(1); println(s); println(Im2(3) { it }.sum()); println(Err2("e").message) }
sealed interface Tok3 { data class Op(val c: Char) : Tok3; data object LP : Tok3; data object RP : Tok3 }
sealed class Ex3 { class V(val n: Int) : Ex3(); class U(val e: Ex3) : Ex3() }
fun f3(t: Tok3?): Ex3 = when (t) { Tok3.LP -> Ex3.V(1); is Tok3.Op -> if (t.c == '-') Ex3.V(2) else throw IllegalArgumentException("u"); null -> throw IllegalArgumentException("end"); Tok3.RP -> throw IllegalArgumentException("x") }
fun g3(t: Tok3?): Ex3 = when (t) { null -> Ex3.V(3); Tok3.LP, Tok3.RP -> Ex3.V(1); is Tok3.Op -> Ex3.V(2) }
fun main3() { println((f3(Tok3.LP) as Ex3.V).n); println((f3(Tok3.Op('-')) as Ex3.V).n); println((g3(null) as Ex3.V).n); println((g3(Tok3.RP) as Ex3.V).n) }
enum class E4 { A, B }
fun f4(b: Boolean?): Int = when (b) { true -> 1; false -> 2; null -> 3 }
fun f24(b: Boolean?): Int = when (b) { null -> 3; true -> 1; false -> 2 }
fun g4(e: E4?): Int = when (e) { null -> 3; E4.A -> 1; E4.B -> 2 }
fun g24(e: E4?): Int = when (e) { E4.A -> 1; E4.B -> 2; null -> 3 }
fun main4() { println(listOf(true, false, null).map { f4(it) + f24(it) * 10 }); println(listOf(E4.A, E4.B, null).map { g4(it) + g24(it) * 10 }) }
typealias Err5 = IllegalStateException
fun f5(e: IllegalStateException) = e.message
fun main5() { val e = IllegalArgumentException("m"); println(e.message); println(Err5("x").message); println(f5(Err5("y"))); println(listOf(RuntimeException("r")).map { it.message }); println(e) }

fun main() { main1(); main2(); main3(); main4(); main5() }
