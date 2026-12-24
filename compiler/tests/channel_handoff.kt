import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*

// An element goes straight to the receiver that waited first, and its sender goes on without suspending.
suspend fun CoroutineScope.handoff() {
    val ch = Channel<Int>()
    val p = launch { for (i in 1..5) { println("send $i"); ch.send(i) }; println("closing"); ch.close() }
    for (x in ch) println("got $x")
    p.join()
    val two = Channel<Int>()
    val rs = List(2) { n -> launch { for (x in two) println("r$n $x") } }
    yield()
    for (i in 1..5) { println("s $i"); two.send(i) }
    two.close(); rs.forEach { it.join() }
    val pr = produce { for (i in 1..4) { println("make $i"); send(i) } }
    pr.consumeEach { println("use $it") }
    val slow = produce { for (i in 1..3) { println("make $i"); send(i) } }
    for (x in slow) { delay(5); println("use $x") }
    val c = Channel<Int>()
    val r = launch { try { c.receive() } catch (e: CancellationException) { println("cancelled"); throw e } }
    yield(); r.cancel(); 
    val t = launch { println("got ${c.receive()}") }
    c.send(9); t.join()
    flow { for (i in 1..3) { println("emit $i"); emit(i) } }.buffer(0).collect { println("col $it") }
}

suspend fun CoroutineScope.tries() {
    val ch = Channel<Int>(2)
    println("${ch.tryReceive().isSuccess} ${ch.tryReceive().isClosed}")
    ch.send(1); ch.send(2)
    println("${ch.tryReceive().getOrNull()} ${ch.tryReceive().getOrThrow()} ${ch.tryReceive().getOrNull()}")
    val r = Channel<String>()
    val s = launch { r.send("a"); println("sent"); r.send("b"); println("sent") }
    yield()
    println(r.tryReceive().getOrNull()); println(r.receive()); s.join()
    r.close()
    println("${r.tryReceive().isClosed} ${r.tryReceive().isFailure} ${r.tryReceive().exceptionOrNull()}")
    ch.close(IllegalStateException("why"))
    println(ch.tryReceive().exceptionOrNull()?.message)
    val a = flow { for (i in 1..4) { emit(i); delay(80) } }
    val b = flow { delay(40); for (c in listOf("a", "b")) { emit(c); delay(160) } }
    a.combine(b) { x, y -> "$x$y" }.collect { print("$it ") }
    println()
    println(flowOf(1, 2, 3).combine(flowOf("a", "b")) { x, y -> "$x$y" }.toList())
    println(flowOf(1, 2).combine(emptyFlow<Int>()) { x, y -> x + y }.toList())
    try { a.combine(flow<Int> { throw IllegalStateException("b fails") }) { x, y -> x + y }.collect { } } catch (e: IllegalStateException) { println(e.message) }
    println(a.combine(b) { x, y -> "$x$y" }.first())
}

fun main() = runBlocking {
    handoff()
    tries()
}
