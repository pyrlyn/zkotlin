var calls = ""
class Grid {
    var n = 0
    operator fun get(x: Int, y: Int): Int { calls += "g"; return n }
    operator fun set(x: Int, y: Int, v: Int) { calls += "s"; n = v * 2 }
}

fun index(): Int { calls += "i"; return 0 }

fun main() {
    val g = Grid()
    println(++g[index(), index()])
    println(g[index(), index()]--)
    println(calls)
}
