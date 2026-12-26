sealed class Json {
    data class Str(val v: String) : Json()
    data class Num(val v: Double) : Json()
    data class Array(val items: List<Json>) : Json()
    data class Object(val fields: Map<String, Json>) : Json()
    data class Boolean(val v: kotlin.Boolean) : Json()
    object Null : Json()
    fun render(): String = when (this) {
        is Str -> "\"$v\""
        is Num -> v.toString()
        is Array -> items.joinToString(",", "[", "]") { it.render() }
        is Object -> fields.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value.render()}" }
        is Boolean -> "$v"
        Null -> "null"
    }
}
sealed interface Load { data object Loading : Load; data class Success(val items: List<String>) : Load; data class Error(val message: String) : Load }
sealed interface Save { data object Loading : Save; data class Success(val id: Int) : Save; data class Error(val message: String, val cause: Throwable?) : Save }
fun show(l: Load) = when (l) { Load.Loading -> "loading"; is Load.Success -> l.items.toString(); is Load.Error -> "load ${l.message} ${Load.Error("x").message}" }
fun show(s: Save) = when (s) { is Save.Loading -> "saving"; is Save.Success -> "saved ${s.id}"; is Save.Error -> "save ${s.message} ${s.cause?.message}" }
class Tree { class Node(val v: Int, var next: Node? = null); var root: Node? = null
    fun add(v: Int) { root = Node(v, root) }
    fun sum(): Int { var s = 0; var n: Node? = root; while (n != null) { s += n.v; n = n.next }; return s } }
class Ring { class Node(val name: String) { fun twice() = Node(name + name) }; val nodes = mutableListOf<Node>()
    fun add(n: String): Ring { nodes.add(Node(n)); return this } }
class Node(val top: Int)
enum class Shape { Pair, List; fun other() = if (this == Pair) List else Pair }
fun main() {
    val j = Json.Object(mapOf("a" to Json.Array(listOf(Json.Num(1.5), Json.Null, Json.Boolean(true))), "b" to Json.Str("s")))
    println(j.render()); println(Json.Array(listOf(Json.Str("q")))); println(Json.Boolean(false))
    for (l in listOf(Load.Loading, Load.Success(listOf("a", "b")), Load.Error("e"))) println(show(l) + " " + l)
    for (s in listOf(Save.Loading, Save.Success(3), Save.Error("e", IllegalStateException("c")), Save.Error("f", null))) println(show(s))
    println(Save.Success(4)); println(Load.Loading); println(Save.Loading)
    val t = Tree(); t.add(1); t.add(5); println(t.sum()); println(Tree.Node(9).v)
    println(Ring().add("x").add("y").nodes.map { it.twice().name }); println(Node(3).top)
    println(Shape.Pair.other()); println(Shape.valueOf("List")); println(Load.Error::class.simpleName); println(Pair(1, 2)); println(listOf(Load.Error("a")) == listOf(Load.Error("a")))
    println(Save.Error("z", null) == Save.Error("z", null)); val e: Any = Save.Success(1); println(e is Save.Success); println(e is Load.Success)
    val mk = Load::Error; println(mk("ref"))
}
