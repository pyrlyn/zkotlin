// Overloads of extensions, member extensions, generic functions and delegated or suspending methods.
fun String.rep() = this + this
fun String.rep(n: Int) = "$this$n"
fun String.rep(s: String) = "$this<$s>"
fun <T> show(x: T) = "one $x"
fun <T> show(x: T, y: T) = "two $x $y"
fun <T> List<T>.pick() = this[0]
fun <T> List<T>.pick(i: Int) = this[i]
class Ctx { fun Int.show() = "i$this"
  fun String.show() = "s$this"
  fun t() = 1.show() + "x".show() }
private fun first() { println("a".rep()); println("a".rep(3)); println("a".rep("b")); println(show(1)); println(show("a", "b")); println(listOf(4, 5).pick()); println(listOf(4, 5).pick(1)); println(Ctx().t()) }

class Q(val n: Int) { fun g(x: Int) = "member $x"; fun h() = "h" }
fun Q.g(x: Int, y: Int) = "ext $x $y"
fun Q.g(x: Any) = "hidden $x"
fun Q.k(x: Int) = "ki$x"
fun Q.k(x: String) = "ks$x"
fun Any.tag() = "any"
fun Any.tag(p: Int) = "any$p"
fun Int.tag() = "int"
fun <T> List<T>.join2(a: String) = joinToString(a)
fun <T> List<T>.join2(a: Int) = joinToString("$a")
interface Repo { fun find(id: Int): String?; fun find(name: String): String?; suspend fun load(id: Int): String; suspend fun load(k: String): String }
class Mem : Repo {
    private val m = mutableMapOf(1 to "one")
    override fun find(id: Int) = m[id]
    override fun find(name: String) = m.values.firstOrNull { it == name }
    override suspend fun load(id: Int) = find(id) ?: "none"
    override suspend fun load(k: String) = find(k) ?: "nil"
}
class Wrap(r: Repo) : Repo by r { override fun find(id: Int) = "w$id" }
class Tree<K : Comparable<K>, V> { val ks = ArrayList<K>(); val vs = ArrayList<V>()
    fun add(k: K, v: V) { ks.add(k); vs.add(v) }
    fun add(p: Pair<K, V>) = add(p.first, p.second)
    fun add(o: Tree<K, V>) { for (i in o.ks.indices) add(o.ks[i], o.vs[i]) }
    operator fun get(k: K) = vs[ks.indexOf(k)]
    operator fun get(k: K, d: V) = if (k in ks) vs[ks.indexOf(k)] else d
    operator fun set(k: K, v: V) { add(k, v) }
    operator fun set(i: Int, j: Int, v: V) { vs[i + j] = v } }
abstract class Lg { abstract fun w(s: String); fun w(x: Int) { w("i$x") }; fun w(x: Int, y: Int) { w(x); w(y) }; inline fun w(f: () -> String) { w(f()) } }
fun mk() = object : Lg() { override fun w(s: String) { println("> $s") } }
class Matrix { var log = ""; operator fun plusAssign(x: Int) { log += "i$x" }; operator fun plusAssign(s: String) { log += "s$s" }; operator fun invoke() = log; operator fun invoke(n: Int) = log.length + n; operator fun contains(x: Int) = true; operator fun contains(s: String) = false }
private fun second() {
    val q = Q(1); println(q.g(1)); println(q.g(1, 2)); println(q.k(3)); println(q.k("z")); println(q.h())
    println("s".tag()); println("s".tag(2)); println(5.tag()); println(5.tag(3)); println(listOf(1, 2).join2("-")); println(listOf(1, 2).join2(0))
    val r: Repo = Wrap(Mem()); println(r.find(1)); println(r.find("one")); println(r.find("two"))
    val t = Tree<String, Int>(); t.add("a", 1); t.add("b" to 2); val u = Tree<String, Int>(); u.add(t); u["c"] = 5; u[1, 1] = 7; println(u["c"]); println(u["zz", -1]); println(u.vs)
    val l = mk(); l.w(1); l.w(2, 3); l.w { "lam" }
    val m = Matrix(); m += 4; m += "x"; println(m()); println(m(3)); println(3 in m); println("3" in m)
    val xs: (Int) -> String = q::k; println(xs(9)); println(listOf("a", "b").map { q.k(it) }); val f: (Q, String) -> String = Q::k; println(f(q, "r"))
}

fun main() { first(); second() }
