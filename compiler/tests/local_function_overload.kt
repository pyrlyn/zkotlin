fun main() {
    fun pick(n: Int) = n + 2
    fun pick() = pick(3)
    println(pick())
    println(pick(8))
}
