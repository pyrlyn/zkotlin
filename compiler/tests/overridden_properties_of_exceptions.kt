open class AppError(override val message: String, open val code: Int = 1) : Exception(message)
class NotFound(override val message: String) : AppError(message) { override val code = 404 }
class Denied(what: String) : AppError("denied $what", 403)
abstract class Repo<T> { abstract val items: MutableList<T>; open val title: String = "repo"; fun add(t: T) { items.add(t) }; override fun toString() = "$title$items" }
class Names : Repo<String>() { override val items = mutableListOf("a"); override val title get() = "names" }
class Nums(override val items: MutableList<Int>) : Repo<Int>() { override val title: String by lazy { "nums" } }
open class Node(open var next: Node?) { fun depth(): Int = 1 + (next?.depth() ?: 0) }
class Leaf : Node(null) { override var next: Node? = null; set(value) { println("set"); field = value } }
open class V(open val a: Node) { fun f() = a.depth() }
class W(override val a: Leaf) : V(Node(a)) { fun len() = a.depth() }
fun main() {
    for (e in listOf(NotFound("nf"), Denied("x"), AppError("app"))) try { throw e } catch (x: AppError) { println("${x.message} ${x.code}") }
    val r = Names(); r.add("b"); println(r); val m = Nums(mutableListOf(1)); m.add(2); println(m)
    val l = Leaf(); l.next = Node(Node(null)); println(l.depth()); val n: Node = l; n.next = null; println(n.depth())
    val v: V = W(l); println(v.f()); println(W(l).len()); println(v.a === l)
}
