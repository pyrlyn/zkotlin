fun sum(vararg nums: Int): Int {
    var s = 0
    for (x in nums) s += x
    return s
}
fun text(vararg words: String): String {
    var result = ""
    for (word in words) result += word
    return result
}
fun change(words: Array<String?>, value: String) {
    words[1] = value
}
fun main() {
    val numbers = arrayOf(1, 2, 3)
    numbers[1] = 7
    println(numbers.size)
    println(numbers[1])
    val strings = arrayOf("A", "B")
    strings[1] = "C"
    println(strings[1])
    val nullable = arrayOfNulls<String>(3)
    nullable[0] = "X"
    println(nullable[0])
    println(nullable[1])
    println(sum(1, 2, 3))
    println(sum(4, *intArrayOf(5, 6)))
    println(text("a", "b"))
    println(text("x", *arrayOf("y", "z")))
    val empty = arrayOfNulls<String>(0)
    println(empty.size)
    println(sum())
    println(text().length)
    val nullableAlias = nullable
    val dynamic = "value=" + sum(3, 4)
    change(nullableAlias, dynamic)
    println(nullable[1])
    nullable[1] = null
    println(nullableAlias[1])
    println(dynamic)
}
