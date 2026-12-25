// Unsigned numbers from and to text in any radix, and nullable small integers
fun main1() { println(5u.toString(2)); println(255u.toString(16)); println(0x8000000000000001uL.toString(2)); println(4000000000u.toString(36)); println(ULong.MAX_VALUE.toString(16)); val b: UByte = 200u; println(b.toString(2)); val s: UShort = 65535u; println(s.toString(8)); println((-5).toString(2)); println("ff".toUInt(16)); println("zz".toULong(36)); println("11".toUByte(2)) }
fun main2() {
    for (s in listOf("0", "+7", "-1", "", "+", "4294967295", "4294967296", "18446744073709551615", "18446744073709551616", "12x", "255", "65536")) println("$s ${s.toUIntOrNull()} ${s.toULongOrNull()} ${s.toUByteOrNull()} ${s.toUShortOrNull()} ${s.toUIntOrNull(16)}")
    for (s in listOf("-1", "", "999")) println(runCatching { s.toUByte() }.exceptionOrNull()); println(runCatching { "zz".toUInt(16) }.exceptionOrNull())
    println("12".toUInt() + 1u); println("7".toULong() * 2uL); println(listOf("1", "2").map { it.toUInt() }.sum()); println(5.toUInt() + 3.5.toUInt()); println("9".toUShort())
}
fun main3() { println("5".toUIntOrNull()); println("x".toUIntOrNull()) }
fun main4() { println("5".toUByteOrNull()); println("x".toULongOrNull()) }
fun f5(x: Int): UInt? = if (x > 1) null else x.toUInt()
fun g5(x: Int): UByte? { if (x > 1) return null; return x.toUByte() }
fun main5() { println(f5(1)); println(f5(2)); println(g5(1)); println(g5(2)) }
class P6(var s: Short?, val b: UByte?, val u: UShort? = null)
fun f6(x: Short?) = x ?: -1
fun main6() { val p = P6(5, 200u); println(p.s); println(p.b); println(p.u); p.s = null; println(p.s); println(f6(3)); println(f6(null)); println(listOf<Short?>(1, null)); val m = mapOf("a" to 1.toShort()); println(m["a"]); println(m["b"]); val x: Short? = 7; if (x != null) println(x + 1); println(x == 7.toShort()); println((p.b ?: 0u) + 1u); val a: Any? = p.s; println(a); println("70000".toShortOrNull()); println("70".toShortOrNull()); println("300".toByteOrNull()) }

fun main() { main1(); main2(); main3(); main4(); main5(); main6() }
