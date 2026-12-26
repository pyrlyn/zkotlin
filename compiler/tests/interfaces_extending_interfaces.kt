// Interfaces that extend `Iterable`, `Comparable` and other interfaces: functions for the super-interface work on a value
// of the sub-interface, members that override may leave out their type, and `hashCode`, `equals` and `toString` need no
// declaration.
interface Stack<T> : Iterable<T> {
    val size: Int
    fun push(x: T): Stack<T>
    fun pop(): Pair<T, Stack<T>>?
    fun isEmpty() = size == 0
}

class Cons<T>(private val head: T, private val tail: Stack<T>) : Stack<T> {
    override val size = tail.size + 1
    override fun push(x: T): Stack<T> = Cons(x, this)
    override fun pop() = head to tail
    override fun iterator(): Iterator<T> = iterator { yield(head); yieldAll(tail) }
}

class Empty<T> : Stack<T> {
    override val size = 0
    override fun push(x: T): Stack<T> = Cons(x, this)
    override fun pop(): Pair<T, Stack<T>>? = null
    override fun iterator() = emptyList<T>().iterator()
}

fun <T> stackOf(vararg xs: T): Stack<T> = xs.fold(Empty<T>() as Stack<T>) { s, x -> s.push(x) }

fun <T, R : Comparable<R>> Iterable<T>.largest(default: R, f: (T) -> R): R {
    var best = default
    for (x in this) { val v = f(x); if (v > best) best = v }
    return best
}

interface Ranked<T : Comparable<T>> : Comparable<Ranked<T>> {
    val rank: T
    override fun compareTo(other: Ranked<T>): Int = rank.compareTo(other.rank)
}

class ByNumber(override val rank: Int) : Ranked<Int>

interface Version : Comparable<Version> {
    val number: Int
    override operator fun compareTo(other: Version) = number - other.number
}

class Release(override val number: Int) : Version

interface Sized { val size: Int; val name: String get() = "sized"; fun next() = 1 }
interface Fixed : Sized {
    override val size get() = 7
    override val name get() = "fixed" + size
    override fun next() = size + 1
}

class Seven : Fixed
class One : Sized { override val size = 1 }

interface Named<T> { val value: T }
interface Label : Named<String> { val color: Int }
class Tag(override val value: String, override val color: Int) : Label

fun <T> Named<T>.twice() = listOf(value, value)
fun <T> valueOf(n: Named<T>): T = n.value
val Sized.doubled get() = size * 2

class Key(override val size: Int) : Sized { override fun hashCode() = size * 7 }

fun main() {
    val s = stackOf(1, 2, 3)
    println("${s.toList()} ${s.size} ${s.pop()?.first} ${s.pop()?.second?.pop()?.first} ${stackOf<Int>().pop()} ${s.isEmpty()}")
    for ((i, x) in s.withIndex()) print("$i:$x ")
    println(s.sum())
    println("${s.largest(0) { it * 10 }} ${stackOf("a").largest("") { it + it }}")

    println(ByNumber(1) < ByNumber(2))
    println(listOf(ByNumber(3), ByNumber(1)).min().rank)
    println(listOf<Version>(Release(3), Release(1)).sorted().map { it.number })

    val fixed: Sized = Seven()
    println("${fixed.size} ${fixed.name} ${fixed.next()} ${fixed.doubled}")
    println(One().name + One().next())

    val label: Label = Tag("q", 4)
    println("${label.twice()} ${valueOf(label)}")

    val a: Sized = One()
    val b: Sized = One()
    println("${a == b} ${a.equals(b)} ${a.equals(a)} ${a.hashCode() == a.hashCode()} ${setOf(a, b, a).size}")
    println("${(a to 1) == (a to 1)} ${(a to b).hashCode() == (a to b).hashCode()} ${a.toString() == "$a"}")
    val key: Sized = Key(3)
    println("${key.hashCode()} ${(key to 1).hashCode()}")
}
