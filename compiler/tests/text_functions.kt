// Text, number and list functions of the standard library. Expected output: real Kotlin.
data class P(val n: String, val a: Int)

fun t1() {
    println("7".padStart(3, '0'))
    println("ab".padEnd(4, '.') + "|")
    println("ab".padStart(4) + "|")
}
fun t2() {
    println("a.b.c".substringAfter("."))
    println("a.b.c".substringBefore("."))
}
fun t3() {
    println("a.b.c".substringAfterLast('.'))
    println("a.b.c".substringBeforeLast("."))
    println("abc".substringAfter("x", "none"))
}
fun t4() {
    println("prefix-x".removePrefix("prefix-"))
    println("x.kt".removeSuffix(".kt"))
}
fun t5() {
    println("[x]".removeSurrounding("[", "]"))
}
fun t6() {
    println("3.25".toDouble() + 1)
}
fun t7() {
    println("x".toDoubleOrNull())
    println("2.5".toDoubleOrNull())
}
fun t8() {
    println(255.toString(16))
    println((-5).toString(2))
    println(35L.toString(36))
}
fun t9() {
    println("ff".toInt(16))
    println("zz".toIntOrNull(16))
}
fun t10() {
    println(5.coerceIn(1, 3))
    println(5.coerceAtMost(4))
    println(5.coerceAtLeast(9))
}
fun t11() {
    println(2.5.coerceIn(0.0, 1.0))
    println(7L.coerceAtMost(3L))
}
fun t12() {
    println(5.coerceIn(1..3))
}
fun t13() {
    println('a'.uppercaseChar())
    println('B'.lowercaseChar())
}
fun t14() {
    println('7'.digitToInt())
    println('x'.isLetterOrDigit())
    println('A'.isUpperCase())
}
fun t15() {
    println(1.5.equals(1.5))
    println(1.equals(1))
}
fun t16() {
    println("a".equals("A", ignoreCase = true))
}
fun t17() {
    println(1.5.compareTo(2.0))
}
fun t18() {
    val (a, b) = "k=v".split("=")
    println(a + b)
}
fun t19() {
    println("a,b;c".split(",", ";"))
}
fun t20() {
    println("a b c".split(" ", limit = 2))
}
fun t21() {
    println("l1\nl2".lines())
}
fun t22() {
    println("abc".first())
    println("abc".last())
}
fun t23() {
    println("abc".indexOf('c'))
    println("abcabc".lastIndexOf("bc"))
}
fun t24() {
    println("a-b".replace('-', '+'))
    println("abc".contains("b"))
}
fun t25() {
    println("Hello".count { it == 'l' })
    println("abc".toList())
}
fun t26() {
    println("abc".toCharArray().size)
}
fun t27() {
    println(listOf(1, 2, 3).joinToString(prefix = "<", postfix = ">", separator = "|") { "n$it" })
}
fun t28() {
    println(listOf(1, 2, 3, 4).joinToString(limit = 2))
}
fun t29() {
    println("abc".compareTo("abd"))
    println("a" < "b")
}
fun t30() {
    println(maxOf(1, 2, 3))
    println(minOf(1.5, 2.5))
}
fun t31() {
    println(maxOf("a", "b"))
}
fun t32() {
    println("hello world".split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } })
}
fun t33() {
    println("hello".replaceFirstChar { it.uppercaseChar() })
}
fun t34() {
    println("%d %s %.2f".format(1, "a", 1.5))
    println("abc".repeat(2))
    println("  x ".trim() + "|")
}
fun t35() {
    println("x\n".trimEnd() + "|")
}
fun t36() {
    val r = mutableListOf(2, 1, 3); r.sortBy { -it }
    println(r); r.reverse()
    println(r)
}
fun t37() {
    val r = mutableListOf(2, 1, 3, 5); r.removeAll { it > 3 }
    println(r); r.retainAll { it > 1 }
    println(r)
}
fun t38() {
    println(mapOf(3 to 1, 1 to 2).entries.sortedBy { it.key })
}
fun t39() {
    println(listOf(1, 2, 3).runningFold(0) { a, b -> a + b })
    println(listOf(1, 2, 3).zipWithNext())
}
fun t40() {
    println(arrayOf(1, 2).joinToString())
    println(intArrayOf(3, 1, 2).sorted())
}
fun t41() {
    println(Array(3) { it * it }.toList())
    println(intArrayOf(5, 6).withIndex().map { it.index })
}
fun t42() {
    repeat(2) { println(it) }; val t = run { 5 }
    println(t)
}
fun t43() {
    println(require(true))
}
fun t44() {
    try { check(false) { "bad" } } catch (e: IllegalStateException) { println(e.message) }
}
fun t45() {
    println(runCatching { error("x") }.isFailure)
}
fun t46() {
    for (s in listOf("1e400", "-1e400", "1e-400", "-0", "-0.0", ".5", "5.", "+7", " 1.5 ", "1.5f", "2d", "NaN", "-Infinity", "00012.50", "123456789012345678901234567890", "0.000000000000000000000000000012345")) println(s.toDouble())
}
fun t47() {
    for (s in listOf("", " ", ".", "e5", "1e", "1e+", "--1", "1.2.3", "abc", "1_0", "nan", "0x10")) println(s.toDoubleOrNull())
}
fun t48() {
    println("x".toFloatOrNull())
    println("2.5".toFloatOrNull())
}
fun t49() {
    try { "abc".toDouble() } catch (e: NumberFormatException) { println(e.message) }
}
fun t50() {
    try { "".toDouble() } catch (e: NumberFormatException) { println(e.message) }
}
fun t51() {
    println(Long.MIN_VALUE.toString(2))
    println(Long.MIN_VALUE.toString(16))
    println(Int.MIN_VALUE.toString(36))
    println(0.toString(2))
}
fun t52() {
    println("-80000000".toInt(16))
    println("80000000".toIntOrNull(16))
    println("-8000000000000000".toLong(16))
    println("7fffffffffffffff".toLong(16))
    println("8000000000000000".toLongOrNull(16))
}
fun t53() {
    println("+ff".toInt(16))
    println("".toIntOrNull(16))
    println("-".toIntOrNull(16))
    println("Zz".toInt(36))
}
fun t54() {
    println("a,b;c".split(',', ';'))
    println("a,b,c,d".split(",", limit = 3))
    println(",a,".split(",", ";"))
    println("abc".split("x", limit = 1))
    println("a--b-c".split("--", "-"))
}
fun t55() {
    println("Hello".equals("hELLO", ignoreCase = true))
    println("Hello".contains("ELL", ignoreCase = true))
    println("Hello".startsWith("he", ignoreCase = true))
    println("Hello".endsWith("LO", true))
    println("a".compareTo("B", ignoreCase = true))
}
fun t56() {
    println("abc".padStart(2))
    println("".padEnd(3, 'x'))
    println("[[x]]".removeSurrounding("["))
    println("aXbX".replaceFirst("X", "-"))
    println("".replaceFirstChar { it.uppercase() })
}
fun t57() {
    try { "a".padStart(-1) } catch (e: IllegalArgumentException) { println(e.message) }
}
fun t58() {
    println("  a b ".trimStart() + "|")
    println("  a b ".trimEnd() + "|")
    println(" ".isNotBlank())
    println("ab".isNotBlank())
}
fun t59() {
    println('5'.isDigit())
    println('a'.isLetter())
    println('_'.isLetterOrDigit())
    println(' '.isWhitespace())
    println('\t'.isWhitespace())
    println('a'.isLowerCase())
    println('q'.uppercase() + 'W'.lowercase() + 'e'.titlecase())
}
fun t60() {
    println('f'.digitToInt(16))
    println('x'.digitToIntOrNull())
    println(7.digitToChar())
    println('9'.digitToIntOrNull())
}
fun t61() {
    try { 'x'.digitToInt() } catch (e: IllegalArgumentException) { println(e.message) }
}
fun t62() {
    println(5.coerceIn(7, 9))
    println("m".coerceIn("a", "f"))
    println(5L.coerceIn(1L..3L))
    println(0.5f.coerceAtLeast(1.5f))
    println('c'.coerceAtMost('b'))
}
fun t63() {
    try { 5.coerceIn(3, 1) } catch (e: IllegalArgumentException) { println(e.message) }
}
fun t64() {
    try { 5.coerceIn(3..1) } catch (e: IllegalArgumentException) { println(e.message) }
}
fun t65() {
    println(1.5.equals(1.5))
    println(0.0.equals(-0.0))
    println((0.0 / 0.0).equals(0.0 / 0.0))
    println(1.5.equals(1))
    println(1.5f.equals(1.5f))
}
fun t66() {
    println(maxOf(1, 2, 3))
    println(minOf(3, 2, 1, 5))
    println(maxOf("a", "c", "b"))
    println(minOf(1L, 2L))
    println(maxOf(1.5, 2.5, 0.5))
}
fun t67() {
    val r = mutableListOf(2, 1, 3, 5)
    println(r.removeAll { it > 3 })
    println(r)
    println(r.retainAll { it > 1 })
    println(r)
    println(r.removeAll { it > 100 }); r.reverse()
    println(r)
}
fun t68() {
    val r = mutableListOf("a", "b", "c", "d"); r.reverse()
    println(r); r.removeAll { it == "b" }
    println(r); r.retainAll { it == "zz" }
    println(r)
}
fun t69() {
    println(listOf(1, 2, 3).runningFold("") { a, b -> a + b })
    println(listOf(1, 2, 3).scan(0) { a, b -> a + b })
    println(listOf(1, 2, 3).foldRight("") { a, b -> b + a })
    println(listOf(4, 5).foldIndexed(0) { i, a, b -> a + i * b })
}
fun t70() {
    println(listOf(1, 3, 6).zipWithNext { a, b -> b - a })
    println(listOf("a", "b", "c").zipWithNext())
    println(listOf(1).zipWithNext())
}
fun t71() {
    println(255.toString())
    println("12".toInt() + 1)
    println("x=1".substringBefore('=') + "x=1".substringAfter('='))
}
fun t72() {
    val s: String? = null
    println(s?.padStart(3))
    println(s.isNullOrEmpty())
    println(s.isNullOrBlank())
    println(s.orEmpty() + "|")
    println("".ifEmpty { "e" })
    println(" ".ifBlank { "b" })
}
fun t73() {
    val s: String? = null
    println(s?.padStart(3))
    println(s.isNullOrEmpty())
    println(s.isNullOrBlank())
    println(s.orEmpty() + "|")
}
fun t74() {
    println("".ifEmpty { "e" })
    println(" ".ifBlank { "b" })
    println("a".ifEmpty { "e" }); val s: String? = "q"; if (!s.isNullOrEmpty()) println(s.length)
    println("a".isNullOrBlank())
}
fun t75() {
    val l: List<Int>? = null
    println(l.orEmpty())
    println(l.isNullOrEmpty())
    println(listOf(1).orEmpty())
    println(listOf<Int>().ifEmpty { listOf(5) })
    println(listOf(1).isNullOrEmpty())
}
fun t76() {
    println("a b".split(" ").map { it.uppercase() })
    println("k: v".substringBefore(":").trim())
    println("abc".uppercase().lowercase())
}
fun t77() {
    data class Q(val limit: Int)
    println(Q(3).limit)
    println("%5d|%-5s|".format(3, "a"))
}
fun t80() {
    class T { fun toInt(x: Int) = x * 2; fun toString(x: Int) = "t" + x; fun split(a: String, b: String) = a + b }
    println(T().toInt(4))
    println(T().toString(4))
    println(T().split("a", "b"))
}

fun main() {
    t1()
    t2()
    t3()
    t4()
    t5()
    t6()
    t7()
    t8()
    t9()
    t10()
    t11()
    t12()
    t13()
    t14()
    t15()
    t16()
    t17()
    t18()
    t19()
    t20()
    t21()
    t22()
    t23()
    t24()
    t25()
    t26()
    t27()
    t28()
    t29()
    t30()
    t31()
    t32()
    t33()
    t34()
    t35()
    t36()
    t37()
    t38()
    t39()
    t40()
    t41()
    t42()
    t43()
    t44()
    t45()
    t46()
    t47()
    t48()
    t49()
    t50()
    t51()
    t52()
    t53()
    t54()
    t55()
    t56()
    t57()
    t58()
    t59()
    t60()
    t61()
    t62()
    t63()
    t64()
    t65()
    t66()
    t67()
    t68()
    t69()
    t70()
    t71()
    t72()
    t73()
    t74()
    t75()
    t76()
    t77()
    t80()
}
