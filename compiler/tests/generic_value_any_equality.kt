value class Token<T>(val value: T)

fun same(a: Any?, b: Any?): Boolean = a == b

fun main() {
    println(same(Token(7), Token(7)))
    println(same(Token(7), Token(8)))
    println(same(Token(7), 7))
    println(same(Token(7), null))
    println(same(Token<String?>(null), Token<String?>(null)))
    println(same(Token<String?>(null), null))
}
