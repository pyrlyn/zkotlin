// Pairs whose retain and release sit in different basic blocks: the pass removes a retain only when every path
// from it reaches the release with nothing in between that can free a reference, and keeps the rest.
class Node(val id: Int) {
    var next: Node? = null
    val name = "node" + id
}

class Holder {
    var node: Node? = null
}

fun build(f: StringBuilder.() -> Unit): String {
    val s = StringBuilder()
    s.f()
    return s.toString()
}

// The lambda's value is its receiver: retained in the last block of the body, released after the join.
fun chained(n: Int): String = build { append("n="); append(n); this.append("!") }

fun branchy(n: Int): String = build {
    if (n > 1) { append("big "); this.append(n) } else { append("small "); this.append(n) }
}

fun drop(h: Holder) { h.node = null }

// One path calls drop() between taking the node and using it: that path's count must stay.
fun pick(h: Holder, clear: Boolean): String {
    val n = h.node!!
    if (clear) drop(h)
    return n.name
}

fun walk(head: Node): Int {
    var sum = 0
    var cur: Node? = head
    while (cur != null) {
        sum += cur.id
        cur = if (cur.id % 2 == 0) cur.next else cur.next
    }
    return sum
}

fun main() {
    println(chained(1) + " " + chained(22))
    println(branchy(1) + " " + branchy(5))
    val h = Holder()
    h.node = Node(7)
    println(pick(h, false))
    println(pick(h, true))
    println(h.node == null)
    val a = Node(1)
    val b = Node(2)
    val c = Node(3)
    b.next = c
    a.next = b
    println(walk(a))
}
