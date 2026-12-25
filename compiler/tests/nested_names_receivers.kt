class A {
    class A { val n = "inner" }
    fun A.foo(): String = "foo $n"
    val A?.bar: String get() = "bar ${this?.n}"
    fun go() = A().foo() + " " + A().bar
}
class Box { class List<T>(val x: T); fun <T> List<T>.get() = x; fun List<Int>.twice() = x * 2; fun go() = List("a").get() + List(4).twice() }
fun main() { println(A().go()); println(with(A()) { A.A().foo() }); println(Box().go()) }
