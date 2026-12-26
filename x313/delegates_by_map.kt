import kotlin.reflect.KProperty

class User(val map: Map<String, Any?>) {
    val name: String by map
    val age: Int by map
}
class MutableUser(val map: MutableMap<String, Any?>) {
    var name: String by map
    var age: Int by map
}
class Logged(val initial: Int) {
    var v = initial
    operator fun getValue(thisRef: Any?, property: KProperty<*>): Int { println("get " + property.name); return v }
    operator fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) { println("set " + property.name + " = " + value); v = value }
}
class Holder {
    var count: Int by Logged(1)
    val lazyOne: String by lazy { "computed" }
}
fun main() {
    val u = User(mapOf("name" to "Ann", "age" to 31))
    println(u.name + " " + u.age)
    val m = HashMap<String, Any?>()
    m["name"] = "Bob"; m["age"] = 7
    val mu = MutableUser(m)
    mu.age = mu.age + 1
    mu.name = "Robert"
    println(m["name"].toString() + " " + m["age"])
    val h = Holder()
    h.count = h.count + 41
    println(h.count)
    println(h.lazyOne)
    try { println(User(mapOf("name" to "x")).age) } catch (e: NoSuchElementException) { println(e.message) }
}
