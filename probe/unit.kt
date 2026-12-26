data class A(val x: Unit)
fun main() {
    val a = A(Unit)
    println(a.x)
    println(a.component1())
    println(a.component1() is Unit)
    println(a.x is Unit)
    println(a.x == Unit)
}
