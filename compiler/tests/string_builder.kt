// StringBuilder: changing the text, and reading it like a string.

data class P(val n: String, val a: Int)

fun t0() {
    val s = StringBuilder("hello")
    println(s[1])
    println(s.isEmpty())
    println(s.isNotEmpty())
}

fun t1() {
    val s = StringBuilder("hello")
    println(s.indexOf("l"))
    println(s.lastIndexOf("l"))
}

fun t2() {
    val s = StringBuilder()
    s.append("a", "b")
    println(s)
}

fun t3() {
    val s = StringBuilder("abc")
    for (c in s) println(c)
}

fun t4() {
    val s = StringBuilder("abc")
    println(s.first())
    println(s.last())
    println(s.contains("b"))
    println(s.startsWith("a"))
}

fun t5() {
    val s = StringBuilder("hello")
    s[0] = 'j'
    println(s)
}

fun t6() {
    val s = StringBuilder("hello")
    s.insert(0, "z")
    println(s)
    s.insert(2, 5)
    println(s)
    s.insert(1, 'q')
    println(s)
}

fun t7() {
    val s = StringBuilder("hello")
    println(s.reverse())
    println(s)
}

fun t8() {
    val s = StringBuilder("hello")
    s.deleteAt(0)
    println(s)
    s.deleteRange(1, 3)
    println(s)
}

fun t9() {
    val s = StringBuilder("hello")
    s.delete(1, 3)
    println(s)
    s.setLength(1)
    println(s)
}

fun t10() {
    val s = StringBuilder("hello")
    s.replace(1, 3, "XYZ")
    println(s)
    s.clear()
    println(s.length)
}

fun t11() {
    val s = StringBuilder()
    s.append("a").appendLine("b").append(1).append(2.5).append(true).append('c').append(null as String?)
    println(s)
}

fun t12() {
    val s = StringBuilder("hello")
    println(s.substring(1))
    println(s.substring(1, 3))
    println(s.lastIndex)
    println(s.filter { it > 'g' })
}

fun t13() {
    val s = StringBuilder("hello")
    s.append("abcdef", 1, 3)
    println(s)
    println(s.toString() == "hellobc")
    println("$s!")
}

fun t14() {
    val s = buildString { append("abc"); insert(0, 'x'); reverse(); deleteAt(1) }
    println(s)
}

fun t15() {
    val s = StringBuilder("a,b")
    println(s.split(","))
    println(s.length)
    println(s.isBlank())
    println('a' in s)
    println(s.map { it.uppercaseChar() })
    println(s.toString().length)
}

fun t16() {
    val s = StringBuilder("ab")
    val t = StringBuilder("cd")
    s.append(t)
    println(s)
    println("<$s>")
    val same = s
    println(s === same)
}

fun t17() {
    val s = StringBuilder("hello")
    try { s.deleteAt(9) } catch (e: IndexOutOfBoundsException) { println("oob") }
    try { s.insert(7, "a") } catch (e: IndexOutOfBoundsException) { println("oob") }
    println(s)
}

fun t18() {
    val s = StringBuilder("hello")
    s.setRange(0, 2, "J")
    println(s)
    s.appendRange("xyz", 1, 3)
    println(s)
    println(s.any { it == 'z' })
    println(s.count { it == 'l' })
}

fun t19() {
    val s = StringBuilder("abc")
    for ((i, c) in s.withIndex()) println("$i$c")
    for (i in s.indices) print(s[i])
    println()
}

fun t20() {
    fun f(b: StringBuilder) { b.append("!"); b[0] = 'X' }
    val s = StringBuilder("ab")
    f(s)
    f(s)
    println(s)
    println(s.endsWith("!!"))
    println(s.lastIndex)
}

fun t21() {
    val s = StringBuilder()
    for (i in 1..3) { if (s.isNotEmpty()) s.append(", "); s.append(i) }
    println(s.toString())
}

fun t22() {
    val s = StringBuilder("x")
    s.insert(1, 1.5).insert(0, true).insert(0, P("q", 1))
    println(s)
    s.insert(0, null as String?)
    println(s)
}

fun t23() {
    val s = StringBuilder("abc")
    s.deleteCharAt(0)
    s.setCharAt(0, 'z')
    println(s)
    println(s.reversed())
    println(s)
}

fun main() {
    t0()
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
}
