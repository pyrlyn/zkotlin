// SharedFlow: replay, buffers, overflow, slow collectors, waiting emitters, onSubscription and subscriptionCount.
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*

data class Event(val id: Int, val text: String)

class Bus {
    private val _events = MutableSharedFlow<Event>(replay = 1)
    val events: SharedFlow<Event> = _events.asSharedFlow()
    suspend fun post(e: Event) { _events.emit(e) }
}

suspend fun rendezvous() = coroutineScope {
    val f = MutableSharedFlow<Int>()
    println(f.tryEmit(0)); f.emit(1); println(f.replayCache)
    val a = launch { f.collect { println("a $it") } }
    val b = launch { f.collect { println("b $it"); delay(30) } }
    yield()
    println("subscribers ${f.subscriptionCount.value} ${f.tryEmit(2)}")
    for (i in 3..5) { f.emit(i); println("sent $i") }
    delay(50); a.cancelAndJoin(); println(f.subscriptionCount.value); b.cancelAndJoin(); println(f.subscriptionCount.value)
}

suspend fun replay() = coroutineScope {
    val f = MutableSharedFlow<String>(replay = 2, extraBufferCapacity = 1)
    for (x in listOf("a", "b", "c")) println(f.tryEmit(x))
    println(f.replayCache); println(f.first()); println(f.take(2).toList())
    val slow = launch { f.collect { println("slow $it"); delay(40) } }
    delay(20)
    println("${f.tryEmit("d")} ${f.tryEmit("e")} ${f.tryEmit("f")}")
    f.emit("g"); println("sent g ${f.replayCache}")
    delay(200); f.resetReplayCache(); println(f.replayCache)
    f.emit("h"); delay(20); println(f.replayCache); slow.cancel()
}

suspend fun overflow() = coroutineScope {
    val oldest = MutableSharedFlow<Int>(replay = 0, extraBufferCapacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val latest = MutableSharedFlow<Int>(1, 1, BufferOverflow.DROP_LATEST)
    val a = launch { oldest.collect { println("oldest $it"); delay(20) } }
    val b = launch { latest.collect { println("latest $it"); delay(20) } }
    yield()
    for (i in 1..6) { print("${oldest.tryEmit(i)} ${latest.tryEmit(i)} ") }
    println(); delay(200); println("${oldest.replayCache} ${latest.replayCache}"); a.cancel(); b.cancel()
}

suspend fun cancelledEmitter() = coroutineScope {
    val f = MutableSharedFlow<Int>()
    val c = launch { f.collect { println("got $it"); delay(50) } }
    yield()
    f.emit(1)
    val waiting = launch { f.emit(2); println("sent 2") }
    val next = launch { try { f.emit(3); println("sent 3") } finally { println("left 3") } }
    delay(20); next.cancelAndJoin(); waiting.join(); delay(70); c.cancel()
}

suspend fun subscription() = coroutineScope {
    val f = MutableSharedFlow<Int>(replay = 1)
    f.emit(1)
    val j = launch { f.onSubscription { emit(100); println("subscribed ${f.subscriptionCount.value}") }.take(3).collect { println(it) } }
    yield(); f.emit(2); j.join()
    val s = MutableStateFlow("x")
    println("${s.subscriptionCount.value} ${s.replayCache}")
    val k = launch { s.onSubscription { emit("first") }.collect { println(it) } }
    yield(); yield(); println(s.subscriptionCount.value); s.value = "y"; delay(20); k.cancelAndJoin(); println(s.subscriptionCount.value)
    val watch = launch { f.subscriptionCount.collect { println("count $it") } }
    delay(20); val one = launch { f.collect { } }; delay(20); val two = launch { f.collect { } }; delay(20); one.cancel(); delay(20); two.cancel(); delay(20); watch.cancel()
}

fun main() = runBlocking<Unit> {
    rendezvous(); replay(); overflow(); cancelledEmitter(); subscription()
    val bus = Bus(); bus.post(Event(1, "one"))
    val j = launch { bus.events.filter { it.id > 1 }.map { it.text }.collect { println(it) } }
    yield(); bus.post(Event(2, "two")); bus.post(Event(3, "three")); delay(20); println(bus.events.replayCache); j.cancel()
    val n = MutableSharedFlow<Int?>(replay = 3); n.emit(null); n.emit(4); println(n.replayCache)
    try { MutableSharedFlow<Int>(-1) } catch (e: IllegalArgumentException) { println(e.message) }
    try { MutableSharedFlow<Int>(onBufferOverflow = BufferOverflow.DROP_OLDEST) } catch (e: IllegalArgumentException) { println(e.message) }
}
