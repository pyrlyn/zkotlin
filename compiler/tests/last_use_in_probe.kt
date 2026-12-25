// The last use of a variable inside an expression that is first compiled only to learn its type: the variable is still
// released (checked by the leak check).
class Cat(val name: String)
class Box<T>(val items: T)
fun <T> first(xs: List<T>): T = xs[0]

fun inConstructor(): Int {
    val cat = Cat("tom")
    println(cat.name)
    return Box(listOf(Cat("a"), cat)).items.size
}

fun inLambda(): Int {
    val cat = Cat("kit")
    println(cat.name)
    val make = { listOf(cat).size }
    return make()
}

fun inMap(): Int {
    val cat = Cat("bob")
    println(cat.name)
    return mapOf("a" to listOf(cat), "b" to listOf(Cat("c"))).size
}

fun inBranch(yes: Boolean): String {
    val cat = Cat("leo")
    val other = Cat("max")
    return first(if (yes) listOf(cat, other) else listOf(other)).name
}

fun main() {
    println(inConstructor())
    println(inLambda())
    println(inMap())
    println(inBranch(true) + inBranch(false))
}
