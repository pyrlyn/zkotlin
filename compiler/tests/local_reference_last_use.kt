fun counter(): () -> Int {
    var n = 0
    fun next(): Int = ++n
    println(next())
    val again = ::next
    return { again() }
}

fun main() {
    val read = counter()
    println(read())
    println(read())
}
