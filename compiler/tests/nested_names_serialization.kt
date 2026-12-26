import kotlinx.serialization.*
import kotlinx.serialization.json.*
@Serializable sealed interface Msg { @Serializable @SerialName("text") data class Text(val s: String) : Msg; @Serializable data class Error(val code: Int) : Msg }
@Serializable sealed class Cmd { @Serializable data class Text(val t: Int) : Cmd(); @Serializable @SerialName("stop") object Stop : Cmd() }
@Serializable data class Page(val items: List<Item>, val kind: Kind) { @Serializable data class Item(val a: Int); enum class Kind { A, List } }
@Serializable data class Book(val items: List<Item>) { @Serializable data class Item(val b: String) }
fun main() {
    val ms: List<Msg> = listOf(Msg.Text("a"), Msg.Error(3)); val s = Json.encodeToString(ms); println(s); println(Json.decodeFromString<List<Msg>>(s))
    val c: List<Cmd> = listOf(Cmd.Text(1), Cmd.Stop); println(Json.encodeToString(c))
    println(Json.encodeToString(Page(listOf(Page.Item(1)), Page.Kind.List))); println(Json.decodeFromString<Book>("""{"items":[{"b":"x"}]}"""))
}
