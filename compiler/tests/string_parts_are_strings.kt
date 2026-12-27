fun parts(t: String) {
    println(t.windowed(2, 2, true)); println(t.windowed(2) { it.length })
    println(t.windowedSequence(3).toList()); println(t.chunkedSequence(3).toList())
    println(t.filterIndexed { i, c -> i > 1 && c != 'a' }); println(t.filterNot { it == 'a' })
    println(t.slice(1..2)); println(t.slice(listOf(0, 2)))
    println(t.takeWhile { it < 'c' }); println(t.dropWhile { it < 'c' }); println(t.takeLastWhile { it < 'c' }); println(t.dropLastWhile { it < 'c' })
    println(t.onEach { print(it) }); println(t.onEachIndexed { i, c -> print(i) })
}
fun main() { parts("abcab"); parts("aab"); println("abcab".filterTo(StringBuilder()) { it != 'a' }); println("abcab".subSequence(1, 3)); println("abcd".chunked(3) { it.length }) }
