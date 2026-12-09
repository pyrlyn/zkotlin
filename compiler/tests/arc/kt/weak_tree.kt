// A tree whose children point back to their parent weakly: no strong cycle, so dropping the root frees everything.
class TreeNode(val id: Int, parent: TreeNode?) {
    val parent: WeakReference<TreeNode>? = if (parent == null) null else WeakReference(parent)
    val children = ArrayList<TreeNode>()
    fun depth(): Int {
        var d = 0
        var p = parent?.get()
        while (p != null) { d++; p = p.parent?.get() }
        return d
    }
}

fun grow(node: TreeNode, levels: Int, counter: IntArray) {
    if (levels == 0) return
    for (i in 0 until 3) {
        counter[0] = counter[0] + 1
        val c = TreeNode(counter[0], node)
        node.children.add(c)
        grow(c, levels - 1, counter)
    }
}

fun deepest(node: TreeNode): TreeNode {
    var cur = node
    while (cur.children.size > 0) cur = cur.children[cur.children.size - 1]
    return cur
}

fun main() {
    val counter = IntArray(1)
    val root = TreeNode(0, null)
    grow(root, 6, counter)
    println("nodes: " + (counter[0] + 1))
    val leaf = deepest(root)
    println("leaf " + leaf.id + " depth " + leaf.depth())
    // A subtree kept past the root: its parent link dies with the root.
    val sub = root.children[1]
    println("sub " + sub.id + " parent " + (sub.parent?.get()?.id ?: -1))
    println("root children: " + root.children.size)
}

fun orphan(): TreeNode {
    val counter = IntArray(1)
    val root = TreeNode(0, null)
    grow(root, 2, counter)
    return root.children[0]
}
