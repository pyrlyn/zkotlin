import kotlinx.coroutines.*

class Node(val name: String)

suspend fun sum(): Int = coroutineScope {
    val a = async { delay(10); 1 }
    val b = async { delay(5); 2 }
    a.await() + b.await()
}
suspend fun waits(log: ArrayList<String>): String = coroutineScope {
    launch { delay(3); log.add("child") }
    "value"
}
fun blocking(): Long = runBlocking { delay(1); 7L }
fun printing() = runBlocking { launch { println("launched") } }

fun main() = runBlocking {
    println(sum())
    val log = ArrayList<String>()
    println(waits(log) + " after " + log.size)
    println(blocking())
    printing()

    val node = coroutineScope { Node("heap") }
    println(node.name)
    val none: String? = coroutineScope { null }
    println(none)
    val list = supervisorScope { launch { throw IllegalStateException("dropped") }; listOf("a", "b") }
    println(list.size)
    val nested = runBlocking { coroutineScope { supervisorScope { 3.5 } } }
    println(nested)

    val caught = try { coroutineScope { launch { throw IllegalStateException("child") }; delay(100); 1 } }
        catch (e: IllegalStateException) { -1 }
    println(caught)
    val direct = try { runBlocking { if (log.size == 1) throw IllegalArgumentException("body"); "unused" } }
        catch (e: IllegalArgumentException) { "caught " + e.message }
    println(direct)
    val job = launch { val v = coroutineScope { delay(1000); "never" }; println(v) }
    delay(1)
    job.cancel()
    job.join()
    coroutineScope { for (i in 0..1) println(i) }
    coroutineScope { }
    println("end")
}
