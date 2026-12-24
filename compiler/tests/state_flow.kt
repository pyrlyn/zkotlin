import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class Ui(val count: Int = 0, val name: String = "")

class Model {
    private val state = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = state.asStateFlow()
    fun inc() { state.update { it.copy(count = it.count + 1) } }
    fun rename(n: String) { state.value = state.value.copy(name = n) }
}

fun main() = runBlocking {
    val m = Model()
    val seen = ArrayList<Ui>()
    val job = launch { m.ui.collect { seen.add(it) } }
    yield()
    m.inc(); yield()
    m.rename("x"); m.rename("x"); yield()
    // Two changes without a suspension: the collector sees the last one only.
    m.inc(); m.inc(); yield()
    job.cancelAndJoin()
    println("${job.isCancelled} ${job.isCompleted} ${job.isActive}")
    seen.forEach { println(it) }
    println(m.ui.value.count)

    val n = MutableStateFlow(1)
    println(n.compareAndSet(5, 6)); println(n.compareAndSet(1, 2)); println(n.value)
    println("${n.updateAndGet { it * 10 }} ${n.getAndUpdate { it + 1 }} ${n.value}")
    n.emit(3); println(n.tryEmit(4)); println(n.first())
    val waiter = async { n.first { it > 10 } }
    val doubled = launch { n.map { it * 2 }.takeWhile { it < 30 }.collect { print("$it ") }; println("end") }
    yield(); n.value = 9; yield(); n.value = 20
    println(waiter.await()); doubled.join()
    val a = MutableStateFlow("a"); val b = MutableStateFlow(1)
    val both = launch { a.combine(b) { x, y -> x + y }.collect { println(it) } }
    delay(30); a.value = "b"; delay(30); b.value = 2; delay(30); both.cancel()
}
