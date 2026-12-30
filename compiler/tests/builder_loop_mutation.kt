fun main() {
    val b = StringBuilder("ab")
    for (c in b) {
        if (c == 'a') b.append('c')
        println(c)
    }
    for ((i, c) in b.withIndex()) {
        println("$i$c")
        b.clear()
    }
}
