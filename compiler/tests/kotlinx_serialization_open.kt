// Abstract classes and interfaces whose subclasses a `SerializersModule` names.
import kotlinx.serialization.*
import kotlinx.serialization.json.*
import kotlinx.serialization.modules.*

@Serializable abstract class Animal { abstract val name: String; var age = 1; fun hello() = "$name/$age" }
@Serializable @SerialName("dog") class Dog(override val name: String, val good: Boolean = true) : Animal()
@Serializable class Cat(override val name: String) : Animal() { var lives = 9 }
@Serializable class Fish(override val name: String) : Animal()


interface Shape { fun area(): Double }
@Serializable data class Square(val a: Double) : Shape { override fun area() = a * a }
@Serializable @SerialName("rect") data class Rect(val w: Double, val h: Double = 2.0) : Shape { override fun area() = w * h }
@Serializable data object Unit1 : Shape { override fun area() = 1.0 }
@Serializable data class Drawing(val title: String, val main: Shape, val shapes: List<Shape> = emptyList(), val pet: Animal? = null)

interface Repo { val name: String }
class Outer { @Serializable class In(override val name: String) : Repo; @Serializable enum class Mode { ON, OFF } }
@Serializable class Holder(val repo: Repo, val repos: Map<String, Repo>, var mode: Outer.Mode = Outer.Mode.ON) { var last: Repo? = null }
val mod = SerializersModule { polymorphic(Repo::class, Outer.In::class, Outer.In.serializer()) }
val js = Json { serializersModule = mod; prettyPrint = false }
val derived = Json(js) { encodeDefaults = true }

fun main() {
    println(Json.encodeToString(Dog("rex").also { it.age = 4 }))
    val module = SerializersModule {
        polymorphic(Animal::class) { subclass(Dog::class); subclass(Cat.serializer()) }
        polymorphic(Shape::class) {
            subclass(Square::class)
            subclass(Rect::class, Rect.serializer())
            subclass(Unit1::class)
        }
    }
    val json = Json { serializersModule = module }
    val t = json.encodeToString<Animal>(Dog("rex")); println(t); println(json.decodeFromString<Animal>(t).hello())
    val cat = Cat("tom"); cat.lives = 3; cat.age = 2
    val l = json.encodeToString(listOf(Dog("a", false), cat)); println(l); println(json.decodeFromString<List<Animal>>(l).map { it.hello() })
    val dr = Drawing("t", Rect(1.0), listOf(Square(2.0), Unit1), Dog("p"))
    val ds = json.encodeToString(dr); println(ds); println(json.decodeFromString<Drawing>(ds).shapes)
    println(json.decodeFromString<Drawing>("""{"title":"q","main":{"a":3.0,"type":"Square"}}""").main.area())
    fun fails(f: () -> Any?) { try { println(f()) } catch (e: SerializationException) { println(e.message!!.substringAfter("offset 0: ").substringBefore("\nJSON input")) } }
    fails { json.encodeToString<Animal>(Fish("f")) }
    fails { Json.encodeToString<Animal>(Dog("f")) }
    fails { json.decodeFromString<Animal>("""{"type":"Fish","name":"f"}""") }
    fails { json.decodeFromString<Animal>("""{"name":"f"}""") }
    val more = SerializersModule { polymorphic(Animal::class) { subclass(Fish::class) } }
    val both = Json { serializersModule = module + more; classDiscriminator = "#" }
    println(both.encodeToString<Animal>(Fish("f")) + both.encodeToString<Animal>(Cat("c")))
    val inc = Json { serializersModule = SerializersModule { include(more) } }
    println(inc.encodeToString<Animal>(Fish("g")))

    val h = Holder(Outer.In("a"), mapOf("k" to Outer.In("b"))); h.last = Outer.In("c")
    val hs = js.encodeToString(h); println(hs); val h2 = js.decodeFromString<Holder>(hs); println(h2.repo.name + h2.repos["k"]!!.name + h2.last!!.name + h2.mode)
    println(derived.encodeToString(Holder(Outer.In("z"), emptyMap())))
    println(js.encodeToString(PolymorphicSerializer(Repo::class), Outer.In("p")))
}
