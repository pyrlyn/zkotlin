class Page { private val sb = StringBuilder(); private var depth = 0
    val twice: Page.() -> Unit = { line("a"); line("b") }
    fun line(s: String) { sb.append("  ".repeat(depth)).append(s).append('\n') }
    fun tag(n: String, body: Page.() -> Unit) { line("<$n>"); depth++; body(); depth--; line("</$n>") }
    fun list(xs: List<Int>, item: Page.(Int) -> Unit) { for (x in xs) item(x) }
    fun both() { twice(); this.twice() }
    fun text() = sb.toString() }
fun page(f: Page.() -> Unit): String { val p = Page(); p.f(); return p.text() }
open class Step { open fun run(f: Step.() -> String) = f(); fun name() = "step" }
class Big : Step() { override fun run(f: Step.() -> String) = "big " + f() }
fun main() {
    print(page { tag("ul") { list(listOf(1, 2)) { tag("li") { line("n$it") } } }; both() })
    println(Step().run { name() }); println(Big().run { name() + "!" })
}
