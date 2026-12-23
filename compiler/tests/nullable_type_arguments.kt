// Casts to a type parameter whose argument is nullable: null passes through.
class Cell<T>(val v: T?, val error: String?) {
    fun orNull(): T? = if (error == null) v else null
    fun value(): T { return v as T }
    fun or(d: T): T = if (error == null) v as T else d
    fun <X> fold(s: (T) -> X, g: (String) -> X): X { val e = error; return if (e == null) s(v as T) else g(e) }
    fun each(a: (T) -> Unit): Cell<T> { if (error == null) a(v as T); return this }
    override fun toString(): String = if (error == null) "S($v)" else "F($error)"
}

fun <T> cast(x: Any?): T = x as T

fun main() {
    val n = Cell<Int?>(null, null)
    println(n.orNull())
    println(n.value())
    println(n.or(3))
    println(n.fold({ if (it == null) "none" else "some" }, { it }))
    n.each { println(it) }
    println(n)
    println(Cell<Int?>(null, "bad").or(3))
    println(Cell<Int?>(5, null).value())
    println(Cell<Int>(5, null).value() + 1)
    println(Cell<String?>(null, null).value())
    println(Cell<String?>("s", null).value())
    println(Cell<Long?>(null, null).value())
    println(Cell<List<Int>?>(null, null).value())
    println(cast<Int?>(null))
    println(cast<Int?>(7))
    println(cast<String?>(null))
    println(cast<Int>(4))
}
