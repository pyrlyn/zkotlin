// The `T` of a `vararg xs: T` is that of the called function: neither a class of the program named `T` nor the
// caller's own type parameter.

class T(val v: Int)

fun <T> all(vararg xs: T): List<T> {
    val r = ArrayList<T>()
    for (x in xs) r.add(x)
    return r
}

fun <T> tagged(x: T): String = "$x" + all(1, 2)

fun main() {
    println(all(3, 4))
    println(all<Any>(1, "a"))
    println(all<String>().size)
    println(all(T(5))[0].v)
    println(tagged("t"))
}
