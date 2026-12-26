// A value of the type `I & J` as the parameter, the capture and the result of a lambda.
interface I { fun i(): String }
interface J { fun j(): String }
class A : I, J {
    override fun i() = "A.i"
    override fun j() = "A.j"
}
class B : I, J {
    override fun i() = "B.i"
    override fun j() = "B.j"
}

class Box<T>(var value: T) {
    fun put(x: T) { value = x }
}

fun <T> first(a: T, b: T): T = a
fun <T> fill(x: T, f: Box<T>.() -> Unit): Box<T> = Box(x).apply(f)

fun main() {
    val both = first(A(), B())
    val name = { both.i() + both.j() }
    println(name())
    println(both.let { it.j() })
    val box = fill(both) { put(both) }
    println(box.value.i())
}
