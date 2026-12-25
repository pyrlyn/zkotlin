import kotlin.collections.List as KList
class Bag { class Set(val xs: KList<Int>); interface Entry { val k: String }; class Map : Entry { override val k = "m" } }
enum class Level { Error, Info; companion object { fun of(s: String): Level = if (s == "e") Error else Info } }
class Log { sealed interface Level { object Error : Level; object Info : Level; enum class Tag { Error, Other } }
  fun p(l: Level) = when (l) { is Level.Error -> "E"; Level.Info -> "I" }
  inner class Entry(val t: String) { fun s() = t + p(Level.Error) + "${Level.Tag.Error}" } }
abstract class Base { class Item(val a: Int); interface Listener { fun on(i: Item) } }
class Derived : Base() { fun mk() = Item(5); class Own(val i: Item) }
class Other { class Item(val b: String) ; class Listener }
fun main() {
    println(Bag.Set(listOf(1, 2)).xs); println(Bag.Map().k); println(Level.of("e")); println(Log().p(Log.Level.Info)); println(Log().Entry("t").s())
    println(Derived.Own(Derived().mk()).i.a); println(Other.Item("b").b)
    val l = object : Base.Listener { override fun on(i: Base.Item) { println("on ${i.a}") } }; l.on(Base.Item(3))
    val s: kotlin.collections.Set<kotlin.Int> = setOf(1, 1); println(s); println(mapOf(1 to 2).entries.map { it.key }); println(kotlin.math.abs(-3))
}
