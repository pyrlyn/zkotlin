class Box<T>(var v: T)

@Suppress("UNCHECKED_CAST")
fun <T> id(value: Any?): T {
    val x = value as T
    return x
}

@Suppress("UNCHECKED_CAST")
fun <T> put(box: Box<T>, value: Any?) {
    val x = value as T
    box.v = x
}

@Suppress("UNCHECKED_CAST")
fun <T> call(value: Any?, f: (T) -> String): String {
    val x = value as T
    return f(x)
}

@Suppress("UNCHECKED_CAST")
fun <T> wrap(value: Any?): List<T> {
    val x = value as T
    return listOf(x)
}

@Suppress("UNCHECKED_CAST")
fun <T> narrowed(value: Any?): T {
    value as T
    return value
}

@Suppress("UNCHECKED_CAST")
fun <T> same(value: Any?, other: T): Boolean {
    val x = value as T
    return x == other
}

fun main() {
    println(id<String>("abc").length)
    println(id<Int>(5) + 1)
    val box = Box("q")
    put(box, "zz")
    println(box.v.length)
    println(call<Int>(4) { "n" + (it + 1) })
    println(wrap<Int>(7)[0] + 1)
    println(narrowed<String>("four").length)
    println(same<Int>(3, 3))
    println(same<String>("a", "b"))
    println(same<Int?>(null, null))
}
