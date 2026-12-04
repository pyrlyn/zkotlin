fun alias(a: IntArray): IntArray { return a }
fun total(a: IntArray): Int {
    var s = 0
    for (v in a) s += v
    return s
}
fun main() {
    val a = IntArray(4) { it * 2 }
    val b = alias(a)
    b[1] = 11
    println(a.size)
    println(a[1])
    println(total(a))
    val empty = IntArray(0)
    println(empty.size)
    val longs = longArrayOf(9223372036854775807L, -4L)
    longs[0] += 1L
    println(longs[0])
    val bytes = byteArrayOf(127, -128)
    bytes[0] = (bytes[0] + 1).toByte()
    println(bytes[0].toInt())
    val shorts = shortArrayOf(32767.toShort(), (-2).toShort())
    shorts[0] = (shorts[0] + 1).toShort()
    println(shorts[0].toInt())
    val flags = booleanArrayOf(true, false)
    flags[1] = flags[0]
    if (flags[1]) println(1) else println(0)
    val chars = charArrayOf('A', 'Ж')
    println(chars[1].code)
    val floats = floatArrayOf(1.5f, 2.5f)
    floats[0] = floats[0] + floats[1]
    println(floats[0].toInt())
    val doubles = doubleArrayOf(3.25, -2.0)
    println((doubles[0] * 4).toInt())
    val uints = uintArrayOf(0xFFFFFFFFu, 2u)
    println(uints[0].toLong())
    val ulongs = ulongArrayOf(0xFFFFFFFFFFFFFFFFuL, 0uL)
    println(ulongs[0].toLong())
    val ubytes = ubyteArrayOf(255u.toUByte(), 1u.toUByte())
    println(ubytes[0].toInt())
    val ushorts = ushortArrayOf(65535u.toUShort(), 0u.toUShort())
    println(ushorts[0].toInt())
}
