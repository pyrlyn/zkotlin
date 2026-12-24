import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class Name(val text: String)

fun ticks(name: String, step: Long, n: Int): Flow<String> = flow { for (i in 1..n) { delay(step); emit(name + i) } }

fun main() = runBlocking {
    println(flowOf(listOf(1, 2, 3)).map { delay(1); it * 2 }.filter { yield(); it != 4 }.toList())
    println(flowOf(listOf(1, 2, 3)).fold(0) { acc, x -> delay(1); acc + x })

    println(flowOf(listOf("a", "b")).flatMapConcat { ticks(it, 5, 2) }.toList())
    println(flowOf(listOf("a", "b")).flatMapMerge { ticks(it, if (it == "a") 5 else 3, 3) }.toList())
    println(flowOf(listOf("a", "b", "c")).flatMapMerge(1) { ticks(it, 5, 2) }.toList())
    println(ticks("x", 10, 3).flatMapLatest { ticks(it + "-", 4, 5) }.toList())

    val endless = flow { var i = 0; try { while (true) { emit(i); i++ } } finally { println("upstream stopped at " + i) } }
    println(endless.zip(flowOf(listOf("p", "q"))) { n, s -> s + n }.toList())
    println(flowOf(listOf("p", "q")).zip(endless) { s, n -> Name(s + n) }.map { it.text }.toList())
    println(endless.zip(endless) { a, b -> a + b }.take(3).toList())

    println(ticks("a", 10, 3).combine(ticks("b", 15, 2)) { a, b -> a + b }.toList())
    println(ticks("a", 10, 3).combine(ticks("b", 15, 2)) { a, b -> a + b }.first())

    try { flowOf(listOf(1, 2)).flatMapMerge { x -> flow { if (x == 2) throw IllegalStateException("inner " + x); emit(x) } }.collect { println(it) } }
    catch (e: IllegalStateException) { println(e.message) }
    try { ticks("z", 1, 3).zip(ticks("y", 1, 3)) { a, b -> a + b }.collect { throw IllegalArgumentException("collector " + it) } }
    catch (e: IllegalArgumentException) { println(e.message) }

    val job = launch { coroutineScope { launch { try { delay(1000) } finally { println("child cancelled") } }; delay(500) } }
    delay(1)
    job.cancel(); job.join()
    println("done")
}
