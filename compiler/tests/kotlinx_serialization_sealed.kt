// @Serializable sealed hierarchies: the subclass is chosen by the "type" key, which holds its serial name.
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.*

@Serializable
sealed interface Shape

@Serializable
@SerialName("circle")
data class Circle(val radius: Int) : Shape

@Serializable
data class Rect(val w: Int, val h: Int = 2, val label: String? = null) : Shape

@Serializable
@SerialName("empty")
data object Empty : Shape

@Serializable
sealed class Event {
    @Serializable
    @SerialName("click")
    data class Click(val x: Int, val on: Shape) : Event()

    @Serializable
    data class Key(val code: Long) : Event()
}

@Serializable
data class Doc(val title: String, val shapes: List<Shape>, val main: Shape?, val named: Map<String, Shape>)

fun area(s: Shape): Int = when (s) {
    is Circle -> 3 * s.radius * s.radius
    is Rect -> s.w * s.h
    Empty -> 0
}

fun main() {
    val doc = Doc("d", listOf<Shape>(Circle(2), Rect(3), Empty), Rect(1, 5, "r"), mapOf<String, Shape>("c" to Circle(1)))
    val text = Json.encodeToString(Doc.serializer(), doc)
    println(text)
    val back = Json.decodeFromString<Doc>(text)
    println(back.title + " " + back.shapes.map { area(it) } + " " + back.main + " " + (back.shapes[2] == Empty))
    println(Json.encodeToString(Doc.serializer(), back) == text)

    // The static type decides: a sealed base writes "type", the class itself does not.
    val c = Circle(7)
    println(Json.encodeToString(Shape.serializer(), c))
    println(Json.encodeToString(Circle.serializer(), c))

    val e: Event = Event.Click(4, Rect(6, 7))
    val et = Json.encodeToString(Event.serializer(), e)
    println(et)
    println(Json.decodeFromString<Event>(et) == e)
    println(Json.encodeToString(Event.serializer(), Event.Key(9L)))

    // "type" may be anywhere in the object.
    println(Json.decodeFromString(Shape.serializer(), """{"radius": 5, "type": "circle"}"""))
    try { println(Json.decodeFromString(Shape.serializer(), """{"type": "star"}""")) } catch (x: IllegalArgumentException) { println("unknown type") }
    try { println(Json.decodeFromString(Shape.serializer(), """{"radius": 5}""")) } catch (x: IllegalArgumentException) { println("no type") }
}
