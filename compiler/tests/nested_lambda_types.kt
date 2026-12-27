// A lambda that is the result of another lambda (or of a branch in it) takes its parameter types from the function type.
class Op(val name: String, val make: (Int) -> (Int) -> Int)

fun curry(f: (Int, Int) -> Int): (Int) -> (Int) -> Int = { a -> { b -> f(a, b) } }

fun <A, B, C> curried(f: (A, B) -> C): (A) -> (B) -> C = { a -> { b -> f(a, b) } }

fun step(up: Boolean): (Int) -> Int = if (up) { { x -> x + 1 } } else { { x -> x - 1 } }

fun scale(k: Int): (Int) -> Int = when (k) {
    0 -> { { x -> x } }
    1 -> ({ x -> x * 2 })
    else -> { { it * k } }
}

fun returned(k: Int): (String) -> (Int) -> String {
    val sep = "-"
    return { s -> { n -> s + sep + (n + k) } }
}

fun main() {
    val minus: (Int) -> (Int) -> Int = { a -> { b -> a - b } }
    println(minus(5)(3))
    val digits: (Int) -> (Int) -> (Int) -> Int = { a -> { b -> { c -> a * 100 + b * 10 + c } } }
    println(digits(1)(2)(3))
    println(curry { x, y -> x * y }(3)(4))
    println(curried { x: Int, y: String -> y + x }(3)("n"))
    println("${step(true)(3)} ${step(false)(3)} ${scale(0)(4)} ${scale(1)(4)} ${scale(5)(4)}")
    println(returned(1)("a")(2))
    val ops = listOf(Op("add") { a -> { b -> a + b } }, Op("mul") { a -> { it * a } })
    for (o in ops) println(o.name + " " + o.make(3)(4))
    val named: Map<String, (Int) -> () -> String> = mapOf("x" to { n -> { "x$n" } })
    println(named["x"]!!(5)())
    val turn: (Boolean) -> (Int) -> Int = { u -> if (u) { { x -> x + 1 } } else { { x -> x - 1 } } }
    println("${turn(true)(1)} ${turn(false)(1)}")
}
