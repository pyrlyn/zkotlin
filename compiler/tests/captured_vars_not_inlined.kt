// A lambda passed to a function that only shares its name with an inlined one (`forEach`, `map`, `filter`, `count`,
// `sumOf`) is a closure: the variables it assigns, or that are reassigned after it is created, are shared with it.
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking

class Pair3(val a: Int, val b: Int, val c: Int) {
    fun forEach(f: (Int) -> Unit) { f(a); f(b); f(c) }
    fun map(f: (Int) -> Int) = Pair3(f(a), f(b), f(c))
    fun count(f: () -> Unit) { f() }
}

class Keeper {
    var kept: (() -> Unit)? = null
    fun forEach(f: () -> Unit) { kept = f }
}

fun total(p: Pair3): Int {
    var sum = 0
    p.map { sum += it; sum }.forEach { sum += it }
    return sum
}

fun later(): String {
    var text = "early"
    val k = Keeper()
    k.forEach { text += "!"; println(text) }
    text = "late"
    k.kept!!()
    k.kept!!()
    return text
}

fun main() {
    println(total(Pair3(1, 2, 3)))
    println(later())

    var calls = 0
    Pair3(1, 2, 3).count { calls++ }
    println(calls)

    var seen = 0
    val kept = sequenceOf(1, 2, 3, 4).filter { seen++; it % 2 == 0 }.map { seen += 10; it * it }
    println(seen)
    println(kept.toList())
    println(seen)

    var acc = 0
    (0..4).asSequence().withIndex().forEach { (index, elem) -> acc = acc * 10 + index * elem }
    println(acc)

    var factor = 1
    val scaled = sequenceOf(1, 2).map { it * factor }
    factor = 10
    println(scaled.toList())

    var inList = 0
    listOf(1, 2, 3).forEach { inList += it }
    println(inList)

    var collected = 0
    runBlocking { flowOf(1, 2, 3).map { collected += it; it }.collect { collected += 100 } }
    println(collected)
}
