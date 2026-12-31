value class Wrapped<T>(val x: T)

fun get(): Wrapped<String?>? = Wrapped(null)

fun main() {
    val s = get()
    println(s == Wrapped(null))
    println(s != Wrapped("ok"))
    println(s == null)
}
