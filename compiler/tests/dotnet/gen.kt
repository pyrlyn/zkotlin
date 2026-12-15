fun <T> id(x: T): T = x
fun ident(x: Int): Int = x

class Box<T>(val v: T) {
    fun map(f: (T) -> Int): Int = f(v)
}

class Holder(val f: (Int) -> Int)

fun bump(): () -> Int {
    var n = 10
    return { n = n + 1; n }
}

fun words(): () -> String {
    var s = "a"
    return { s = s + "b"; s }
}

fun apply(f: (Int) -> Int, x: Int): Int = f(x)

fun String.twice(): String = this + this
fun on(s: String, f: String.() -> Int): Int = s.f()

fun interface Adder { fun add(x: Int): Int }
fun useSam(a: Adder): Int = a.add(3)

inline fun <reified T> holds(x: Any): Boolean = x is T
inline fun <reified T> cast(x: Any): T = x as T

fun pick(flag: Boolean): (Int) -> Int = if (flag) ({ x: Int -> x + 1 }) else ({ x: Int -> x * 2 })

class Host(val base: Int) {
    fun close(): (Int) -> Int = { it + base }
}

fun main() {
    println(id(7))
    println(id("ab"))
    println(Box(4).v)
    println(Box("z").map { it.length })
    val f = bump()
    println(f())
    println(f())
    val w = words()
    println(w())
    println(w())
    println(apply({ it * 3 }, 4))
    println(on("xy", { length }))
    println("k".twice())
    println(useSam { it + 10 })
    val n: Any = 5
    val s: Any = "no"
    val t: Any = "yes"
    println(holds<Int>(n))
    println(holds<Int>(s))
    println(holds<String>(t))
    println(cast<Int>(n))
    val g = pick(true)
    val h = pick(false)
    println(g(5))
    println(h(5))
    println(Host(100).close()(7))
    println(Holder { it + 4 }.f(2))
    val ref = ::ident
    println(ref(8))
    val len = String::length
    println(len("abcd"))
    val bound = "hi"::plus
    println(bound("!"))
}
