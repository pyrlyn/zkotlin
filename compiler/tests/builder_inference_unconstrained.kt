// A builder lambda that uses its receiver but says nothing about its type parameter: `Any?`. The receiver can be cast to
// a subclass with a star. `D<P>().apply(f)` keeps its type when `Any` is loaded.
open class Buildee<T> {
    private var held: T? = null
    fun get(): T? = held
    fun touch() { println("touched") }
}
class Derived<T> : Buildee<T>() { fun own() = "derived" }

fun <P> build(f: Buildee<P>.() -> Unit): Buildee<P> = Derived<P>().apply(f)

fun main() {
    val b = build {
        this as Derived<*>
        get()
        touch()
    }
    println(b.get())
    val c = build { get() }
    println((c as Derived<*>).own())
    val xs: List<Any> = listOf(1, "a")
    println(xs)
    println(build<Int> { println("int " + get()) }.get())
}
