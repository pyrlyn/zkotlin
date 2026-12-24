// A suspend function with an expression body and no declared return type.
import kotlinx.coroutines.*

suspend fun three(): Int { delay(5); return 3 }
suspend fun four() = three() + 1
suspend fun scoped() = coroutineScope { val a = async { three() }; a.await() + four() }
suspend fun moved() = withContext(Dispatchers.Default) { delay(5); "text" }
suspend fun nothing() = coroutineScope { launch { println("child") }; println("body") }

class Store(val base: Int) { suspend fun load() = three() * base; suspend fun all() = listOf(load(), four()) }

fun main() = runBlocking<Unit> {
    println("${four()} ${scoped()} ${moved()}"); nothing(); println(Store(5).all())
}
