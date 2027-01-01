// `Unit` as an object: as `Any`, its members, equality and identity, type tests and casts, results of Unit functions as values.
var trace = ""

fun log(s: String) { trace += s }
fun nothing() {}
fun show(x: Any?): String = "<$x>"
fun asAny(): Any = nothing()
fun asNullable(): Any? { return log("n") }
fun Unit.tag(): String = "tag " + this
fun Any.describe(): String = if (this is Unit) "unit" else "other"
fun <T> same(a: T, b: T): Boolean = a == b
fun kind(x: Any?): String = when (x) {
    null -> "null"
    Unit -> "Unit"
    is Int -> "Int"
    else -> "else"
}

// Branches of a Unit call and of other values make an Any.
fun pick(n: Int): String {
    val r = when (n) {
        0 -> "text"
        1 -> n + 10L
        2 -> listOf(1, 2)
        else -> log("p")
    }
    return r.toString()
}

fun sink(f: () -> Any?): String = show(f())
fun count(vararg xs: Unit, last: Any): String = "${xs.size} $last"

data class Holder(val v: Any?)
class Node(var next: Any?)

val first = log("a")
val second: Unit = log("b")
var third = Unit

fun main() {
    println(trace)
    println("$first $second $third")
    third = log("c")
    println(third == first)

    val x: Any = Unit
    println(x)
    println(x.toString() + " " + Unit.toString() + " " + nothing().toString())
    println(show(Unit) + show(nothing()) + show(asAny()) + show(asNullable()))

    println("${x == Unit} ${x != Unit} ${Unit == x} ${Unit == nothing()} ${nothing() == Unit}")
    println("${x === Unit} ${asAny() === Unit} ${x !== Unit} ${nothing() === Unit}")
    println("${x == "kotlin.Unit"} ${x == asNullable()} ${same(Unit, nothing())} ${same<Any?>(x, null)}")
    println(x.hashCode() == asAny().hashCode())

    println("${x is Unit} ${x is String} ${x !is Unit} ${nothing() is Any}")
    val text: Any? = "text"
    val none: Any? = null
    println("${text is Unit} ${none is Unit} ${none is Unit?} ${x is Unit?} ${text is Unit?}")
    println(listOf(x, text, none, 5).map { kind(it) })

    val back: Unit = x as Unit
    println(back)
    println("${x as? Unit} ${text as? Unit} ${x as? String} ${4 as? Unit} ${nothing() as? Int}")
    try {
        println(text as Unit)
    } catch (e: ClassCastException) {
        println("not a Unit")
    }

    println(Unit.tag() + ", " + nothing().tag())
    println(x.describe() + " " + Unit.describe() + " " + "s".describe())
    println((0..3).map { pick(it) })
    println(sink { nothing() } + sink { } + sink { 5 })
    println(count(Unit, nothing(), last = Unit))

    val h = Holder(Unit)
    println("$h ${h == Holder(nothing())} ${h == Holder(null)} ${h.copy(v = 1)}")
    val node = Node(Node(Unit))
    println((node.next as Node).next)
    node.next = nothing()
    println(node.next)
    val items = mutableListOf<Any>(1, Unit, "s")
    items.add(nothing())
    println("$items ${items.indexOf(Unit)} ${items.contains(Unit)} ${items.count { it == Unit }}")
    println(mapOf<String, Any>("k" to Unit))

    val n: Node? = node
    println("${n?.let { nothing() } == Unit} ${try { nothing() } finally { log("f") }} $trace")
}
