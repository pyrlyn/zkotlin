import kotlinx.coroutines.*
// `launch` and `async` with a start mode: lazily started coroutines, and ones that run at once up to their first suspension.
suspend fun lazily() = coroutineScope {
    val job = launch(start = CoroutineStart.LAZY) { println("lazy job") }
    println("active ${job.isActive} completed ${job.isCompleted}")
    yield(); println("nothing yet")
    println("start ${job.start()} ${job.start()}"); println("active ${job.isActive}")
    job.join(); println("completed ${job.isCompleted} ${job.start()}")
    val value = async(start = CoroutineStart.LAZY) { println("computing"); 6 * 7 }
    yield(); println("before await"); println(value.await())
    val joined = launch(start = CoroutineStart.LAZY) { delay(3); println("joined") }
    joined.join()
    val never = launch(start = CoroutineStart.LAZY) { println("never printed") }
    never.cancel(); never.join(); println("cancelled ${never.isCancelled}")
}
suspend fun atOnce() = coroutineScope {
    println("a")
    val job = launch(start = CoroutineStart.UNDISPATCHED) { println("b"); yield(); println("e"); delay(2); println("f") }
    println("c")
    val d = async(Dispatchers.Default + CoroutineName("n"), CoroutineStart.UNDISPATCHED) { "no suspension" }
    println("d ${d.isCompleted}")
    job.join(); println(d.await())
}
suspend fun usual() = coroutineScope {
    launch(start = CoroutineStart.DEFAULT) { println("two") }
    launch(EmptyCoroutineContextHolder.ctx, CoroutineStart.DEFAULT) { println("three") }
    println("one")
}
object EmptyCoroutineContextHolder { val ctx = CoroutineName("x") }
suspend fun failing() {
    try {
        coroutineScope { launch(start = CoroutineStart.UNDISPATCHED) { println("throws"); throw IllegalStateException("early") }; println("still here"); yield(); println("not here") }
    } catch (e: IllegalStateException) { println("caught ${e.message}") }
}
fun main() = runBlocking {
    lazily(); atOnce(); usual(); failing()
    val order = listOf(CoroutineStart.LAZY, CoroutineStart.DEFAULT).map { mode -> async(start = mode) { println("run $mode"); mode.name.length } }
    println(order.awaitAll())
    val nested = launch(start = CoroutineStart.UNDISPATCHED) { launch(start = CoroutineStart.UNDISPATCHED) { println("inner"); yield(); println("inner end") }; println("outer") }
    nested.join()
}
