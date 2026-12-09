// Retain/release pairs the ARC pass removes: a reference retained and released again with nothing in between
// that could release or inspect it.
class P(val v: Int) {
    var other: P? = null
}

// `return r` retains the result and releases the local: a move.
fun pick(a: P?, b: P): P {
    val r = a
    if (r != null) return r
    return b
}

fun selfAssign(p: P): Int {
    var q = p
    q = q
    p.other = p.other
    return q.v
}

fun firstNonNull(xs: ArrayList<P?>): P? {
    for (x in xs) {
        val y = x
        if (y != null) return y
    }
    return null
}

fun main() {
    val a = P(1)
    val b = P(2)
    println(pick(a, b).v + pick(null, b).v)
    println(selfAssign(a))
    val xs = ArrayList<P?>()
    xs.add(null)
    xs.add(b)
    println(firstNonNull(xs)?.v ?: -1)
    var sum = 0L
    for (i in 0 until 100000) sum += pick(if (i % 2 == 0) a else null, b).v
    println(sum)
}
