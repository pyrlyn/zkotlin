lateinit var top: List<Int>
class Box { lateinit var s: String; private lateinit var o: Box
    fun ready() = this::s.isInitialized && ::o.isInitialized
    fun fill() { s = "s"; o = Box() }
    fun later(): () -> Boolean = { ::s.isInitialized } }
fun build(n: Int): String {
    lateinit var text: String
    if (n > 0) text = "n$n"
    val show = { text.length }
    if (n > 5) { text += "!"; return text + show() }
    return try { text } catch (e: UninitializedPropertyAccessException) { "none: ${e.message}" }
}
fun <T> twice(f: () -> T): List<T> = listOf(f(), f())
fun main() {
    println(::top.isInitialized)
    try { println(top) } catch (e: Exception) { println(e.message) }
    top = listOf(1, 2); println(::top.isInitialized); println(top.size)
    val b = Box(); println(b.ready()); val l = b.later(); println(l()); b.fill(); println(b.ready()); println(l())
    println(listOf(0, 1, 6).map(::build))
    val r = twice { val x by lazy { println("once"); 3 }; lateinit var y: String; y = "y"; y + x + x }
    println(r)
    println(run { lateinit var z: Box; z = Box(); z.fill(); z.s })
    try { TODO("later") } catch (e: NotImplementedError) { println(e.message) }
    try { TODO() } catch (e: NotImplementedError) { println(e.message) }
}
