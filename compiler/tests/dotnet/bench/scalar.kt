fun main() {
    var s = 0L
    var i = 0
    while (i < 1000000) {
        s = s + i.toLong() * 1103515245L + 12345L
        i = i + 1
    }
    println(s)
}
