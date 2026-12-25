import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
fun main() = runBlocking { println((1..5).asFlow().map { it * it }.toList()); println(setOf("a", "b").asFlow().toList()); println(intArrayOf(4, 5).asFlow().fold(0) { a, b -> a + b }); println((1L..3L).asFlow().count()) }
