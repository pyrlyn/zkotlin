interface Shape { fun area(): Double; fun name(): String; val sides: Int }
class Sq(val a: Double) : Shape { override fun area() = a * a; override fun name() = "sq"; override val sides = 4 }
class Odd(val s: String) : Shape { override fun area(): Nothing = throw UnsupportedOperationException("no area of $s"); override fun name() = TODO("name"); override val sides: Nothing get() = error("sides of $s") }
abstract class Base { abstract fun run(n: Int): String; fun twice(n: Int) = run(n) + run(n) }
class Fine : Base() { override fun run(n: Int) = "r$n" }
class Broken : Base() { override fun run(n: Int): Nothing = error("broken $n") }
fun main() {
    val ss = listOf(Sq(2.0), Odd("blob"))
    for (s in ss) { try { println(s.area()) } catch (e: UnsupportedOperationException) { println(e.message) }
        try { println(s.name() + "!") } catch (e: NotImplementedError) { println(e.message) }
        try { println(s.sides + 1) } catch (e: IllegalStateException) { println(e.message) } }
    for (b in listOf<Base>(Fine(), Broken())) try { println(b.twice(3)) } catch (e: IllegalStateException) { println(e.message) }
}
