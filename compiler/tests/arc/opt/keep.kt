// Pairs the ARC pass must keep: between the retain and the release, a call drops the only other reference.
// Removing the pair would read a destroyed object (the sanitizer run of this file catches that).
class Item(val id: Int) {
    val name = "item" + id
}

class Box {
    var item: Item? = null
    var items = ArrayList<Item>()
}

fun clear(b: Box) { b.item = null }

fun replaceAll(b: Box) { b.items = ArrayList<Item>() }

fun take(b: Box): String {
    val it = b.item!!
    clear(b)
    return it.name
}

fun takeFromList(b: Box): String {
    val first = b.items[0]
    replaceAll(b)
    return first.name + b.items.size
}

fun swap(b: Box, next: Item): Int {
    val old = b.item
    b.item = next
    return if (old != null) old.id else -1
}

fun main() {
    val b = Box()
    var acc = 0
    for (i in 0 until 1000) {
        b.item = Item(i)
        b.items.add(Item(i + 1))
        acc += take(b).length
        acc += takeFromList(b).length
        acc += swap(b, Item(i))
        acc += swap(b, Item(-i))
    }
    println(acc)
}
