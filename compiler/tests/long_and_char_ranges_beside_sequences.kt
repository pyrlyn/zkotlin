fun main() {
    println(sequenceOf(1).toList())
    println(('a'..'e').toList()); println(('a'..'z' step 5).joinToString("")); println(('e' downTo 'a').toList()); println(('b'..'a').toList())
    println((1L..3L).toList()); println((10L downTo 1L step 4).map { it * 2 }); println((Long.MAX_VALUE - 1..Long.MAX_VALUE).toList()); println(('a'..'c').asSequence().map { it + 1 }.toList())
    val i = ('a'..'c').iterator(); while (i.hasNext()) print(i.next()); println(); for (c in 'x'..'z') print(c); println()
}
