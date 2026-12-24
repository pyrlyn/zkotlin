// `return@label value` out of loops and nested lambdas of a lambda that is expanded in place.
class Node(val name: String, val next: Node?)

fun firstLong(xs: List<List<String>>) = xs.map { row ->
    for (s in row) if (s.length > 2) return@map s
    "none in ${row.size}"
}
fun parse(xs: List<String>) = xs.map label@{ s ->
    var n = 0
    for (c in s) { if (c < '0' || c > '9') return@label null; n = n * 10 + (c - '0') }
    n
}

fun main() {
    println(listOf(1, 2, 9).map label@{ x -> for (i in 0..3) { if (i == x) return@label i * 10 }; -1 })
    println(firstLong(listOf(listOf("a", "long"), listOf("b"), listOf("four", "abc"))))
    println(parse(listOf("12", "x1", "7")))
    val names = listOf(Node("a", Node("b", null)), Node("c", null)).map {
        var n: Node? = it
        while (n != null) { if (n.name == "b") return@map n; n = n.next }
        it
    }
    println(names.map { it.name })
    println(listOf(3, 4, 5).filter { x -> for (d in 2 until x) if (x % d == 0) return@filter false; true })
    val f = search@{ x: Int -> for (i in 1..x) { for (j in 1..i) if (i * j == x) return@search "$i*$j" }; "no" }
    println(f(6) + " " + f(0))
    println(listOf(1, 5).sumOf { x -> var s = 0; while (true) { s += x; if (s > 6) return@sumOf s }; 0 })
    listOf(1, 2, 3).forEach { x -> for (i in 0..5) { if (i == x) return@forEach; print("$x$i ") } }
    println()
}
