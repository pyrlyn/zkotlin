// A lambda calls member extensions of the object around it.
data class Account(val id: Int, val balance: Long = 0)

class Bank {
    fun all(s: Map<Int, Account>) = listOf(4L, 5L).fold(s) { t, e -> t.change(1) { copy(balance = balance + e) } }
    private inline fun Map<Int, Account>.change(id: Int, f: Account.() -> Account) = this + (id to (this[id] ?: Account(id)).f())
}
class Scale(val k: Int) {
    fun sum(s: Int) = listOf(4L).fold(s) { t, e -> t.scaled(2) + e.toInt() }
    fun lambda(s: Int) = listOf(4L).fold(s) { t, e -> t.by { it * k } + e.toInt() }
    fun receiver(s: Int) = listOf(4L).fold(s) { t, e -> t.on { this * k } + e.toInt() }
    fun nested(): () -> (() -> Int) = { { 7.scaled(3) + 1.size } }
    fun operators() = listOf(1, 2).map { x -> "a" * x }
    private fun Int.scaled(n: Int): Int = this * n * k
    private fun Int.by(f: (Int) -> Int): Int = f(this)
    private fun Int.on(f: Int.() -> Int): Int = this.f()
    private val Int.size get() = this + k
    private operator fun String.times(n: Int) = repeat(n + k)
}

fun main() {
    println(Bank().all(emptyMap()))
    val s = Scale(3)
    println(s.sum(3)); println(s.lambda(3)); println(s.receiver(3)); println(s.nested()()()); println(s.operators())
}
