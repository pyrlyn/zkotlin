// return and return@label in the lambdas of coroutine builders and of inline functions in suspend functions.
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

suspend inline fun <T> logged(name: String, f: () -> T): T { println("in $name"); try { return f() } finally { println("out $name") } }

suspend fun a(x: Int): String { logged("a") { if (x > 1) return "big" }; return "small" }
suspend fun b(xs: List<Int>): Int {
    for (x in xs) { val r = runCatching { if (x == 2) return 20; x }.getOrElse { return -1 }; println(r) }
    return 0
}
suspend fun c(): Int { flowOf(1, 2, 3).collect { if (it == 2) return@collect; println(it) }; return 1 }

fun main() = runBlocking {
    println(a(1)); println(a(2)); println(b(listOf(1, 2))); println(b(listOf(3))); println(c())
    val free = true
    val d = async { if (free) return@async 1; 2 }
    println(d.await())
    launch { if (free) return@launch; println("no") }
    println(withTimeoutOrNull(1000) { if (free) return@withTimeoutOrNull 5; 6 })
    println(coroutineScope { delay(1); if (free) return@coroutineScope "scope"; "no" })
    launch { for (i in 1..3) { if (i == 2) return@launch; println("job $i") } }.join()
}
