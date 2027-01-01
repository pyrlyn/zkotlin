// Members without a declared result type on a star projection: the instances of the class say what it is.
class Box<T>(val v: T) {
    fun text() = v.toString() + "!"
    fun more(n: Int) = text().length + n
    fun raw() = v
    val size get() = v.toString().length
    val words = listOf("w", v.toString())
    var hits = 0
    fun hit() { hits++ }
    fun twice() = listOf(v, v)
}
fun all(l: List<Box<*>>): String = l.joinToString { it.text() }
fun main() {
    println(all(listOf(Box(1), Box("s"))))
    val l: List<Box<*>> = listOf(Box(1), Box("two"), Box(2.5))
    println(l.map { it.more(1) }); println(l.map { it.raw() }); println(l.sumOf { it.size }); println(l.map { it.words.size })
    for (b in l) { b.hit(); b.hits += 2; println(b.hits) }
    println(l[1].words[1])
}
