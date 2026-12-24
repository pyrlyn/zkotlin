import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

fun numbers() = flow { for (i in 1..5) { emit(i); delay(1) } }
fun failing() = flow { emit(1); emit(2); throw IllegalStateException("broken") }

fun main() = runBlocking {
    failing().catch { e -> println("caught ${e.message}"); emit(-1) }.collect { println(it) }
    // An exception of the collector is not the business of `catch`.
    try { numbers().catch { println("never") }.collect { if (it == 2) throw IllegalArgumentException("collector") } } catch (e: IllegalArgumentException) { println(e.message) }
    println(numbers().catch { println("never") }.take(2).toList())
    numbers().onStart { println("start"); emit(0) }.onCompletion { cause -> println("done $cause") }.take(9).collect { print("$it ") }
    try { failing().onCompletion { cause -> println("done ${cause?.message}") }.collect { } } catch (e: IllegalStateException) { println("rethrown") }
    println(emptyFlow<Int>().onEmpty { emit(7) }.toList())
    var tries = 0
    println(flow { tries++; if (tries < 3) throw IllegalStateException("try $tries"); emit(tries) }.retry(5).toList())
    println(flow<Int> { throw IllegalStateException("again") }.retry(2) { println("retry ${it.message}"); true }.catch { println("gave up") }.toList())
    println(numbers().takeWhile { it < 4 }.toList() + numbers().dropWhile { it < 4 }.toList())
    println(numbers().filterNot { it % 2 == 0 }.mapNotNull { if (it == 3) null else "n$it" }.toList())
    println(numbers().withIndex().map { it.index * it.value }.toList())
    println(numbers().scan(0) { a, b -> a + b }.toList())
    println(numbers().runningFold("") { a, b -> a + b }.last())
    println(flowOf(1, 1, 2, 2, 1).distinctUntilChanged().toList())
    println(flowOf("a", "b", "cc").distinctUntilChangedBy { it.length }.toList())
    println(numbers().reduce { a, b -> a * b })
    println("${numbers().firstOrNull()} ${emptyFlow<String>().firstOrNull()} ${flowOf(4).single()} ${emptyFlow<Int>().lastOrNull()}")
    println(flowOf(3, 1, 3).toSet())
    try { flowOf(1, 2).single() } catch (e: IllegalArgumentException) { println(e.message) }
    try { emptyFlow<Int>().reduce { a, b -> a + b } } catch (e: NoSuchElementException) { println(e.message) }
    numbers().collectIndexed { i, v -> print("$i:$v ") }
    println()
    flow { emitAll(flowOf(1, 2)); emit(3) }.flowOn(Dispatchers.Default).collect { print("$it ") }
    println()
    println(channelFlow { launch { send(1) }; launch { delay(5); send(2) } }.toList())
    flow { for (i in 1..3) { println("emit $i"); emit(i) } }.buffer().collect { delay(10); println("got $it") }
    println(flow { for (i in 1..5) { emit(i); delay(10) } }.conflate().onEach { delay(25) }.toList())
    flow { emit(1); delay(5); emit(2) }.collectLatest { delay(10); println("latest $it") }
    println(flow { emit(1); delay(5); emit(2) }.mapLatest { delay(10); it * 2 }.toList())
    numbers().onEach { print("<$it>") }.launchIn(this).join()
    println()
}
