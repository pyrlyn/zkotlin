class Bus { private val hs = mutableListOf<(Int) -> Unit>(); fun on(h: (Int) -> Unit): () -> Unit { hs += h; return { hs -= h } }; fun emit(x: Int) = hs.forEach { it(x) }; val n get() = hs.size; fun has(h: (Int) -> Unit) = h in hs }
fun main() {
    var sum = 0; val b = Bus(); val add: (Int) -> Unit = { sum += it }; val off = b.on(add); val off2 = b.on { sum += 100 * it }
    b.emit(1); println(sum); println(b.has(add)); off(); println(b.has(add)); b.emit(2); println(sum); off2(); println(b.n)
    val f = { x: Int -> x + sum }; val g = f; val h = { x: Int -> x + sum }; println(f == g); println(f == h); println(f != h)
}
