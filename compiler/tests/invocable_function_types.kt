class Adder(val k: Int) { operator fun invoke(a: Int, b: Int = 1) = a + b + k }
class H(val log: (String) -> Unit) { val add = Adder(3); val lz by lazy { Adder(4) }; fun go() = add(1) + lz(2); fun each(xs: List<Int>) = xs.map { add(it) }; fun say() { listOf("a").forEach { log(it) } } }
fun main() {
    val h = H { println("log $it") }; println(h.go()); println(h.each(listOf(1, 2))); h.say(); println(h.lz(9))
    val total: Int; val seen = mutableListOf<Int>()
    fun walk(n: Int) { if (n > 0) { seen += n; walk(n - 1) } }
    walk(3); println(seen); total = seen.sum(); println(total)
    var count = 0; fun inc(n: Int) { if (n > 0) { count += n; inc(n - 1) } }; inc(4); println(count)
    val o = object { fun put(n: Int) { seen += n } }; o.put(7); println(seen)
}
