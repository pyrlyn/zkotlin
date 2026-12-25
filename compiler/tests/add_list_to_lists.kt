fun main() {
    val a = listOf(listOf(1), listOf(2, 3)); println(a + listOf(listOf(5))); println(a - listOf(listOf(1)))
    val s = mutableSetOf(setOf(1)); s += setOf(2); s += setOf(setOf(3)); println(s)
    val m = a.toMutableList(); m -= listOf(1); m -= listOf(listOf(2, 3)); m += listOf(8); println(m)
}
