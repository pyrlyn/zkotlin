var trace = ""
open class Parent {
    init { trace += "p" }
    companion object { init { trace += "P" } }
}
class Child : Parent() {
    init { trace += "c" }
    companion object { init { trace += "C" } }
}
fun main() {
    Child()
    Child()
    println(trace)
}
