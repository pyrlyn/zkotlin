// `==` and `hashCode` of ranges and progressions.
fun main() {
    val a = 1..3
    println(a == 1..3); println(a != 2..3); println((1..0) == (5..2)); println((1..9 step 2) == (1..10 step 2))
    println(('a'..'c') == ('a'..'c')); println((1uL..5uL) == (1uL..5uL)); println((0.0..1.0) == (0.0..1.0)); println(("a".."b") == ("a".."c"))
    println(a.hashCode()); println((3..1).hashCode()); println((1L..9000000000L).hashCode()); println(('a'..'c').hashCode())
    println((1u..4u).hashCode()); println((1L..9L step 3L).hashCode()); println((10 downTo 1 step 2).hashCode())
    val s = HashSet<IntRange>()
    s.add(1..2); s.add(1..2)
    println(s.size)
}
