fun f(m: Map<String, Any?>) = m.size
class C(val m: Map<String, Any?>)
fun main() {
 println(f(mapOf("a" to "x", "b" to 1)))
 val x: Map<String, Any?> = mapOf("a" to "x", "b" to 1)
 println(x.size)
 println(C(mapOf("a" to "x", "b" to 1)).m.size)
}
