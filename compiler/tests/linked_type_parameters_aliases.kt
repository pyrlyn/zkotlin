// Linked type parameters with constructors, generic type aliases, nested types and builder lambdas.
interface Shape { fun area(): Int }
class Sq(val a: Int) : Shape { override fun area() = a }
class Cell<K, V>(val k: K?, val v: V?) { fun put(x: K): String = "put $x" ; fun text() = "$k/$v" }
typealias IntCell<K> = Cell<K, Int>
typealias Swapped<A, B> = Cell<B, A>
fun <K : Any, V> empty(v: V): Cell<K, V> = Cell(null, v)
fun <S : Shape> shapes(): Cell<S, Int> = Cell(null, 3)
fun <K, V> use(c: Cell<K, V>): Cell<K, V> = c
fun <K : Any, V> strict(c: Cell<K, V>): String = c.text()
fun <K, V> pick(k: K, c: Cell<K, V>): String = c.put(k)
class Nest<T>(val c: T)
fun <K> deep(n: Nest<Cell<K, Int>>): String = n.c.text()
fun <K : Any> mk(): Nest<Cell<K, Int>> = Nest(Cell(null, 9))
class Reg<T> { var s = ""; fun <K> reg(c: Cell<K, T>): Cell<K, T> { s += c.text(); return c } ; fun set(t: T) { s += t } }
fun <T> registry(f: Reg<T>.() -> Unit): Reg<T> { val r = Reg<T>(); r.f(); return r }
fun side(n: Int): Int { println("side $n"); return n }
fun <K, V> three(a: Int, c: Cell<K, V>, b: Int, d: Cell<K, V>): String = "$a$b" + c.text() + d.text()
fun main() {
    println(use(empty("v")).text())
    println(use(shapes()).text())
    println(strict(Cell(null, side(1))))
    println(strict(IntCell(null, 4)))
    println(pick("a", IntCell(null, 4)))
    println(pick("a", empty(side(4))))
    println(IntCell("k", 4).text())
    println(Swapped(1, "k").text())
    println(deep(mk()))
    println(registry { reg(empty("v")) }.s)
    println(registry { reg(empty(1)); set(5) }.s)
    println(three(1, empty(side(2)), 3, Cell("x", 4)))
}
