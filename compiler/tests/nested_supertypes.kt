abstract class Base { class Item(val a: Int); interface Lis { fun on(i: Item) }; open class P(val z: Int) }
class T : Base.Lis { override fun on(i: Base.Item) { println("T ${i.a}") } }
class U(z: Int) : Base.P(z), Base.Lis { override fun on(i: Base.Item) { println("U ${i.a} $z") } }
fun main() { T().on(Base.Item(3)); U(4).on(Base.Item(3)) }
