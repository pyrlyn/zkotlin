// Ownership rules observed through weak references: an object is destroyed at its last release, not later.
class Node(val id: Int) {
    var next: Node? = null
    var payload: String = ""
}

fun state(w: WeakReference<Node>): String = if (w.get() != null) "alive" else "freed"

fun weakOfLocal(): WeakReference<Node> {
    val n = Node(1)
    return WeakReference(n)
}

fun returnLocal(): Node {
    val n = Node(2)
    n.payload = "returned"
    return n
}

fun selfAssign() {
    var a = Node(3)
    val w = WeakReference(a)
    a = a
    println("self-assign: " + state(w) + " " + a.id)
    println("self-assign after last use: " + state(w))
}

fun aliases() {
    val a = Node(4)
    val w = WeakReference(a)
    val b = a
    val c = b
    println("aliases: " + state(w) + " " + c.id)
    println("aliases after last use: " + state(w))
}

fun fieldOverwrite() {
    val holder = Node(5)
    val first = Node(6)
    val w = WeakReference(first)
    holder.next = first
    println("field holds: " + state(w))
    holder.next = Node(7)
    println("field overwritten: " + state(w))
    holder.next = holder.next
    println("field self-assign: " + holder.next!!.id)
}

fun chain(n: Int): Node {
    val head = Node(0)
    var cur = head
    for (i in 1 until n) {
        val nx = Node(i)
        cur.next = nx
        cur = nx
    }
    return head
}

fun nestedGraph() {
    val head = chain(1000)
    var last = head
    while (last.next != null) last = last.next!!
    val tailWeak = WeakReference(last)
    val midWeak = WeakReference(head.next!!.next!!)
    println("graph: " + state(tailWeak) + " " + state(midWeak) + " " + head.id)
    println("graph released: " + state(tailWeak) + " " + state(midWeak))
}

fun earlyReturn(limit: Int): WeakReference<Node> {
    var last = WeakReference(Node(-1))
    for (i in 0 until 10) {
        val n = Node(i)
        last = WeakReference(n)
        if (i == limit) return last
        n.payload = "x$i"
    }
    return last
}

fun borrowed(n: Node, w: WeakReference<Node>): String = state(w) + ":" + n.id

fun main() {
    println("weak of a dead local: " + state(weakOfLocal()))
    val r = returnLocal()
    val rw = WeakReference(r)
    println("returned local: " + state(rw) + " " + r.payload)
    println("returned local after last use: " + state(rw))
    selfAssign()
    aliases()
    fieldOverwrite()
    nestedGraph()
    println("early return: " + state(earlyReturn(3)) + " " + state(earlyReturn(99)))
    val p = Node(8)
    println("borrowed parameter: " + borrowed(p, WeakReference(p)))
    var freed = 0
    for (i in 0 until 20000) {
        val w = WeakReference(chain(3))
        if (w.get() == null) freed++
    }
    println("repeated calls freed: " + freed)
}
