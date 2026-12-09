// A doubly linked list with weak `prev` links, and an LRU cache built on it: the classic cycle, broken.
class Link(val key: Int, var value: String) {
    var next: Link? = null
    var prev: WeakReference<Link>? = null
}

class Lru(val capacity: Int) {
    var head: Link? = null
    var tail: Link? = null
    val index = HashMap<Int, Link>()
    var evicted = 0

    fun unlink(l: Link) {
        val p = l.prev?.get()
        val n = l.next
        if (p != null) p.next = n else head = n
        if (n != null) n.prev = l.prev else tail = p
        l.next = null
        l.prev = null
    }

    fun pushFront(l: Link) {
        val h = head
        l.next = h
        if (h != null) h.prev = WeakReference(l) else tail = l
        head = l
    }

    fun get(key: Int): String? {
        // index[key] throws on a missing key in this subset, so the lookup is guarded.
        if (!index.containsKey(key)) return null
        val l = index[key]
        unlink(l)
        pushFront(l)
        return l.value
    }

    fun put(key: Int, value: String) {
        if (index.containsKey(key)) {
            val old = index[key]
            old.value = value; unlink(old); pushFront(old); return
        }
        if (index.size >= capacity) {
            val t = tail
            if (t != null) { unlink(t); index.remove(t.key); evicted++ }
        }
        val l = Link(key, value)
        index[key] = l
        pushFront(l)
    }

    fun order(): String {
        val sb = StringBuilder()
        var l = head
        while (l != null) { sb.append(l.key).append(' '); l = l.next }
        return sb.toString()
    }
}

fun main() {
    val c = Lru(4)
    for (i in 1..6) c.put(i, "v$i")
    println(c.order())
    println(c.get(4) ?: "miss")
    println(c.get(1) ?: "miss")
    c.put(3, "three")
    println(c.order())
    var hits = 0
    for (round in 0 until 2000) {
        c.put(round % 37, "r$round")
        if (c.get(round % 5) != null) hits++
    }
    println("hits " + hits + " evicted " + c.evicted + " size " + c.index.size)
}
