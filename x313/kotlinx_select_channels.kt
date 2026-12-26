import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.selects.*

fun main() = runBlocking {
    val a = Channel<String>()
    val b = Channel<String>()
    launch { delay(30); a.send("a1"); delay(30); a.send("a2"); a.close() }
    launch { delay(45); b.send("b1") }
    repeat(3) {
        val r = select<String> {
            a.onReceive { "from a: $it" }
            b.onReceive { "from b: $it" }
        }
        println(r)
    }
    val d = async { delay(100); 42 }
    val t = select<String> {
        d.onAwait { "value $it" }
        onTimeout(50) { "timeout" }
    }
    println(t)
    println(select<String> { d.onAwait { "value $it" } })
    val u = Channel<Int>(Channel.UNLIMITED)
    for (i in 1..5) u.send(i)
    u.close()
    println(u.toList())
    val c = Channel<Int>(Channel.CONFLATED)
    c.send(1); c.send(2); c.send(3)
    println(c.receive())
    println(c.tryReceive().getOrNull())
    val p = produce<Int> { for (i in 1..3) send(i * i) }
    p.consumeEach { println("sq $it") }
    val q = Channel<Int>(Channel.BUFFERED)
    println(q.trySend(7))
    q.close()
    val r1 = q.receiveCatching()
    val r2 = q.receiveCatching()
    println("${r1.getOrNull()} ${r2.isClosed}")
}
