fun main() {
    val r = Regex("(\\d+)-(\\d+)")
    println(r.matches("12-345"))
    println(r.matches("12-34x"))
    val m = r.find("abc 7-8 and 10-20")!!
    println(m.value + " " + m.groupValues)
    val (a, b) = m.destructured
    println(a + "|" + b)
    println(r.findAll("1-2, 3-4, 55-66").map { it.value })
    println(r.replace("1-2, 3-4", "$2-$1"))
    println("a1b22c333".replace(Regex("\\d+"), "#"))
    println("one,  two;three".split(Regex("[,;]\\s*")))
    println(Regex("^h.llo$", RegexOption.IGNORE_CASE).matches("HELLO"))
    println(Regex("a*?b").find("aaab")!!.value)
    println(Regex("(?<year>\\d{4})-(?<m>\\d{2})").find("on 2026-11 ok")!!.group("year"))
    println(Regex("\\bcat\\b").containsMatchIn("a cat sat"))
    println(Regex("\\bcat\\b").containsMatchIn("concat"))
    println(Regex("(a|bc)+").matchEntire("abca")?.value)
    println(Regex("(\\w)\\1").find("abccd")!!.value)
    println("x".toRegex().replace("axbx", "y"))
    println(Regex("[^a-c]+").findAll("aaxyzbbq").map { it.value })
    println("2026".matches(Regex("\\d{3,4}")))
    println(Regex("o").replace("foo") { it.value.uppercase() })
    more()
    try { val bad = Regex("(ab"); println(bad) } catch (e: IllegalArgumentException) { println("bad: " + e.message) }
}
fun more() {
    val words = "The quick brown fox".split(Regex("\\s+"))
    println(words.size)
    println(Regex(Regex.escape("a.b")).matches("a.b"))
    println(Regex("^\\w+$", RegexOption.MULTILINE).findAll("ab\ncd\n!").map { it.value })
    val email = Regex("[\\w.]+@[\\w]+\\.[a-z]{2,}")
    for (s in listOf("a.b@ex.com", "bad@x", "x@y.org")) println(s + " " + email.matches(s))
    println("2026-11-04".contains(Regex("\\d{2}-\\d{2}$")))
}
