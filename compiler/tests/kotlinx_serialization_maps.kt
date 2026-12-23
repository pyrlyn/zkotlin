// @Serializable properties of map types: keys become JSON strings, the order of the entries is kept.
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
data class Point(val x: Int, val y: Int)

@Serializable
class Scene(
    val names: Map<String, Int>,
    val points: Map<Int, Point>,
    val groups: Map<String, List<Long>>,
    val nested: Map<Long, Map<String, Boolean>>,
    val extra: Map<String, String>?,
    val log: MutableList<String>
)

fun show(s: Scene) {
    for ((k, v) in s.names) println("$k=$v")
    for ((k, v) in s.points) println("${k + 1} $v")
    for ((k, v) in s.groups) println("$k ${v.size}")
    for ((k, v) in s.nested) println("$k ${v["on"]} ${v["off"]}")
    val e = s.extra
    if (e == null) println("no extra") else println(e["quote\""])
    println(s.log.size)
}

fun main() {
    val scene = Scene(
        mapOf("zebra" to 1, "ant" to 2), mapOf(5 to Point(1, 2), 3 to Point(3, 4)), mapOf("a" to listOf(1L, 2L), "none" to listOf<Long>()),
        mapOf(10L to mapOf("on" to true, "off" to false)), mapOf("quote\"" to "line\n"), mutableListOf("first"))
    val text = Json.encodeToString(Scene.serializer(), scene)
    println(text)
    val back = Json.decodeFromString<Scene>(text)
    show(back)
    println(Json.encodeToString(Scene.serializer(), back) == text)

    show(Json.decodeFromString(Scene.serializer(), """{"names": {"a": 1, "b": 2, "a": 3}, "points": {}, "groups": {}, "nested": {"-7": {"on": true, "off": true}}, "extra": null, "log": []}"""))
    try { Json.decodeFromString(Scene.serializer(), """{"names": [], "points": {}, "groups": {}, "nested": {}, "extra": null, "log": []}""") } catch (e: IllegalArgumentException) { println("not an object") }
    try { Json.decodeFromString(Scene.serializer(), """{"names": {}, "points": {"one": {"x": 1, "y": 2}}, "groups": {}, "nested": {}, "extra": null, "log": []}""") } catch (e: IllegalArgumentException) { println("not a number") }
}
