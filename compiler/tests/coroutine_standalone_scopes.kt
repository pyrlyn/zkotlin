import kotlinx.coroutines.*

class Repo(private val scope: CoroutineScope) { fun load(log: MutableList<String>) = scope.launch { delay(10); log.add("loaded") } }

fun main() = runBlocking {
    val log = mutableListOf<String>()
    val handler = CoroutineExceptionHandler { _, e -> log.add("handler ${e.message}") }
    val s1 = CoroutineScope(SupervisorJob() + handler)
    s1.launch { throw IllegalStateException("one") }.join()
    println(s1.isActive); s1.launch { log.add("still works") }.join()
    val slow = s1.launch { try { delay(10_000) } finally { log.add("slow ended") } }
    delay(5); s1.cancel(); slow.join(); println("${s1.isActive} ${slow.isCancelled}")
    s1.launch { log.add("never") }.join()

    val s2 = CoroutineScope(Job() + handler)
    val other = s2.launch { delay(10_000) }
    s2.launch { error("two") }.join(); other.join()
    println("${s2.isActive} ${other.isCancelled}")

    val job = SupervisorJob(); val s3 = CoroutineScope(Dispatchers.Default + job)
    println(s3.async { 6 * 7 }.await())
    Repo(s3).load(log).join()
    val waiting = s3.launch { delay(10_000) }
    delay(1); job.cancel(); waiting.join(); println("${job.isCancelled} ${s3.isActive} ${job.isActive}")
    val d = CoroutineScope(Dispatchers.Default).async<Int> { throw RuntimeException("three") }
    println(runCatching { d.await() }.exceptionOrNull()?.message)
    val parent = Job(); val kid = launch(parent) { delay(10_000) }
    delay(1); parent.cancel(); kid.join(); println(kid.isCancelled); println(isActive)
    println(log)
}
