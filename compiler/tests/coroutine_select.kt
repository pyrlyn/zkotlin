import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.selects.*

suspend fun CoroutineScope.ready() {
    // The first ready clause wins; with several ready, the one written first.
    val a = Channel<Int>(4)
    val b = Channel<String>(4)
    b.send("x"); a.send(1)
    println(select<String> { a.onReceive { "a" + it }; b.onReceive { "b" + it } })
    println(select<String> { a.onReceive { "a" + it }; b.onReceive { v -> delay(1); "b" + v } })

    // Suspends until one of them has an element.
    launch { delay(10); b.send("late") }
    val r: String = select { a.onReceive { "a" + it }; b.onReceive { "b" + it } }
    println(r + " at " + currentTimeVirtual())

    // Timeouts: the earliest one, and none once something else was selected.
    println(select<String> { a.onReceive { "a" }; onTimeout(50) { "slow" }; onTimeout(20) { "fast" } })
    println(currentTimeVirtual())
    a.send(7)
    println(select<Int> { a.onReceive { it }; onTimeout(5) { -1 } })
    val t = currentTimeVirtual()
    delay(100)
    println(currentTimeVirtual() - t)
}

suspend fun CoroutineScope.jobs() {
    // Deferred and Job.
    val slow = async { delay(30); "slow" }
    val quick = async { delay(10); "quick" }
    println(select<String> { slow.onAwait { it }; quick.onAwait { it + "!" } })
    val job = launch { delay(5) }
    println(select<String> { slow.onAwait { it }; job.onJoin { "joined" } })
    println(slow.await())
}

suspend fun CoroutineScope.rendezvous() {
    // Rendezvous: onSend completes only with a receiver, plain or in another select.
    val c = Channel<Int>()
    println(select<String> { c.onSend(1) { "sent" }; onTimeout(5) { "nobody" } })
    println(c.isEmpty)
    launch { println("got " + c.receive()) }
    println(select<String> { c.onSend(2) { "sent" }; onTimeout(5) { "nobody" } })
    val d = Channel<Int>()
    val other = launch { println("select got " + select<Int> { d.onReceive { it }; c.onReceive { it * 10 } }) }
    println(select<String> { c.onSend(3) { "sent 3" }; onTimeout(5) { "nobody" } })
    other.join()
    launch { println("later " + select<Int> { c.onReceive { it } }) }
    c.send(4)

    // Two selects may meet on two channels: each pairs once.
    launch { println("p " + select<String> { c.onSend(5) { "sent c" }; d.onReceive { "got d" + it } }) }
    launch { println("q " + select<String> { d.onSend(6) { "sent d" }; c.onReceive { "got c" + it } }) }
    delay(1)
    println(c.isEmpty && d.isEmpty)
}

suspend fun CoroutineScope.closing() {
    // A full buffer makes onSend wait for room.
    val full = Channel<Int>(1)
    full.send(1)
    launch { delay(3); println("took " + full.receive()) }
    println(select<String> { full.onSend(2) { "room" }; onTimeout(10) { "full" } })
    println(full.receive())

    // Closed channels and failures.
    val a = Channel<Int>(4)
    val b = Channel<String>(4)
    a.close()
    try { select<Unit> { a.onReceive { println(it) } } } catch (e: ClosedReceiveChannelException) { println("closed") }
    b.close(IllegalStateException("broken"))
    try { select<Unit> { onTimeout(5) { }; b.onReceive { println(it) } } } catch (e: IllegalStateException) { println(e.message) }
    try { select<Unit> { b.onSend("y") { println("sent") } } } catch (e: IllegalStateException) { println(e.message) }
    supervisorScope {
        val bad = async<Int> { delay(1); throw IllegalArgumentException("bad") }
        try { println(select<Int> { bad.onAwait { it } }) } catch (e: IllegalArgumentException) { println(e.message) }
    }
}

suspend fun CoroutineScope.cancelling() {
    // Cancelled while suspended: its clauses are gone, and the channel still works.
    val c = Channel<Int>()
    val d = Channel<Int>()
    val waiter = launch { try { select<Unit> { c.onReceive { println("never") }; d.onSend(1) { println("never") } } } finally { println("cancelled") } }
    delay(1)
    waiter.cancel(); waiter.join()
    println(select<String> { c.onSend(8) { "sent 8" }; onTimeout(1) { "nobody" } })
}

suspend fun CoroutineScope.merging() {
    // Merging two producers until both are done.
    val odd = produce { for (i in 1..3) { delay(10); send(i * 2 - 1) } }
    val even = produce { for (i in 1..3) { delay(15); send(i * 2) } }
    var sum = 0
    while (!odd.isClosedForReceive && !even.isClosedForReceive) {
        sum += select<Int> { odd.onReceive { println("odd " + it); it }; even.onReceive { println("even " + it); it }; onTimeout(40) { 0 } }
        yield()
    }
    println(sum)
    even.cancel()
}

fun main() = runBlocking { ready(); jobs(); rendezvous(); closing(); cancelling(); merging() }
