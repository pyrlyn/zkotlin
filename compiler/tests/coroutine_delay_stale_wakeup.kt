import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*

// A receive() or send() that a timeout cut off leaves the coroutine registered with the channel. A later element must
// not shorten what the coroutine does next.
fun main() = runBlocking {
    val ch = Channel<String>(4)
    launch { delay(20); ch.send("late") }
    println(withTimeoutOrNull(10) { ch.receive() })
    var t = currentTimeVirtual()
    delay(100)
    println("slept " + (currentTimeVirtual() - t))
    println(ch.receive())

    // The stale wake-up arrives exactly when the delay ends: the next delay still takes its full time.
    launch { delay(30); ch.send("same time") }
    println(withTimeoutOrNull(10) { ch.receive() })
    t = currentTimeVirtual()
    delay(20)
    delay(50)
    println("slept " + (currentTimeVirtual() - t))
    println(ch.receive())

    // Cancelling a sleeping coroutine still ends its delay at once.
    val job = launch { try { delay(1000) } finally { println("cancelled at " + (currentTimeVirtual() - t)) } }
    delay(5)
    job.cancel()
    job.join()
}
