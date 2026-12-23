import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*

class Item(val id: Int)

suspend fun fill(out: SendChannel<Int>) { for (i in 1..3) out.send(i); out.close() }
suspend fun total(source: ReceiveChannel<Int>): Int { var s = 0; for (x in source) s += x; return s }

fun CoroutineScope.squares(n: Int): ReceiveChannel<Int> = produce { for (i in 1..n) send(i * i) }

fun main() = runBlocking {
    val rendezvous = Channel<Int>()
    launch { fill(rendezvous) }
    println(total(rendezvous))

    val unlimited = Channel<Item>(Channel.UNLIMITED)
    for (i in 0 until 100) unlimited.send(Item(i))
    unlimited.close()
    var last = -1
    for (item in unlimited) { if (item.id == 50) continue; if (item.id == 70) break; last = item.id }
    println(last)

    val conflated = Channel<String>(Channel.CONFLATED)
    conflated.send("old"); conflated.send("new")
    println(conflated.trySend("newest").isSuccess)
    println(conflated.receive() + " " + conflated.isEmpty)

    val buffered = Channel<Int>(Channel.BUFFERED)
    var accepted = 0
    while (buffered.trySend(accepted).isSuccess) accepted++
    println(accepted)
    println(buffered.close().toString() + " " + buffered.close())

    println(total(squares(4)))
    val words = produce(capacity = 1) { launch { delay(5); send("late") }; send("early") }
    words.consumeEach { println(it) }
    println(words.isClosedForReceive)

    val failed = Channel<Int>(1)
    failed.send(1)
    failed.close(IllegalArgumentException("cause"))
    println(failed.receive())
    try { failed.receive() } catch (e: IllegalArgumentException) { println("closed by " + e.message) }

    try {
        coroutineScope { val bad = produce<Int> { send(1); throw IllegalStateException("producer") }; for (x in bad) println(x) }
    } catch (e: IllegalStateException) { println("failed " + e.message) }

    val endless = produce<Item> { try { var i = 0; while (true) send(Item(i++)) } finally { println("stopped") } }
    println(endless.receive().id + endless.receive().id)
    endless.cancel()
    yield()
    try { endless.receive() } catch (e: CancellationException) { println(e.message) }

    val dropped = produce { while (true) send(1) }
    try { dropped.consumeEach { throw IllegalStateException("consumer") } } catch (e: IllegalStateException) { println(e.message) }
}
