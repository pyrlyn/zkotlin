// A lambda after the arguments of a constructor, and constructors told apart by their arguments.
class Box<T>(val v: T, val f: (T) -> T) { fun run() = f(v) }
class Pick<A, B>(val a: A, val f: (A) -> B) { val b: B = f(a) }
class Lazy<T>(val init: () -> T) { fun get(): T = init() }
class Button(val text: String, val onClick: () -> Unit)
class P {
    val a: Int
    val b: String
    constructor() { a = 1; b = "none" }
    constructor(x: Int) { a = x; b = "int" }
    constructor(s: String) { a = s.length; b = s }
}
fun sq(x: Int) = x * x
fun sq(x: String) = x + x

fun main() {
    println("${Box(5) { it + 1 }.run()} ${Box("a") { it + 1 }.run()} ${Box(5, { x: Int -> x + 3 }).run()} ${Box<String>("x") { it + it }.run()}")
    val p = Pick(listOf(1, 2)) { it.size.toString() + "!" }
    println("${p.a} ${p.b.length} ${p.b}")
    println(Lazy { "late" }.get())
    var clicks = 0
    val b = Button("ok") { clicks++ }
    b.onClick(); b.onClick()
    println("${b.text} $clicks")
    for (q in listOf(P(), P(5), P("abc"))) println("${q.a} ${q.b}")
    // A reference to an overloaded function takes the overload for the elements.
    println("${listOf(1, 2).map(::sq)} ${listOf("a").map(::sq)}")
    println("${compareValues(null, 1)} ${compareValues(2, 1)} ${compareValues("a", null)} ${compareValues("a", "b")}")
}
