// `a?.b = x`: with a null receiver neither the value nor the assignment is evaluated.
import kotlinx.coroutines.*

class Node(val name: String) {
    var prev: Node? = null
    var count = 0
    var text = ""
    var ratio: Double? = null
    val items = mutableListOf<Int>()
    lateinit var late: String
    var logged = 1
        set(v) { println("set $v"); field = v }
}

class Box<T>(var x: T)
interface Holder { var v: Int }
class Held(override var v: Int) : Holder

var top: Node? = null

fun find(n: Node?): Node? { println("find"); return n }
fun value(x: Int): Int { println("value $x"); return x }
fun fill(h: Node?, other: Node) {
    h?.prev = other
    h?.count = 3
    h?.text = "x" + other.name
    h?.ratio = 2.5
    h?.late = "l"
    h?.logged = 5
}
fun <T> put(b: Box<T>?, x: T) { b?.x = x }
fun early(n: Node?): String { n?.count = if (n != null && n.count > 30) return "early" else 31; return "end" }
suspend fun later(x: Int): Int { delay(5); println("later $x"); return x }

fun main() {
    val a = Node("a")
    val b = Node("b")
    val none: Node? = null
    fill(a, b)
    fill(null, a)
    println("${a.prev?.name} ${a.count} ${a.text} ${a.ratio} ${a.late} ${a.logged}")

    find(a)?.count = value(7)
    find(none)?.count = value(8)
    find(a)?.count += value(2)
    find(none)?.count += value(3)
    println(a.count)
    find(a)?.items += 4
    none?.items += value(5)
    println(a.items)

    a.prev?.prev?.count = value(9)
    a.prev?.prev = a
    a.prev?.prev?.count = 6
    println(a.count)

    var n: Node? = a
    n?.count++
    println(n?.count++)
    println(none?.count++)
    println(a.count)
    n?.prev = null
    println(a.prev)
    n = null
    n?.count = value(10)

    val held = Held(1)
    val holder: Holder? = held
    holder?.v = 4
    println(held.v)
    val box = Box(1)
    put(box, 2)
    put(null, 3)
    println(box.x)

    top?.count = value(11)
    top = b
    top?.count = 12
    println(b.count)
    println(early(b))
    println(early(b))
    println(early(null))

    runBlocking {
        val some: Node? = b
        some?.count = later(13)
        none?.count = later(14)
        println(some?.count)
    }
    val set = { x: Int -> top?.count = x }
    set(15)
    println(b.count)
    listOf(a, null, b).forEach { it?.count = 20 }
    println(a.count + b.count)
    b.prev = null
}
