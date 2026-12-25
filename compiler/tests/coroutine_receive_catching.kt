import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.selects.*

suspend fun CoroutineScope.receiving() {
    val c = Channel<Int>(4)
    c.send(1)
    val one = c.receiveCatching()
    println("${one.isSuccess} ${one.isFailure} ${one.isClosed} ${one.getOrNull()} ${one.getOrThrow()} ${one.exceptionOrNull()} $one")

    // Suspends until an element comes, or until the channel is closed; buffered elements are still delivered.
    launch { delay(5); c.send(2); c.send(3); c.close() }
    println(c.receiveCatching().getOrNull())
    println(c.receiveCatching().getOrNull())
    val end = c.receiveCatching()
    println("${end.isSuccess} ${end.isFailure} ${end.isClosed} ${end.getOrNull()} ${end.exceptionOrNull()}")
    try { println(end.getOrThrow()) } catch (e: IllegalStateException) { println("no element") }

    val s = Channel<String>()
    launch { delay(1); s.close(IllegalArgumentException("broken")) }
    val broken = s.receiveCatching()
    println("${broken.isClosed} ${broken.getOrNull()} ${broken.exceptionOrNull()?.message}")
    try { println(broken.getOrThrow()) } catch (e: IllegalArgumentException) { println(e.message) }

    // Cancelling the receiver is not a result.
    val quiet = Channel<Int>()
    val waiter = launch { try { println(quiet.receiveCatching()) } catch (e: CancellationException) { println("cancelled"); throw e } }
    delay(1)
    waiter.cancel(); waiter.join()
}

suspend fun CoroutineScope.selecting() {
    val a = Channel<Int>()
    val b = Channel<String>()
    launch { a.send(1); b.send("x"); delay(5); a.close(); b.close(IllegalStateException("gone")) }
    var open = 2
    var aOpen = true
    while (open > 0) {
        val line = select<String> {
            if (aOpen) a.onReceiveCatching { r -> if (r.isClosed) { aOpen = false; open-- }; "a ${r.getOrNull()} ${r.isClosed}" }
            b.onReceiveCatching { r -> if (r.isClosed) open = 0; "b ${r.getOrNull()} ${r.exceptionOrNull()?.message}" }
        }
        println(line)
    }

    // An element handed over by another select.
    val c = Channel<Int>()
    val taker = launch { println(select<String> { c.onReceiveCatching { "took ${it.getOrThrow()}" } }) }
    delay(1)
    println(select<String> { c.onSend(7) { "sent 7" }; onTimeout(5) { "nobody" } })
    taker.join()
}

suspend fun CoroutineScope.unbiased() {
    // select always takes the first ready clause; selectUnbiased takes each of them some of the time.
    val a = Channel<Int>(Channel.UNLIMITED)
    val b = Channel<Int>(Channel.UNLIMITED)
    for (i in 1..200) { a.send(1); b.send(1) }
    var first = 0
    for (i in 1..100) first += select<Int> { a.onReceive { it }; b.onReceive { 0 } }
    println(first)
    var fromA = 0
    for (i in 1..100) fromA += selectUnbiased<Int> { a.onReceive { it }; b.onReceive { 0 } }
    println(fromA > 10 && fromA < 90)

    // It suspends and times out like select.
    val quiet = Channel<Int>()
    println(selectUnbiased<String> { quiet.onReceive { "got $it" }; onTimeout(5) { "timeout" } })
    launch { delay(1); quiet.send(9) }
    println(selectUnbiased<String> { onTimeout(5) { "timeout" }; quiet.onReceive { "got $it" } })
}

suspend fun CoroutineScope.sending() {
    // trySend tells a full channel from a closed one.
    val c = Channel<Int>(1)
    val sent = c.trySend(1)
    println("${sent.isSuccess} ${sent.isClosed}")
    val full = c.trySend(2)
    println("${full.isSuccess} ${full.isFailure} ${full.isClosed} ${full.exceptionOrNull()}")
    try { full.getOrThrow() } catch (e: IllegalStateException) { println("full") }
    c.close(IllegalArgumentException("done"))
    val late = c.trySend(3)
    println("${late.isFailure} ${late.isClosed} ${late.exceptionOrNull()?.message}")
    println(c.receive())
}

fun main() = runBlocking { receiving(); selecting(); unbiased(); sending() }
