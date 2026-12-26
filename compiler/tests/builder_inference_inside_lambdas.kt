// The element type of a builder comes from the parameters of the lambdas around `emit`, `send`, `yield` and `add`.
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.*
import kotlinx.coroutines.flow.*

fun main() = runBlocking {
    println(flow { repeat(2) { emit(it) } }.toList())
    println(flow { listOf("a", "b").forEach { emit(it) } }.toList())
    println(flow { (1..3).forEach { x -> emit(x * 2) } }.toList())
    println(flow { repeat(2) { i -> repeat(2) { j -> emit(i * 10 + j) } } }.toList())
    // The same name with different types in different lambdas.
    println(flow { repeat(2) { listOf("x").forEach { emit(it) } } }.toList())
    println(sequence { listOf("x").forEach { s -> repeat(s.length) { yield(it) } } }.toList())
    println(buildMap { listOf("a", "bb").forEach { put(it, it.length) } })
    println(buildSet { for (i in 1..3) repeat(i) { add(it) } })
    println(produce { repeat(3) { send(it * it) } }.toList())
}
