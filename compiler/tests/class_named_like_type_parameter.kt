// Classes called A, B and C next to the library's Pair, Triple and `to`, and library functions called without a receiver.
data class A(val b: Int)
class B(val v: Int) { override fun toString() = "B$v" }
class C

fun Map<Int, A>.change(id: Int, f: A.() -> A) = this + (id to getValue(id).f())
fun Map<Int, A>.with(id: Int, f: (A) -> A) = this + (id to f(getValue(id)))

class Accounts {
    private val all get() = mapOf(1 to A(1)).let { s -> s.next(1) { copy(b = b + 1) } }
    private inline fun Map<Int, A>.next(id: Int, f: A.() -> A) = this + (id to getValue(id).f())
    fun show() = println(all)
}

fun main() {
    println(mapOf(1 to A(2)).change(1) { copy(b = 7) })
    println(mapOf(1 to A(2)).with(1) { it.copy(b = 8) })
    val f: (A) -> A = { it.copy(b = 9) }
    println(1 to f(A(1)))
    println(Triple(A(1), B(2), C() is C))
    println(listOf(A(1) to B(3), A(2) to B(4)).unzip())
    Accounts().show()
}
