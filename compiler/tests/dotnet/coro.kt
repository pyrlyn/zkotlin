// Single-threaded coroutines. The interleaving, the virtual clock and the finally block are
// deterministic. Nothing here sleeps, and nothing is a System.Threading.Tasks.Task.
import kotlinx.coroutines.*

var shared = 0

suspend fun acc(n: Int): Int {
    var s = 0
    var i = 0
    while (i < n) {
        val keep = s
        yield()
        s = keep + i
        i = i + 1
    }
    return s
}

fun main() = runBlocking {
    val a = launch {
        val seen = shared
        yield()
        shared = seen + 1
    }
    val b = launch {
        val seen = shared
        yield()
        shared = seen + 1
    }
    a.join()
    b.join()
    println("race " + shared)

    val order = ArrayList<String>()
    launch { delay(20L); order.add("slow") }
    launch { delay(5L); order.add("fast") }
    delay(20L)
    println(order)
    println("now " + currentTimeVirtual())

    val steps = ArrayList<Int>()
    launch {
        var i = 0
        while (i < 3) {
            val keep = i
            yield()
            steps.add(keep)
            i = keep + 1
        }
    }
    var n = 0
    while (n < 3) { yield(); n = n + 1 }
    println(steps)
    println("acc " + acc(4))

    val log = ArrayList<String>()
    val j = launch {
        try {
            delay(1000L)
            log.add("ran")
        } finally {
            log.add("cleanup")
        }
    }
    yield()
    j.cancel()
    j.join()
    println(log)
    println("" + j.isCancelled + " " + j.isCompleted + " " + j.isActive)
}
