// A `var` that a lambda changes lives in a cell. Only its own uses read the cell: another variable of the same name does
// not, and a `var` declared inside a lambda gets a cell of its own.
class Box(var v: Int) { override fun toString() = "Box($v)" }

fun each(f: (Box) -> Unit) { f(Box(5)); f(Box(6)) }
fun pair(f: (Pair<Int, Int>) -> Unit) = f(Pair(3, 4))
fun call(f: () -> Unit) = f()

fun parameters() {
    var b = Box(1)
    call { b = Box(2) }
    each { b -> println(b) }
    each { b -> val c: Any = b; println(c) }
    println(b)
    var k = 10
    call { k += 1 }
    pair { (k, v) -> println(k + v) }
    listOf(1 to 2, 3 to 4).forEach { (k, v) -> print("${k * v} ") }
    println(k)
}

fun inner() {
    var s = "x"
    call { s += "y" }
    for (s in listOf("p", "q")) print("$s ")
    call { val s = 7; println(s + 1) }
    try { throw IllegalStateException("boom") } catch (s: IllegalStateException) { println(s.message) }
    if (s.length > 1) { println(s); val s = s.length + 0.5; println(s) }
    call { println(s); val s = 1; println(s) }
    when (s) { "xy" -> { val s = 'c'; println(s) } }
    println(s)
    var n = 0
    do { val n2 = n; call { n = n2 + 2 } } while (n < 5)
    println(n)
    var it = 1
    call { it += n }
    println(it)
}

fun insideLambda() {
    call {
        var n = 1
        val show = { println(n) }
        n = 2
        show()
    }
    val twice = { i: Int -> var last = i; val get = { last }; last = last * 2; get() }
    println(twice(4))
    var s = 1
    val both = { println(s); val s = 5; println(s) }
    s = 2
    both()
    val nested = {
        var log = ""
        val outer = { var log = "$log!"; val get = { log }; log += "?"; get() }
        log = "a"
        println(outer())
        log
    }
    println(nested())
}

fun main() {
    parameters()
    inner()
    insideLambda()
}
