// A lambda holds the object around it only when it uses it: calling a method of the same name on something else is no use.
abstract class Source<T>(val run: (T) -> Unit) {
    abstract fun follow(value: T, before: (T) -> Unit)
}
class Printer<T> : Source<T>({ v: T -> println("printer $v") }) {
    override fun follow(value: T, before: (T) -> Unit) { before(value); println("follow $value") }
}
class Wrapped<T>(val src: Source<T>, val action: (T) -> Unit) : Source<T>({ v: T -> src.follow(v, action) }) {
    override fun follow(value: T, before: (T) -> Unit) { src.follow(value) { before(it); action(it) } }
}

class Pipe(val name: String) { fun send(x: Int) = println("$name $x") }
class Owner(pipe: Pipe) {
    val base = 10
    val forward: (Int) -> Unit = { pipe.send(it) }
    fun send(x: Int) = println("owner $x")
}

// These do use the object: a function with a receiver held by it, called as a member of something else.
class Scale(val f: Int.(Int) -> Int) {
    val k = 3
    fun direct(): (Int) -> Int = { it.f(2) }
    fun both(): (Int) -> Int = { it.f(k) }
}
class Text(val s: String) {
    fun size() = s.length
    fun lengths(xs: List<String>): () -> List<Int> = { xs.map { Text(it).size() + size() } }
}

fun main() {
    val w = Wrapped(Printer<Int>()) { println("action $it") }
    w.run(1); w.follow(2) { println("before $it") }
    val o = Owner(Pipe("pipe")); o.forward(3); o.send(o.base)
    val s = Scale { this * it }
    println("${s.direct()(5)} ${s.both()(5)}")
    println(Text("abc").lengths(listOf("d", "ef"))())
}
