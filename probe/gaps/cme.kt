fun main() {
    val xs = mutableListOf("OK", "b", "c", "d"); var s = ""
    try { for (x in xs) { s += x; xs.remove(x) } } catch (e: ConcurrentModificationException) { println("cme $s"); return }
    println("no $s")
}
