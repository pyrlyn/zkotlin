class Box { var bytes: ByteArray? = ByteArray(3); var flags: BooleanArray? = null }
class Temp(c: Double) { var c: Double = c; var f: Double get() = c * 9 / 5 + 32; set(v) { c = (v - 32) * 5 / 9 }; val hot: Boolean get() = c > 30 }
fun side(n: Int): Int { println("side $n"); return n }
fun main() {
    val b = Box(); b.bytes?.set(side(1), 7); b.flags?.set(side(0), true); println(b.bytes?.get(1)); println(b.flags?.get(0)); println(b.bytes!!.toList())
    val xs = IntArray(3); xs.set(2, 5); println(xs.get(2) + 1); val cs = charArrayOf('a', 'b'); cs.set(0, 'z'); println(cs.get(0))
    val f = booleanArrayOf(true, false, true); for (i in f.indices) print("$i=${f[i]} "); println(f.lastIndex)
    println(doubleArrayOf(1.0, 2.0).indices); println(longArrayOf().indices.isEmpty()); println(byteArrayOf(1).lastIndex); println(intArrayOf(4, 5).lastIndex)
    val t = Temp(10.0); println(t.f); t.f = 104.0; println(t.c); println(t.hot)
}
