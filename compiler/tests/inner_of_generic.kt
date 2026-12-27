// Inner classes of generic classes, and members of classes further out.
class Stack<T> {
    inner class Node(val v: T) { var next: Node? = null }
    var head: Node? = null
    fun push(v: T) { val x = Node(v); x.next = head; head = x }
    fun all(): List<T> { val r = mutableListOf<T>(); var x = head; while (x != null) { r.add(x.v); x = x.next }; return r }
}
class Ring<T>(private val xs: List<T>) : Iterable<T> {
    var made = 0
    private inner class It : Iterator<T> {
        private var i = 0
        init { made++ }
        override fun hasNext() = i < xs.size
        override fun next(): T = xs[i++]
    }
    override fun iterator(): Iterator<T> = It()
}
class Tree<K : Comparable<K>, V> {
    private inner class Node(val k: K, var v: V) {
        var l: Node? = null
        var r: Node? = null
        fun depth(): Int = 1 + maxOf(l?.depth() ?: 0, r?.depth() ?: 0)
        fun isRoot() = this === this@Tree.root
        inner class Tag<X>(val x: X) { fun text() = "$k=$v:$x/$size/${this@Tree.size}/${this@Node.v}" }
        fun tag() = Tag("t").text()
    }
    private var root: Node? = null
    var size = 0
        private set
    operator fun set(k: K, v: V) { root = put(root, k, v) }
    private fun put(n: Node?, k: K, v: V): Node {
        if (n == null) { size++; return Node(k, v) }
        if (k < n.k) n.l = put(n.l, k, v) else if (k > n.k) n.r = put(n.r, k, v) else n.v = v
        return n
    }
    operator fun get(k: K): V? { var n = root; while (n != null) { if (n.k == k) return n.v; n = if (k < n.k) n.l else n.r }; return null }
    private fun walk(n: Node?, f: (Node) -> Unit) { if (n != null) { walk(n.l, f); f(n); walk(n.r, f) } }
    fun entries(): List<Pair<K, V>> { val o = ArrayList<Pair<K, V>>(); walk(root) { o.add(it.k to it.v) }; return o }
    fun info() = "${root!!.depth()} ${root!!.isRoot()} ${root!!.l?.isRoot()} ${root!!.tag()}"
}
class Box<T>(val v: T) {
    inner class View { val w get() = v; override fun toString() = "View($v)" }
    inner class With<R>(val f: (T) -> R) { fun go(): R = f(v) }
    fun view() = View()
    fun views(): List<View> = listOf(View(), view())
}
class Plain(val a: Int) { inner class One(val b: Int) { inner class Two(val c: Int) { fun sum() = a + b + c + twice(); fun outer() = this@Plain.a }; fun two() = Two(3) }; fun twice() = a * 2 }

fun main() {
    val s = Stack<Int>()
    s.push(1); s.push(2)
    println(s.all())
    val t = Stack<String>()
    t.push("a")
    println(t.head!!.v)
    val r = Ring(listOf("a", "b"))
    for (x in r) println(x)
    println(r.toList()); println(r.made)
    val m = Tree<String, Int>()
    for ((i, w) in listOf("m", "c", "x", "a", "m").withIndex()) m[w] = i
    println(m.entries()); println(m["x"]); println(m["q"]); println(m.info())
    val u = Tree<Int, String>()
    u[3] = "c"; u[1] = "a"
    println(u.entries()); println(u.info())
    val b = Box("q")
    println(b.View()); println(b.view().w); println(b.views())
    println(b.With { it.length }.go()); println(Box(3).With { it + 1 }.go())
    val views = HashMap<String, Box<Int>.View>()
    views["a"] = Box(5).View()
    println(views)
    println(Plain(1).One(2).Two(3).sum()); println(Plain(4).One(2).two().outer())
}
