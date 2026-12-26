object B { var x = 0
    operator fun get(a: Int, b: Int): Int { println("get"); return x }
    operator fun set(a: Int, b: Int, v: Int) { println("set $v"); x = v } }
fun main() { println(++B[1, 2]) }
