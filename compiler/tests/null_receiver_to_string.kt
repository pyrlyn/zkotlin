// `toString()` and `hashCode()` on a null reference are "null" and 0, also when the class has its own.
open class Named(val name: String) {
    override fun toString() = "Named($name)"
    override fun hashCode() = 7
    override fun equals(other: Any?) = other is Named && other.name == name
}
class Loud(name: String) : Named(name) { override fun toString() = name + "!" }
data class Point(val x: Int, val y: Int)
data class Segment(val from: Point?, val to: Point?)
class Plain
interface Labelled { override fun toString(): String; override fun hashCode(): Int }
class Tag(val s: String) : Labelled { override fun toString() = "#$s"; override fun hashCode() = 3 }
enum class Side { LEFT { override fun toString() = "l" }, RIGHT }
class Broken { override fun toString(): String = throw IllegalStateException("no text") }

fun named(n: Int): Named? = if (n == 0) null else if (n == 1) Named("n$n") else Loud("n$n")
fun point(n: Int): Point? = if (n == 0) null else Point(n, n + 1)
fun <T> text(x: T): String = x.toString()
fun <T : Any> hash(x: T?): Int = x.hashCode()

class Holder(var p: Point?) {
    fun show() = p.toString() + "/" + toString()
    override fun toString() = "Holder"
}

fun main() {
    for (i in 0..2) println(named(i).toString() + " " + named(i).hashCode() + " " + point(i).toString())
    val p: Point? = null
    println(p.toString().length)
    println(p.hashCode())
    println(point(1).hashCode() == Point(1, 2).hashCode())
    println(Segment(null, Point(1, 2)).toString() + " " + Segment(null, null).hashCode())
    val s: Segment? = Segment(null, null)
    println(s?.from.toString() + " " + s?.to.hashCode())
    println(s?.from?.toString() ?: "elvis")

    val plain: Plain? = null
    println(plain.toString() + " " + plain.hashCode())
    val none: Labelled? = null
    val tag: Labelled? = Tag("t")
    println(none.toString() + " " + none.hashCode() + " " + tag.toString() + " " + tag.hashCode())
    val side: Side? = null
    println(side.toString() + " " + (Side.LEFT as Side?).toString() + " " + Side.RIGHT.toString())
    val pair: Pair<Int, String>? = null
    println(pair.toString() + " " + pair.hashCode() + " " + (1 to "a").toString())
    println(null.toString() + " " + null.hashCode())
    println(text<Named?>(null) + " " + text<Point?>(null) + " " + text(Point(3, 4)) + " " + hash<Point>(null) + " " + hash(Named("h")))

    println(Holder(null).show() + " " + Holder(Point(5, 6)).show())
    val list = listOf(null, Point(7, 8))
    println(list.map { it.toString() })
    println(list[0].toString() + " " + list[1].toString())

    for (b in listOf<Broken?>(null, Broken())) println(try { b.toString() } catch (e: IllegalStateException) { "caught ${e.message}" })
}
