// The object in a builder lambda passes the results of its own untyped methods to the builder, and a property takes the
// type of a method without a declared return type.
class Buildee<T> { var v: T? = null
  fun consume(a: T) { v = a }
  fun produce(): T = v!! }
fun <T> build(f: Buildee<T>.() -> Unit): Buildee<T> = Buildee<T>().apply(f)
class K {
  val a = build { object { fun bar() { consume(foo()) }
     private fun foo() = "OK" }.bar() }
  val b = build { object { fun bar() { consume(one()) }
     fun one() = two()
     fun two() = 41 }.bar() }
  val c = label()
  fun label() = "label " + size()
  private fun size() = 3
}
fun main() { val k = K(); println(k.a.produce()); println(k.b.produce() + 1); println(k.c) }
