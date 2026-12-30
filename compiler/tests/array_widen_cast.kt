open class Parent(val x: Int)
class Child : Parent(42)

fun read(a: Array<out Child>): Int = (a as Array<out Parent>)[0].x

fun main() {
    println(read(arrayOf(Child())))
}
