// Per-operation latency and release time under a request-like load, for comparing memory managers on the same
// code. The data is acyclic on purpose: reference counting without a cycle collector frees all of it.
//   requests: each operation builds a small graph (an order with lines and strings), stores it in a ring of
//             recent orders (dropping the one it replaces) and reads a few old ones. Every operation is timed.
//   release:  a tree of 2^20 nodes and a list of 1M nodes are built, then dropped; the drop alone is timed.
class Line(val sku: String, val qty: Int, val price: Long)

class Order(val id: Int, val customer: String) {
    val lines = ArrayList<Line>()
    var total = 0L
}

class Tree(val left: Tree?, val right: Tree?, val value: Int)

class Cell(val value: Int, val next: Cell?)

fun makeOrder(id: Int, seed: Int): Order {
    val o = Order(id, "customer-" + (seed % 1000))
    val n = 4 + seed % 13
    for (i in 0 until n) {
        val line = Line("sku-" + ((seed + i * 31) % 5000), 1 + i % 5, (100 + (seed + i) % 900).toLong())
        o.lines.add(line)
        o.total += line.qty * line.price
    }
    return o
}

fun buildTree(depth: Int, v: Int): Tree? = if (depth == 0) null else Tree(buildTree(depth - 1, v * 2), buildTree(depth - 1, v * 2 + 1), v)

fun sumTree(t: Tree?): Long = if (t == null) 0L else t.value + sumTree(t.left) + sumTree(t.right)

fun sortLongs(a: LongArray, lo0: Int, hi0: Int) {
    var lo = lo0
    var hi = hi0
    while (lo < hi) {
        val p = a[(lo + hi) ushr 1]
        var i = lo
        var j = hi
        while (i <= j) {
            while (a[i] < p) i++
            while (a[j] > p) j--
            if (i <= j) { val t = a[i]; a[i] = a[j]; a[j] = t; i++; j-- }
        }
        if (j - lo < hi - i) { sortLongs(a, lo, j); lo = i } else { sortLongs(a, i, hi); hi = j }
    }
}

fun main() {
    val ops = 400000
    val ring = ArrayList<Order?>()
    for (i in 0 until 4096) ring.add(null)
    val lat = LongArray(ops)
    var seed = 12345
    var checksum = 0L
    val t0 = System.nanoTime()
    for (i in 0 until ops) {
        val s = System.nanoTime()
        seed = seed * 1103515245 + 12345
        val k = (seed ushr 8) and 0x7fffff
        ring[i and 4095] = makeOrder(i, k)
        for (j in 0 until 4) {
            val old = ring[(k + j * 977) and 4095]
            if (old != null) checksum += old.total + old.lines.size + old.customer.length
        }
        lat[i] = System.nanoTime() - s
    }
    val t1 = System.nanoTime()
    sortLongs(lat, 0, ops - 1)
    println("checksum=$checksum nanos=${t1 - t0}")
    println("requests: ops=$ops ops_per_sec=${ops.toLong() * 1000000000L / (t1 - t0)} p50_ns=${lat[ops / 2]} p95_ns=${lat[ops * 95 / 100]} p99_ns=${lat[ops * 99 / 100]} p999_ns=${lat[ops / 1000 * 999]} max_ns=${lat[ops - 1]}")

    var tree = buildTree(20, 1)
    val treeSum = sumTree(tree)
    val r0 = System.nanoTime()
    tree = null
    val r1 = System.nanoTime()
    println("release: tree nodes=1048575 sum=$treeSum drop_ns=${r1 - r0}")

    var list: Cell? = null
    for (i in 0 until 1000000) list = Cell(i, list)
    val head = list!!.value
    val l0 = System.nanoTime()
    list = null
    val l1 = System.nanoTime()
    println("release: list nodes=1000000 head=$head drop_ns=${l1 - l0}")
    // The ring is dropped at exit; its orders are released by the count, never left to a collector.
    var live = 0
    for (o in ring) if (o != null) live++
    println("ring live=$live")
}
