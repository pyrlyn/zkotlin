enum class Op(val sym: String) : (Int, Int) -> Int { ADD("+") { override fun invoke(a: Int, b: Int) = a + b }, MUL("*") { override fun invoke(a: Int, b: Int) = a * b } }
fun main() { println(Op.entries.map { it(2, 3) }); println(Op.MUL(3, 4)); println(listOf(1, 2, 3).reduce(Op.ADD)) }
