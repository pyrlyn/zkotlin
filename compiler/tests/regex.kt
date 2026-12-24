// kotlin.text.Regex and the String functions that take one.
fun show(r: Regex, s: String) { val m = r.find(s); println(if (m == null) "null" else m.value + " " + m.range + " " + m.groupValues) }
private fun part0() {
    show(Regex("a(b+)(c)?"), "xxabbbd"); show(Regex("(a|ab)(c|bcd)(d*)"), "abcd"); show(Regex("^\\s*(\\w+)\\s*=\\s*(.*?)\\s*$"), "  key = some value  ")
    show(Regex("(\\d{4})-(\\d{2})-(\\d{2})"), "on 2026-12-24."); show(Regex("x*"), "aaa"); show(Regex("[^a-c&&[^x]]+"), "abcxyz"); show(Regex("[a-z&&[^aeiou]]+"), "aeibcdf")
    show(Regex("(?i)hello"), "say HeLLo"); show(Regex("hello", RegexOption.IGNORE_CASE), "HELLO"); show(Regex("(?<y>\\d+)/\\k<y>"), "12/13 14/14"); show(Regex("(\\w)\\1"), "hello")
    show(Regex("foo(?=bar)"), "foobaz foobar"); show(Regex("foo(?!bar)"), "foobar foobaz"); show(Regex("(?<=\\$)\\d+"), "cost $42"); show(Regex("(?<!\\$)\\b\\d+"), "$42 17")
    show(Regex("a{2,3}"), "aaaa"); show(Regex("a{2,3}?"), "aaaa"); show(Regex("a++b"), "aaab"); show(Regex("a++ab"), "aaab"); show(Regex("(?>a+)b"), "aab"); show(Regex("(a*)*b"), "aaab"); show(Regex("(a*)+"), "b")
    println(Regex("\\d+").findAll("a1b22c333").map { it.value }.toList()); println(Regex("").findAll("abc").map { it.range.first }.toList())
    println(Regex("[aeiou]").replace("education", "*")); println(Regex("(\\w+) (\\w+)").replace("john smith", "$2 $1")); println(Regex("\\d+").replace("a1b22") { (it.value.toInt() * 2).toString() })
    println("a1b2".replace(Regex("\\d"), "#")); println("2026-12-24".split(Regex("-"))); println(Regex("\\s*,\\s*").split("a , b,c ,d", 3)); println(Regex(",").split("a,,b,"))
    println(Regex("[a-z]+").matches("abc")); println("abc1".matches(Regex("[a-z]+"))); println(Regex("b") in "abc"); println(Regex("b").containsMatchIn("abc"))
    val m = Regex("(\\w+)@(\\w+)\\.com").matchEntire("joe@site.com"); val (user, host) = m!!.destructured; println("$user at $host"); println(Regex("x").matchEntire("xy")); println(m.groups[1]?.value); println(m.groups.size)
    println(Regex("^b", RegexOption.MULTILINE).findAll("b\nab\nb").count()); println(Regex("a.b").containsMatchIn("a\nb")); println(Regex("a.b", RegexOption.DOT_MATCHES_ALL).containsMatchIn("a\nb"))
    println(Regex("a b # c", RegexOption.COMMENTS).matches("ab")); println(Regex("a.b", RegexOption.LITERAL).containsMatchIn("axb")); println(Regex.escape("a.b")); println(Regex(Regex.escape("1+1")).containsMatchIn("1+1")); println(Regex.escapeReplacement("$1"))
    println("x.y".toRegex().pattern); println(Regex("a|b").toString()); println(Regex("\\p{Upper}\\p{Lower}+").find("the Cat")?.value); println(Regex("\\bcat\\b").find("concat cat")?.range); println(Regex("[\\w.-]+").find("!a.b-c!")?.value)
    println(Regex("a").replaceFirst("banana", "o")); println(Regex("(?<n>\\d+)").replace("a1", "<\${n}>")); println(Regex("\\d").find("a1b2", 2)?.value); println(Regex("[]a]+").find("x]a")?.value); println(Regex("\\u0041\\x42\\t").matches("AB\t"))
    for (p in listOf("(", "a)", "[a", "*a", "a{2", "a{3,1}", "\\", "(?<n>a)(?<n>b)")) try { Regex(p); println("ok $p") } catch (e: IllegalArgumentException) { println("bad $p") }
    try { Regex("a").replace("a", "$3") } catch (e: IndexOutOfBoundsException) { println(e.message) }; println(Regex("(a)|b").find("b")?.groupValues); println(Regex("(a)|b").find("b")!!.groups[1])
}

