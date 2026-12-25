import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*
data class Job1(val id: Int, val cost: Long)
class Pool(private val workers: Int) {
    suspend fun run(jobs: List<Job1>): Map<Int, String> = coroutineScope {
        val ch = Channel<Job1>(); val res = Channel<Pair<Int, String>>(Channel.UNLIMITED)
        val ws = List(workers) { w -> launch { for (j in ch) { delay(j.cost); res.send(j.id to "done-${j.id}") } } }
        jobs.forEach { ch.send(it) }; ch.close(); ws.joinAll(); res.close()
        val out = mutableMapOf<Int, String>(); for ((k, v) in res) out[k] = v; out
    }
}
sealed interface UiState { data object Loading : UiState; data class Data(val items: List<String>) : UiState; data class Error(val cause: Throwable) : UiState }
fun load(fail: Boolean): Flow<UiState> = flow { emit(UiState.Loading); delay(10); if (fail) throw IllegalStateException("net"); emit(UiState.Data(listOf("a", "b"))) }.catch { emit(UiState.Error(it)) }
fun main() = runBlocking<Unit> {
    println(Pool(2).run(List(4) { Job1(it, 10L * it) }).toList().sortedBy { it.first })
    for (f in listOf(false, true)) load(f).map { s -> when (s) { UiState.Loading -> "loading"; is UiState.Data -> s.items.joinToString(); is UiState.Error -> "error ${s.cause.message}" } }.collect { println(it) }
    val st = MutableStateFlow(0); val job = launch { st.takeWhile { it < 3 }.collect { println("st $it") } }; repeat(3) { delay(5); st.value++ }; job.join()
    val r = withTimeoutOrNull(20) { delay(1000); 1 }; println(r)
    val d = async { delay(5); 21 }; println(d.await() * 2)
    println((1..5).asFlow().filter { it % 2 == 1 }.onEach { delay(1) }.fold(0) { a, b -> a + b })
    supervisorScope { val c = async<Int> { error("boom") }; try { c.await() } catch (e: IllegalStateException) { println("caught ${e.message}") } }
}
