// Checks against `Box<*>` and further checks of the same value.
open class Box<T>(val v: T)
class IntBox(v: Int) : Box<Int>(v) { fun twice() = v * 2 }
class Two<A, B>(val a: A, val b: B)
interface Src<T> { fun next(): T }
class S(val n: Int) : Box<String>("s"), Src<Int> { override fun next() = n }
val x: Any = IntBox(4)
fun both(a: Any): String {
    if (a is Box<*> && a is IntBox) return "int ${a.twice()} ${a.v + 1}"
    if (a is Box<*> && a is Src<*>) return "src ${a.next()}"
    if (a !is Box<*>) return "no"
    return "box ${a.v}"
}
fun nested(a: Any): String = when {
    a is Box<*> -> when (val v = a.v) { is Box<*> -> "box of box ${v.v}"; is Int -> "int ${v + 1}"; is String -> "text ${v.length}"; else -> "other" }
    a is Two<*, *> && a.a is Int -> "two ${(a.a as Int) + 1}"
    else -> "none"
}
fun main() {
    println(both(IntBox(3))); println(both(S(7))); println(both("q")); println(both(Box('c')))
    println(nested(Box(Box(1)))); println(nested(Box(4))); println(nested(Box("abc"))); println(nested(Box(1.5))); println(nested(Two(5, 6))); println(nested(1))
    if (x is Box<*> && x is IntBox) println(x.twice())
    val l: Any = x; if (l is Box<*>) { if (l is IntBox) println(l.twice()); println(l.v) }
}
