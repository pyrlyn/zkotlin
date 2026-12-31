class Elem {
    val item: Elem get() = this
    operator fun get(i: Int): Elem { println("member get"); return this }
    operator fun set(i: Int, v: Elem) { println("member set") }
    operator fun plusAssign(v: String) { println("member +=") }
    operator fun invoke(v: String) { println("member invoke") }
    operator fun inc(): Elem { println("member inc"); return this }
}

operator fun Elem?.get(i: Int): Elem? { println("extension get"); return this }
operator fun Elem?.set(i: Int, v: Elem?) { println("extension set") }
operator fun Elem?.plusAssign(v: String) { println("extension +=") }
operator fun Elem?.invoke(v: String) { println("extension invoke") }
operator fun Elem?.inc(): Elem { println("extension inc"); return this!! }

fun runOps(e: Elem?) {
    e?.item[1]
    (e?.item)[1]
    (e?.item)[1] = e
    (e?.item) += "x"
    (e?.item)("x")
    (e?.item)[1] += "y"
    (e?.item[1]) += "x"
    ++(e?.item[1])
}
fun main() {
    runOps(Elem())
    val e: Elem? = null
    (e?.item)[0]
}
