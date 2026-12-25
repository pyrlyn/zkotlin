// Maps compare, hash and print by content, whatever the order of the entries.
data class D(val m: Map<String, Int>)
fun main() {
    val a = mapOf("a" to 1, "b" to 2); val b = mapOf("b" to 2, "a" to 1)
    println(a == b); println(a != b); println(a == mapOf("a" to 1)); println(a == mapOf("a" to 1, "b" to 3)); println(a == mapOf("a" to 1, "c" to 2))
    println(D(a) == D(b))
    println(D(a).hashCode() == D(b).hashCode())
    val nested = mapOf(1 to listOf(1)); println(nested == mapOf(1 to listOf(1)))
    val same = a; println(a === same); println(a === b)
    val e = HashMap<String, Int>(); println(e == mapOf<String, Int>()); println(e == a)
    println(a); println(e); println(D(b)); println("x$a y"); println(mapOf(2 to listOf("p", "q"), 1 to listOf<String>())); println(mapOf('c' to 1.5))
    println(mapOf("n" to mapOf("k" to D(a)))); println(a.toString() + a.toString().length)
    val m = LinkedHashMap<String, String>(); for (i in 0..5) m["k$i"] = "v" + i; m.remove("k2"); println(m)
    val n: Map<String, Int>? = null; println(n); println(n == a); println(a == n)
}
