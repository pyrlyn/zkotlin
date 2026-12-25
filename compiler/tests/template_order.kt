// A template is complete before any of it is printed, whatever its parts do.
fun f(): Int { println("inside"); return 1 }
fun g(): Int { throw IllegalStateException("no") }
class P(val x: Int) { override fun toString(): String { println("str"); return "P" + x } }
fun main() {
    println("a ${f()} b")
    print("c ${f()} d ${f()}\n")
    try { println("lost ${g()}") } catch (e: IllegalStateException) { println(e.message) }
    println("obj ${P(1)} ${P(2)}")
    println("p " + f() + " q")
    val s = "v ${f()}"; println(s)
    val n = 3; println("n=$n ${n + 1} ${n.toString().length}")
}
