import kotlinx.coroutines.*

// A lambda's own variables hide the members of the class around it that have the same name.
fun call(f: (Int) -> Int): Int = f(1)
class A(val x: Int) {
    var y = 100
    fun size() = 7
    fun declared(): Int = call { val x = it + 1; x * 10 }
    fun assigned(): Int { val r = call { var y = 5; y += it; y }; return r + y }
    fun method(): Int = call { val size = 3; size + size() }
    fun nested(): Int = call { a -> val x = a + 1; call { b -> x + b } }
    fun loop(): Int = call { var s = 0; for (x in 1..3) s += x; s + x }
    fun param(): Int = call { a -> listOf(1, 2).map { x -> x + a }.sum() + x }
    fun before(): Int = call { val r = x; val x = 2; r + x }
    fun pair(): Int = call { val (x, y) = Pair(3, 4); x * y }
    fun caught(): Int = call { try { throw IllegalStateException("e") } catch (x: IllegalStateException) { x.message!!.length } }
}

class Out<T>(val sink: suspend (T) -> Unit) { suspend fun emit(x: T) { sink(x) } }
class Src<T>(val run: suspend (Out<T>) -> Unit) { suspend fun each(f: suspend (T) -> Unit) { run(Out<T>(f)) } }
suspend fun <T> Src<T>.last(): T { val r = ArrayList<T>(); each { r.add(it) }; return r[r.size - 1] }
fun <T> Src<T>.changes(): Src<T> { val src = this; return Src<T> { out -> val last = ArrayList<T>(); src.each { if (last.size == 0) { last.add(it); out.emit(it) } else if (last[0] != it) { last[0] = it; out.emit(it) } } } }

// A generic extension whose result nests the receiver type.
class Box<T>(val v: T)
fun <T> Box<T>.boxed(): Box<Box<T>> = Box(this)
fun <T> Box<T>.listed(): Box<List<T>> = Box(listOf(v))

// Arguments of a base class constructor: lambdas without parameter types, conversions and default values.
open class Handler<T>(val name: String, val f: (T) -> String, val xs: List<Int?> = listOf(1, null)) { fun run(x: T) = name + f(x) + xs }
class Length : Handler<String>("len ", { "${it.length}" })
class Twice(k: Int) : Handler<Int>("twice ", { x -> "${x * 2 * k}" }, listOf(3))
class None : Handler<Int>("empty ", { "$it" }, emptyList())
open class Num(val l: Long, val d: Double?)
class One : Num(1, null)
class Two(x: Int?) : Num(x!!.toLong(), 2.5)

fun main() = runBlocking {
    val a = A(1000)
    println(a.declared()); println(a.assigned()); println(a.method()); println(a.nested()); println(a.loop())
    println(a.param()); println(a.before()); println(a.pair()); println(a.caught())
    Src<Int> { it.emit(1); it.emit(1); it.emit(2) }.changes().each { println(it) }
    println(Box(1).boxed().v.v)
    println(Box("a").boxed().boxed().v.v.v)
    println(Box(2).listed().v)
    println(Length().run("abc")); println(Twice(3).run(5)); println(None().run(5))
    println("${One().l} ${One().d} ${Two(4).l} ${Two(4).d}")
}
