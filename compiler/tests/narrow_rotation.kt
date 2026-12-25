// LLVM turns these into rotations of 8 and 16 bits, which the JVM and JavaScript do not have.
fun swap4(b: Byte): Byte = (((b.toInt() and 0xff) shl 4) or ((b.toInt() and 0xff) ushr 4)).toByte()
fun left3(b: Byte): Byte = (((b.toInt() and 0xff) shl 3) or ((b.toInt() and 0xff) ushr 5)).toByte()
fun swap8(s: Short): Short = (((s.toInt() and 0xffff) shl 8) or ((s.toInt() and 0xffff) ushr 8)).toShort()
fun right5(s: Short): Short = (((s.toInt() and 0xffff) ushr 5) or ((s.toInt() and 0xffff) shl 11)).toShort()
fun blank(c: Char): Boolean = c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '"' || c == ','
fun main() {
    for (x in listOf(0, 1, 18, 127, -128, -1, -86)) println("$x: ${swap4(x.toByte())} ${left3(x.toByte())}")
    for (x in listOf(0, 1, 4660, 32767, -32768, -1, -21846)) println("$x: ${swap8(x.toShort())} ${right5(x.toShort())}")
    println("a \n,\"z\t".map { blank(it) })
}
