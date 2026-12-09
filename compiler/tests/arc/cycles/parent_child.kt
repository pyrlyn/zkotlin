// A strong back reference: parent and children keep each other alive, and ARC never frees them.
class Parent(val name: String) {
    val children = ArrayList<Child>()
}

class Child(val parent: Parent, val id: Int)

fun build(n: Int): Int {
    val p = Parent("p")
    for (i in 0 until n) p.children.add(Child(p, i))
    return p.children.size
}

fun main() {
    println(build(3))
}
