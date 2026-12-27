// The numbers next to zero print with two digits at least, the nearest ones: 4.9E-324 and not the shorter 5E-324.
fun main() {
    println((1L..20L).map { Double.fromBits(it) })
    println((1..20).map { Float.fromBits(it) })
    println(listOf(Double.MIN_VALUE, -Double.MIN_VALUE, 1.0E-323, 2.2250738585072014E-308))
    println(listOf(Float.MIN_VALUE, -Float.MIN_VALUE, 1.17549435E-38f))
    println(listOf(1.0E23, 2.0E23, 4.0E-10, 5.0E10, 0.001, 9.0))
}
