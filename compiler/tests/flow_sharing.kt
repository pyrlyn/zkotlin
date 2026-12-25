// shareIn, stateIn and the policies of SharingStarted; debounce and sample.
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

fun ticks(name: String, n: Int): Flow<Int> = flow {
    println("$name starts")
    try { for (i in 1..n) { emit(i); delay(40) } } finally { println("$name ends") }
}

suspend fun shared() = coroutineScope {
    val scope = this
    val job = launch {
        val hot = ticks("eager", 3).shareIn(this, SharingStarted.Eagerly, replay = 1)
        delay(60)
        val a = launch { hot.collect { println("a $it") } }
        println("next ${hot.first { it > 2 }}"); delay(100); println(hot.replayCache); a.cancel(); println("done")
    }
    job.join()
    val lazy = launch {
        val hot = ticks("lazy", 3).shareIn(this, SharingStarted.Lazily)
        delay(60); println("nobody yet")
        val b = launch { hot.collect { println("b $it") } }
        val c = launch { hot.take(2).collect { println("c $it") } }
        c.join(); delay(80); b.cancel()
    }
    lazy.join()
    println(scope.isActive)
}

suspend fun whileSubscribed() = coroutineScope {
    val sharing = launch {
        val hot = ticks("upstream", 100).stateIn(this, SharingStarted.WhileSubscribed(60), 0)
        println(hot.value); delay(20)
        println(hot.first { it == 2 }); delay(20)
        println("again ${hot.first { it == 4 }}"); delay(200)
        println("kept ${hot.value}")
        println("restarted ${hot.first { it == 1 }}"); delay(200)
        val reset = ticks("reset", 100).stateIn(this, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), -1)
        println(reset.first { it == 2 }); delay(60); println(reset.value)
        cancel()
    }
    sharing.join()
}

suspend fun states() = coroutineScope {
    val work = launch {
        val s: StateFlow<Int> = ticks("state", 3).map { it * 10 }.stateIn(this)
        println("first ${s.value}"); delay(60); println(s.value); delay(100); println(s.value)
        val user = MutableStateFlow("ann"); val age = MutableStateFlow(30)
        val label = combine(user, age) { u, a -> "$u $a" }.stateIn(this, SharingStarted.Eagerly, "none")
        println(label.value); delay(20); println(label.value); age.value = 31; delay(20); println(label.value)
        cancel()
    }
    work.join()
}

fun typed(): Flow<String> = flow {
    for ((text, pause) in listOf("k" to 20L, "ko" to 20L, "kot" to 150L, "kotl" to 30L, "kotlin" to 0L)) { emit(text); delay(pause) }
}

fun main() = runBlocking<Unit> {
    shared(); whileSubscribed(); states()
    println(typed().debounce(80).toList())
    println(typed().debounce { if (it.length > 3) 0L else 80L }.toList())
    println(flowOf(1, 2, 3).debounce(0).toList())
    println(emptyFlow<Int>().debounce(10).toList())
    println(flow { for (i in 1..10) { emit(i); delay(40) } }.sample(100).toList())
    println(flowOf(1, 2, 3).sample(100).toList())
    try { flow { emit(1); delay(30); throw IllegalStateException("broken") }.debounce(10).collect { println(it) } } catch (e: IllegalStateException) { println(e.message) }
    try { flowOf(1).sample(0) } catch (e: IllegalArgumentException) { println(e.message) }
    try { flowOf(1).debounce(-1) } catch (e: IllegalArgumentException) { println(e.message) }
}
