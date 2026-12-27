// A callable reference in a generic function has another type in every instance.
fun interface Proj<S> { fun apply(s: S, e: Int): S }
data class Item(val id: Int, val h: List<Int>)

fun <S> top(init: S, p: Proj<S>): S = listOf(1, 2).fold(init, p::apply)
class Store { fun <S> project(init: S, p: Proj<S>): S = listOf(1, 2).fold(init, p::apply) }

fun main() {
    println(top(5) { s, e -> s + e })
    println(top("a") { s, e -> s + e })
    println(Store().project(emptyMap<Int, Item>()) { s, e -> s + (e to Item(e, listOf(e))) })
    println(Store().project(5) { s, e -> s + e })
    val p = Proj<String> { s, e -> s + e }
    val q = Proj<Int> { s, e -> s + e }
    val r = p::apply
    val t = q::apply
    println(r("a", 1))
    println(t(2, 1))
}
