// `::f` of a local function that captures variables and calls itself.
fun main() {
    val edges = mapOf(1 to listOf(2, 3), 2 to listOf(4), 3 to listOf(4), 4 to emptyList())
    val seen = mutableSetOf<Int>()
    val order = ArrayList<Int>()
    fun visit(n: Int) {
        if (!seen.add(n)) return
        edges.getValue(n).forEach(::visit)
        order.add(n)
    }
    visit(1)
    println(order.reversed())

    var calls = 0
    fun depth(n: Int): Int { calls++; return 1 + (edges.getValue(n).maxOfOrNull(::depth) ?: 0) }
    println(depth(1))
    val stored = ::depth
    println(stored(3))
    println(listOf(2, 4).map(::depth))
    println(calls)

    fun gcd(a: Int, b: Int): Int { calls++; return if (b == 0) a else gcd(b, a % b) }
    println(listOf(12, 18, 30).reduce(::gcd))
    println(calls)

    val boss = mapOf("Dee" to "Cid", "Cid" to "Ann")
    fun chain(name: String): List<String> = listOf(name) + (boss[name]?.let(::chain) ?: emptyList())
    println(chain("Dee"))
}
