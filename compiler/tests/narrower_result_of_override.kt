open class Conf { open val limit: Int? = null; open fun tag(): Any = "none"; open val title: String? = null; fun show() = "$limit ${tag()} $title ${limit ?: -1}" }
class Small : Conf() { override val limit = 5; override fun tag() = 7; override val title = "small" }
open class Mid : Conf() { override fun tag(): String = "mid"; fun len() = tag().length }
class Low : Mid() { override fun tag() = "lowest"; override val limit: Int get() = tag().length }
abstract class Cell { abstract val value: Any; abstract fun next(): Any?; override fun toString() = "[$value ${next()}]" }
class IntCell(override val value: Int) : Cell() { override fun next() = value + 1 }
class TextCell(override val value: String) : Cell() { override fun next(): String? = null }
class ListCell(override val value: List<Int>) : Cell() { override fun next(): Cell = IntCell(value.size) }
class DblCell(override val value: Double) : Cell() { override fun next(): Boolean = value > 1 }
interface Named { val id: Any? }
abstract class Ent : Named { abstract override val id: Long? ; fun known() = id != null }
class User(override val id: Long) : Ent()
class Guest : Ent() { override val id: Long? = null }
fun main() {
    for (c in listOf(Conf(), Small(), Mid(), Low())) println(c.show())
    println(Small().limit + 1); println(Small().tag() + 1); println(Low().len()); val m: Mid = Low(); println(m.tag().uppercase())
    for (c in listOf(IntCell(1), TextCell("t"), ListCell(listOf(1, 2)), DblCell(1.5))) { println(c); val v = c.value; println(if (v is Int) v + 1 else "$v!") }
    println(IntCell(4).next() * 2)
    val es: List<Ent> = listOf(User(4L), Guest()); for (e in es) println("${e.id} ${e.known()}")
    val ns: List<Named> = es; for (n in ns) println(n.id); println(User(6L).id + 1)
}
