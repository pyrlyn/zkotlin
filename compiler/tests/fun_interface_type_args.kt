// Lambdas for generic fun interfaces whose type arguments only the call tells.
fun interface Proj<S> { fun apply(s: S, e: Int): S }
fun interface Conv<A, B> { fun conv(a: A): B }

class Store {
    val log = listOf(1, 2, 3)
    fun <S> project(init: S, p: Proj<S>): S { var s = init; for (x in log) s = p.apply(s, x); return s }
}
class Box<T>(val v: T) {
    fun <R> map(c: Conv<T, R>): Box<R> = Box(c.conv(v))
    fun <R> or(d: R, c: Conv<T, R>? = null): R = c?.conv(v) ?: d
}
interface Source { fun <R> read(c: Conv<String, R>): R }
class Fixed(val s: String) : Source { override fun <R> read(c: Conv<String, R>): R = c.conv(s) }

fun <S> top(init: S, p: Proj<S>): S = p.apply(init, 5)
fun <A, B> all(xs: List<A>, c: Conv<A, B>, sep: String = ","): String = xs.joinToString(sep) { "" + c.conv(it) }

fun main() {
    println(top(1) { s, e -> s + e })
    println(Store().project(0L) { s, e -> s + e })
    println(Store().project(emptyMap<Int, Int>()) { s, e -> s + (e to e) })
    println(Box(3).map { it * 2.5 }.v)
    println(Box("ab").map { it.length to it }.v)
    println(Box(4).map<String> { "n$it" }.v)
    println(Box(1).or("d"))
    println(Box(1).or("d") { "v$it" })
    println(all(listOf(1, 2), { it + 1 }))
    println(all(listOf(1, 2), { x -> "<$x>" }, sep = ";"))
    val s: Source = Fixed("text")
    println(s.read { it.length })
    println(s.read { it.uppercase() })
}
