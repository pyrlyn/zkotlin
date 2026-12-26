// `when` and `if` with branches of different types at the end of a lambda whose value nobody uses.
fun f(sb: StringBuilder): StringBuilder = sb.append("f")
fun on(x: Any, g: (Any) -> Unit) = g(x)
class Tag(val name: String) {
    val kids = mutableListOf<Any>()
    fun render(sb: StringBuilder = StringBuilder()): StringBuilder {
        sb.append(name)
        kids.forEach { when (it) { is Tag -> it.render(sb); is String -> sb.append(it) } }
        return sb.append("/")
    }
}

fun main() {
    val sb = StringBuilder()
    mutableListOf<Any>("a", 1).forEach { when (it) { is Int -> f(sb); is String -> sb.appendLine("x$it") } }
    listOf<Any>("a", 1).forEach { when (it) { is Int -> sb.append("i"); is String -> sb.length } }
    on("a") { when (it) { is Int -> sb.append("i"); is String -> it + "z" } }
    on(3) { if (it is Int) sb.append("i") else listOf(1) }
    println(sb)
    val n = Tag("a")
    n.kids.add("t")
    n.kids.add(Tag("b"))
    println(n.render())
}
