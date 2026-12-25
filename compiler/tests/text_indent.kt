// `trimIndent`, `trimMargin` and their relatives on text that is only known when the program runs.
data class P(val x: Int)
fun table(name: String, rows: List<String>) = """
    table $name
      rows: ${rows.size}

    end
""".trimIndent()
fun margin(n: Int, prefix: String) = """
    |first $n
    |  second
   no margin
    #third
""".trimMargin(prefix)
fun show(s: String) = println(s.lines().joinToString("|") { "[$it]" })
fun fails(f: () -> Unit) { try { f() } catch (e: IllegalStateException) { println("state: ${e.message}") } catch (e: IllegalArgumentException) { println("argument: ${e.message}") } }
fun pick(op: Char): Int = when (op) { '+' -> 1; else -> error(op) }
fun main() {
    show(table("users", listOf("a", "b")))
    show(margin(1, "|"))
    show(margin(2, "#"))
    val texts = listOf("", "   ", "a", "  a\n b", "\n\n  a\n\n", "\t\ta\n\tb", "  a\r\n  b", "\n   \n  x\n ")
    for (t in texts) { show(t.trimIndent()); show(t.trimMargin()); show(t.prependIndent()); show(t.prependIndent("> ")); show(t.replaceIndent("--")) }
    fails { margin(3, " ") }
    fails { pick('*') }
    fails { error(P(1)) }
    fails { error(42) }
    fails { error(listOf(1, 2)) }
    val s: String? = "text"
    fails { if (s != null) error(s) }
    println(pick('+'))
}
