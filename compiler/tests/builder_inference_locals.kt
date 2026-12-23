import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class Out<T> { val items = ArrayList<T>(); fun put(x: T) { items.add(x) } }
fun <T> collect(f: Out<T>.() -> Unit): List<T> { val o = Out<T>(); o.f(); return o.items }

fun main() {
    println(collect { for (i in 1..3) put(i) })
    println(collect { for (i in 10L downTo 6L step 2) put(i * i) })
    println(collect { for (c in 'a'..'c') { put(c) } })
    println(collect { for (s in listOf("x", "yy")) put(s.length) })
    println(collect { for (c in "hey") put("<$c>") })
    println(collect { var n = 0; while (n < 3) { put(n + 1); n++ } })
    println(collect { val base = 2.5; var x = base * 2; put(x); x = x + 1; put(x) })
    println(collect { for (i in 0 until 2) { val row = listOf(i, i + 1); for (x in row) put(x) } })
    println(collect { val a: Long = 4; put(a) })
    runBlocking {
        println(flow { for (i in 1..3) { delay(1); emit(i * 2) } }.map { it + 1 }.toList())
        println(flow { var i = 0; try { while (i < 2) { emit("n$i"); i++ } } finally { println("closed") } }.toList())
    }
}
