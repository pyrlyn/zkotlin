// Spread arguments of every array type next to a named argument: evaluated where they are written, with the element type kept.
fun i(n: Int): Int { print("$n;"); return n }
fun strs(vararg s: String, tail: Int): String = s.joinToString("") + tail
fun outer(vararg q: String) = strs(*q, tail = i(1)) + strs("a", *q, tail = i(2))
fun bytes(vararg b: Byte, n: Int) = b.sum() + n
fun bools(vararg b: Boolean, n: Int) = b.count { it } + n
fun uints(vararg b: UInt, n: Int) = b.sum().toInt() + n
fun chars(vararg b: Char, n: Int) = b.toList().joinToString("") + n
fun dbl(vararg b: Double, n: Int) = b.sum() + n
fun <T> gen(vararg b: T, n: Int) = b.toList().toString() + n
fun nul(vararg b: Int?, n: Int) = b.toList().toString() + n
fun longs(vararg b: Long, n: Int) = b.sum() + n
fun objs(vararg b: Any, n: Int) = b.size + n
fun mkb(): ByteArray { print("b;"); return byteArrayOf(1, 2) }
fun mkl(): LongArray { print("l;"); return longArrayOf(1, 2) }
fun mkn(): Array<Int?> { print("n;"); return arrayOf(1, null) }
fun mko(): Array<Any> { print("o;"); return arrayOf("x", 3) }
fun mki(): Array<Int> { print("i;"); return arrayOf(7, 3) }
fun mku(): UIntArray { print("u;"); return uintArrayOf(7u, 3u) }
fun main() {
    println(outer("x", "y"))
    println(bytes(*mkb(), n = i(1))); println(bools(*booleanArrayOf(true, i(1) == 1), n = i(2)))
    println(uints(*mku(), n = i(1))); println(chars(*"ab".toCharArray(), 'c', n = i(1))); println(dbl(1.5, *doubleArrayOf(2.0), n = i(2)))
    println(gen(*mki(), n = i(1))); println(gen(*mkn(), 5, n = i(1))); println(nul(*mkn(), n = i(1))); println(nul(n = i(1), b = mkn()))
    println(longs(*mkl(), 4L, n = i(1))); println(longs(n = i(0), b = mkl())); println(objs(*mko(), n = i(1))); println(gen(n = i(3), b = mki()))
    println(gen("s", *arrayOf("q", "${i(3)}"), n = i(4))); println(objs(*arrayOf(i(1), i(2)), n = i(3)))
}
