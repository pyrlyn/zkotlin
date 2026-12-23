fun main() {
    val xs = mutableListOf<Int>()
    var i = 0
    while (i < 20000) {
        xs.add(i)
        i = i + 1
    }
    var s = 0
    i = 0
    while (i < xs.size) {
        s = s + xs[i]
        i = i + 1
    }
    println(s)
}
