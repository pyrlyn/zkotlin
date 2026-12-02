// UInt/ULong shifts used to be 32-bit and arithmetic: `0xFFFFFFFFu shr 4` printed -1, `1uL shl 40` printed 256.
fun main() {
    println(0xFFFFFFFFu shr 4)
    println(0xFFFFFFFFu.shr(4))
    println(1uL shl 40)
    println(1u shl 31)
    println(1u ushr 31)
    println(1u shl 40)
    println(-1 ushr 4)
    println(1L shl 40)
    println(1 shl 4)
    println(-16 shr 2)
}
