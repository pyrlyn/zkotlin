// A branch without a type of its own (`emptyList()`) takes that of a branch that needs its smart cast to be typed.
sealed class Node {
    class Leaf(val name: String) : Node()
    class Pair(val left: Node, val right: Node) : Node()
    class Many(val children: List<Node>, val attributes: Map<String, Int>) : Node()
}

tailrec fun depth(level: List<Node>, n: Int = 0): Int =
    if (level.isEmpty()) n
    else depth(level.flatMap { when (it) { is Node.Pair -> listOf(it.left, it.right); is Node.Many -> it.children; else -> emptyList() } }, n + 1)

fun names(n: Node): List<String> = when (n) {
    is Node.Leaf -> listOf(n.name)
    is Node.Pair -> names(n.left) + names(n.right)
    is Node.Many -> n.children.flatMap(::names)
}

fun Node.sizes() = if (this is Node.Many) attributes else emptyMap()

fun main() {
    val tree = Node.Pair(Node.Leaf("a"), Node.Many(listOf(Node.Leaf("b"), Node.Pair(Node.Leaf("c"), Node.Leaf("d"))), mapOf("w" to 3)))
    println(depth(listOf(tree)))
    println(names(tree))
    val right: Node = tree.right
    val children = when (right) { is Node.Many -> right.children; else -> emptyList() }
    println(children.size)
    val both = listOf(tree, right).flatMap { n -> if (n is Node.Many) n.children else emptyList() }
    println(both.map { it is Node.Leaf })
    val x: Any = right
    val first = when { x is Node.Many -> x.children.take(1); x is Node.Leaf -> emptyList(); else -> listOf(tree) }
    println(names(first[0]))
    println("${tree.sizes()} ${right.sizes()}")
}
