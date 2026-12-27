// withContext(NonCancellable) shields clean-up code from the cancellation around it, but not from its own timeouts;
// a cancelled coroutine fails at its next suspension, every time.
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*

fun main() = runBlocking {
    val job = launch {
        try {
            delay(100)
            println("not reached")
        } finally {
            println("active: $isActive")
            withContext(NonCancellable) {
                println("active inside: $isActive")
                delay(50)
                coroutineScope { launch { delay(5); println("child") } }
            }
            try { delay(1); println("not reached") } catch (e: CancellationException) { println("cancelled again") }
        }
    }
    delay(10)
    job.cancel()
    println("cancel requested")
    job.join()
    println(job.isCancelled)

    val combined = launch {
        withContext(NonCancellable + CoroutineName("n")) { delay(30); println("kept") }
        println("after")
        yield()
        println("not reached")
    }
    delay(5)
    combined.cancelAndJoin()

    val channel = Channel<Int>()
    val receiver = launch {
        try { channel.receive() } catch (e: CancellationException) {
            try { channel.receive() } catch (e: CancellationException) { println("both receives cancelled") }
        }
    }
    yield()
    receiver.cancelAndJoin()

    try {
        withTimeout(20) {
            withContext(NonCancellable) { delay(40); println("slow") }
            delay(1)
            println("not reached")
        }
    } catch (e: TimeoutCancellationException) { println("timeout") }
    try {
        withContext(NonCancellable) { withTimeout(5) { delay(10) } }
    } catch (e: TimeoutCancellationException) { println("inner timeout") }
}
