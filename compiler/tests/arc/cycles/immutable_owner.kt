// A subclass stores itself in an inherited val during construction.
open class Origin {
    val owner: Child = if (this is Child) this else Child()
}

class Child : Origin()

fun main() {
    val root = Origin()
    println(root.owner === root.owner.owner)
}
