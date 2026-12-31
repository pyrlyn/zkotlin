class Payload
value class Key(val item: Payload)

fun main() {
    val entries = mutableMapOf<Key?, String>()
    val empty: Key? = null
    val key = Key(Payload())
    entries[empty] = "first"
    entries[key] = "second"
    println(entries.put(empty, "third"))
    println(entries[empty])
    println(entries.remove(empty))
    println(entries.containsKey(empty))
    println(entries[key])
}
