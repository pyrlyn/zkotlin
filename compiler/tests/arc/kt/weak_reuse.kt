// Weak references against the two allocation shortcuts: in-place reuse of a dying object's memory, and stack
// allocation of an object that does not escape. A weak reference must never see the next object in the same
// memory, and never outlive a stack object.
class P(val x: Int, val y: Int)

class Probe(val id: Int) {
    fun weak(): WeakReference<Probe> = WeakReference(this)
    fun twice(): Int = id * 2
}

fun total(ps: ArrayList<P>): Int {
    var sum = 0
    for (p in ps) sum += p.x + p.y
    return sum
}

// `val r = P(q.x + 1, ...)` is the last use of the block-local `q`, so `r` takes q's memory when `q` held the
// only reference. With a weak reference to `q` it must not: the weak reference would then name `r`.
fun reuseLoop(n: Int): Int {
    val weaks = ArrayList<WeakReference<P>>()
    val kept = ArrayList<P>()
    for (i in 0 until n) {
        val q = P(i, i)
        weaks.add(WeakReference(q))
        val r = P(q.x + 1, q.y + 2)
        kept.add(r)
    }
    var alive = 0
    for (w in weaks) if (w.get() != null) alive++
    return alive * 1000000 + total(kept)
}

fun first(p: P): Int = p.x

// The same without weak references: here the memory is reused (`q` is passed on first, so it is a heap object).
fun reuseWithoutWeak(n: Int): Int {
    val kept = ArrayList<P>()
    var seen = 0
    for (i in 0 until n) {
        val q = P(i, i)
        seen += first(q)
        val r = P(q.x + 1, q.y + 2)
        kept.add(r)
    }
    return total(kept) + seen
}

// `p` would be a stack object; taking a weak reference to it from a method must keep it on the heap.
fun stackProbe(): WeakReference<Probe> {
    val p = Probe(7)
    val w = p.weak()
    println("inside: " + (w.get() != null) + " " + p.twice())
    return w
}

fun localOnly(): Int {
    val p = Probe(21)
    return p.twice()
}

fun main() {
    println("reuse with weak references: " + reuseLoop(50))
    println("reuse without: " + reuseWithoutWeak(50))
    val w = stackProbe()
    println("after return: " + (w.get() != null))
    println("stack object: " + localOnly())
    var total = 0
    for (i in 0 until 10000) total += reuseLoop(8)
    println("repeated: " + total)
}
