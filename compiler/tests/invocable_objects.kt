class Adder(val k: Int) { operator fun invoke(a: Int, b: Int = 1) = a + b + k }
fun mk(k: Int) = Adder(k)
class H { val add = Adder(3); fun get(k: Int) = Adder(k) }
fun f(k: Int): (Int) -> Int = { it * k }
fun main() { println(mk(2)(3, 4)); println(H().add(1)); println(H().get(5)(1, 1)); println(f(3)(4)); println(listOf(mk(1))[0](2)); println((mk(1))(5)) }
