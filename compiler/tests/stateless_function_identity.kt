fun empty(): () -> Unit = {}
fun captured(i: Int): () -> Int = { i }
fun overloaded(x: Int) = x
fun overloaded(x: String) = x
fun number(f: (Int) -> Int): Any = f
fun text(f: (String) -> String): Any = f

fun main() {
    val first = empty()
    val second = empty()
    println(first.hashCode() == second.hashCode())
    val a = number(::overloaded)
    val b = number(::overloaded)
    println(a == b)
    println(a.hashCode() == b.hashCode())
    println(a == text(::overloaded))
    println(captured(1)())
    println(captured(2)())
}
