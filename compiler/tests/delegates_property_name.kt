// Delegates see the name of their property; properties delegated to maps; the standard delegates.
import kotlin.properties.Delegates
import kotlin.properties.ReadOnlyProperty
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class Logged(var value: String) {
    operator fun getValue(thisRef: Any?, property: KProperty<*>): String = property.name + "=" + value
    operator fun setValue(thisRef: Any?, property: KProperty<*>, value: String) { println("set " + property.name); this.value = value }
}
class Provider(val prefix: String) {
    operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): Logged { println("provide ${property.name}"); return Logged(prefix) }
}
class Upper : ReadOnlyProperty<Any?, String> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): String = property.name.uppercase()
}
class Box<T>(private var v: T) : ReadWriteProperty<Any?, T> {
    override fun getValue(thisRef: Any?, property: KProperty<*>): T = v
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) { println(property.name + ": " + v + " -> " + value); v = value }
}
class Config(val map: Map<String, Any?>) {
    val host: String by map
    val port: Int by map
    val debug: Boolean by map
    val missing: String by map
}
class Counters(m: MutableMap<String, Int>) { var hits by m; var total: Int by m }
class User {
    var name: String by Delegates.observable("none") { prop, old, new -> println("${prop.name}: $old -> $new") }
    var age: Int by Delegates.vetoable(1) { _, _, new -> new > 0 }
    var id: Int by Delegates.notNull<Int>()
    val shout by Upper()
    var box: Int by Box(5)
}
class Holder { var a: String by Logged("1"); val b by Provider("p") }
val top: String by Logged("t")
val settings = mapOf("lang" to "kt")
val lang by settings

fun main() {
    val h = Holder(); println(h.a); h.a = "2"; println(h.a); println(h.b); println(top); println(lang)
    val loc by Logged("l"); println(loc)
    val c = Config(mapOf<String, Any?>("host" to "localhost", "port" to 80, "debug" to true))
    println(c.host + ":" + (c.port + 1) + " " + c.debug)
    try { println(c.missing) } catch (e: NoSuchElementException) { println(e.message) }
    val m = mutableMapOf("hits" to 1, "total" to 10)
    val k = Counters(m); k.hits += 1; k.total = 20; println(m); println(k.hits + k.total)
    val port: Int by mapOf<String, Any>("port" to 8080); println(port + 1)
    println(m.getValue("hits"))
    val u = User(); u.name = "Ann"; u.name = "Bob"; println(u.name)
    u.age = 5; u.age = -1; println(u.age)
    try { println(u.id) } catch (e: IllegalStateException) { println(e.message) }
    u.id = 7; println(u.id); println(u.shout); u.box = 6; println(u.box)
}