private fun part1() {
    println("a\r\nb\nc".split("\\R".toRegex())); println(Regex("[a-z&&b-y&&[^m]]+").find("azbmnop")?.value); println(Regex("[^\\d\\s]+").find("12 ab3")?.value); println(Regex("[a\\-z]+").find("b-az")?.value); println(Regex("[-a]+").find("x-a")?.value); println(Regex("[a-]+").find("x-a")?.value)
    println(Regex("^(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?:\\.(?!$)|$)){4}$").matches("192.168.1.1")); println(Regex("^[\\w.+-]+@[\\w-]+\\.[\\w.]+$").matches("a.b+c@d-e.co.uk"))
    println(Regex("(a+)+$").containsMatchIn("aaaaaaaaaaaaaaaaaaaa")); println(Regex("(\\()|(\\))").findAll("(a)").map { it.groups[1] != null }.toList()); println(Regex("").replace("ab", "-")); println(Regex("a|").findAll("ba").map { it.value }.toList())
    println(Regex("$").findAll("a\n").map { it.range }.toList()); println(Regex("(?m)$").findAll("a\nb\n").map { it.range.first }.toList()); println(Regex("(?m)^").findAll("a\nb\n").map { it.range.first }.toList()); println(Regex("(?i:A)b").findAll("ab aB Ab").map { it.value }.toList())
    println(Regex("a(?i)b|c").findAll("aB C c").map { it.value }.toList()); println(Regex("(?:(a)|b)*").find("ab")?.groupValues); println(Regex("(a)?b\\1").containsMatchIn("b")); println(Regex("\\.").split("a.b.")); println(Regex("x").split("")); println(Regex("").split("abc"))
    println(Regex("(?<year>\\d+)-(?<m>\\d+)").replace("2026-12", "\${m}/\${year}")); println(Regex("[A-Z]").replace("fooBarBaz") { "_" + it.value.lowercase() }); println("a  b   c".split(Regex(" +"), 2)); println("aXbX".replaceFirst(Regex("X"), "-"))
    println(Regex("a", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)).findAll("aA").count()); println(Regex("\\w+").find("  ab cd")?.next()?.value); println("k=v;a=b".split(";").map { Regex("(.)=(.)").find(it)!!.destructured.let { (k, v) -> k to v } })
    val t = Regex("""(\w+):(\d+)"""); when { t.matches("ab:12") -> println("yes") else -> println("no") }; println(t.matchEntire("ab:12")?.groupValues?.get(2)?.toInt()); println(Regex("é+").find("caféé!")?.value); println(Regex("^.{3}$").matches("a\u00e9\u4e2d")); println(Regex("[а-я]+").find("abc где")?.value)
    println(Regex("a").findAll("banana", 2).toList().size); try { Regex("a").find("abc", 9) } catch (e: IndexOutOfBoundsException) { println(e.message) }; println(Regex("a{0}b").find("ab")?.value); println(Regex("(?:ab){2,}").find("abababx")?.value); println(Regex("\\Qa.b\\E+").find("a.bbb")?.value); println(Regex("a.c$").find("abc\n")?.range)
    println(Regex("(?s).*").find("a\nb")?.value?.length); println(Regex("\\Aab\\z").matches("ab")); println(Regex("[[a-c][x-z]]+").find("mabxz")?.value); println(Regex("\\S+").findAll("the quick  fox").map { it.value.length }.sum()); println(Regex("(.)(.)(.)").replace("abc", "$3$2$1$0")); println(Regex("\\/\\-").matches("/-"))
    println(Regex("(?=(\\w+))\\1:").containsMatchIn("abc:")); println(Regex("(?<=(a|bc))d").find("bcd")?.groupValues); println(Regex("x*y??").findAll("xxyz").map { it.value }.toList()); println(Regex("[^\\W_]+").find("__ab_")?.value); println(Regex("a").matchAt("ba", 1)?.value); println(Regex("a").matchesAt("ba", 0))
}

data class Token(val kind: String, val text: String)
object Lex { private val re = Regex("""\s*(?:(\d+)|(\w+)|(.))"""); fun all(s: String): List<Token> = re.findAll(s).map { m -> when { m.groups[1] != null -> Token("num", m.groupValues[1]); m.groups[2] != null -> Token("id", m.groupValues[2]); else -> Token("op", m.groupValues[3]) } }.toList() }
fun parse(l: String): Pair<String, Int>? { val m = Regex("(\\w+)=(\\d+)").matchEntire(l) ?: return null; val (k, v) = m.destructured; return k to v.toInt() }
private fun countMatches(vararg rs: Regex) = rs.count { "abc" matches it }
private fun part2() { Lex.all("x1 = 42+y").forEach { println(it) }; println(parse("a=5")); println(parse("a")); println(countMatches(Regex("a.."), Regex("z")))
    val rules = mapOf("n" to Regex("\\d+"), "w" to Regex("[a-z]+")); for ((k, r) in rules) println(k + " " + r.find("ab12")?.value); val lines = "a: 1\nb: 2".lines().mapNotNull { Regex("(\\w): (\\d)").find(it) }.associate { it.groupValues[1] to it.groupValues[2].toInt() }; println(lines)
    var m: MatchResult? = Regex("\\w").find("ab"); while (m != null) { print(m.value + ";"); m = m.next() }; println(); println("A-B_C".split(Regex("[-_]")).joinToString("")); println("x".contains(Regex("x"))); val f: (MatchResult) -> CharSequence = { it.value.uppercase() }; println(Regex("[ab]").replace("cab", f)) }

fun main() { part0(); part1(); part2(); println(Regex("(a|b)*").matches("ab".repeat(500))) }
