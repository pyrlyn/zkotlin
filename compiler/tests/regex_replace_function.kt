// `replace` with a regex and a function of the match.
fun upper(m: MatchResult): CharSequence = m.value.uppercase()

fun main() {
    println("aabbbc".replace(Regex("(.)\\1+")) { m -> m.value.length.toString() + m.groupValues[1] })
    println("aabbbc".replace(Regex("(.)\\1+")) { it.value.length.toString() })
    println("a1b22".replace("[0-9]+".toRegex()) { m -> val x = m.value; x + x })
    println(Regex("[0-9]").replace("a1b22") { m -> m.value + "!" })
    val f: (MatchResult) -> String = { it.value + "?" }
    println("abc".replace(Regex("b"), f))
    println("abc".replace(Regex("[bc]"), ::upper))
    println("abc".replace(Regex("b"), "x"))
}
