// Results and properties without a declared type: of branches with different types, and of `null`.
class Mixed(val c: Boolean) {
    val direct = if (c) "s" else false
    val called = f()
    fun f() = if (c) 1 else "t"
    val generic = g(2)
    fun <T> g(t: T) = if (c) t else "u"
}

fun top(c: Boolean) = when { c -> 'c'; else -> 2.5 }
val first = top(true)
val second = if (first is Char) listOf(first) else "none"

class Nulls {
    val none = null
    val called = f()
    fun f() = null
    val generic = id(null)
    fun <T> id(t: T) = t
    val text: String? = f()
}

interface Source { fun number(): Int?; fun text(): String?; fun list(): List<Int>? }
open class Base { open fun size(): Int? = 1 }
class Empty : Base(), Source { override fun size() = null; override fun number() = null; override fun text() = null; override fun list() = null }
class Full : Source { override fun number() = 1; override fun text() = "b"; override fun list() = listOf(1) }

class Box<T>(val v: T) { fun get() = v; fun both() = v to v }
fun <T> opt(x: T? = null) = x
fun <T> pick(a: T, b: T) = a ?: b
fun nothing() = null
val global = nothing()

fun main() {
    for (m in listOf(Mixed(true), Mixed(false))) println("${m.direct} ${m.called} ${m.generic}")
    println(first)
    println(top(false))
    println(second)

    val n = Nulls()
    println("${n.none} ${n.called} ${n.f()} ${n.generic} ${n.text}")
    println(n.text?.length)
    println(n.none == null)
    for (x in listOf<Source>(Empty(), Full())) println("${x.number()} ${x.text()} ${x.list()}")
    for (x in listOf(Base(), Empty())) println(x.size())
    println(opt(null))
    println(opt<Int>())
    println(opt(3))
    println(pick(null, null))
    println(pick(null, 3))
    println(Box(null).get())
    println(Box(null).both())
    println(global)
    println(global == null)
}
