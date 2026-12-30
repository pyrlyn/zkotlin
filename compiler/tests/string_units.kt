fun inspect(s: String) {
    println(s.length)
    for (c in s) println(c.code)
    println(s[2].code)
    println(s[3].code)
}
fun main() {
    inspect("Aé🌉界")
    inspect("abcд")
}
