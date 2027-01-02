// `other is N<*>` in an `equals`, and its use by the collections.
class N<T>(val v: T, val d: Int) { override fun equals(other: Any?) = other is N<*> && other.v == v && d == other.d; override fun hashCode() = d }
fun main() { val one = N(1, 2); val same = N(1, 2); println(one == same); println(N(1, 2) == N(1, 3)); println(N("a", 2).equals(N(1, 2))); println(setOf(N(1, 1), N(1, 1)).size)
 val a: Any = N("x", 3); println(a == N("x", 3)); val l = listOf<N<*>>(N(1, 1), N("s", 2)); println(l.contains(N("s", 2))); println(l.indexOf(N(1, 1))) }
