fun g(x: String) = "String"
fun g(x: Any) = "Any"
fun f(a: Any): String { val s = a as String; return g(a) }
fun h(a: Any): String = (a as String).k(a)
fun String.k(x: String) = "String"
fun String.k(x: Any) = "Any"
fun main() { println(f("")); println(h("")) }
