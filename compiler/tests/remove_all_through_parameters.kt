fun <T> drop(from: MutableCollection<T>, what: Collection<T>) = from.removeAll(what)
fun <T> keep(from: MutableList<T>, what: List<T>): MutableList<T> { from.retainAll(what); return from }
class Reg { private val names = mutableSetOf("a", "b"); private val order = ArrayList<String>(); fun forget(xs: Collection<String>) { names.removeAll(xs); order -= xs }; fun has(xs: Set<String>) = names.containsAll(xs); fun left() = names.toList() }
fun main() { val l = mutableListOf(1, 2, 3); println(drop(l, listOf(1))); println(l); println(keep(mutableListOf("x", "y"), listOf("y"))); val r = Reg(); r.forget(listOf("a")); println(r.left()); println(r.has(setOf("b"))); println(r.has(setOf("a", "b"))) }
