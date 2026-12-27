// consumeAsFlow can be collected once and takes the channel with it; receiveAsFlow leaves the channel open.
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*

fun main() = runBlocking {
    val squares = produce { for (i in 1..5) send(i * i) }
    val flow = squares.consumeAsFlow()
    println(flow.filter { it % 2 == 1 }.toList())
    try { flow.collect { println(it) } } catch (e: IllegalStateException) { println(e.message) }

    val shared = Channel<String>(4)
    for (s in listOf("a", "b", "c")) shared.send(s)
    println(shared.receiveAsFlow().take(2).toList())
    println(shared.receive())
    shared.close()
    println(shared.receiveAsFlow().toList())
}
