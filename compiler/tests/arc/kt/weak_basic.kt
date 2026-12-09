// WeakReference: get while the object is alive, null once its last strong reference is gone.
class Node(val name: String)
interface Named { fun label(): String }
class Tag(val text: String) : Named { override fun label(): String = "tag:" + text }

fun makeWeak(): WeakReference<Node> {
    val n = Node("temp")
    val w = WeakReference(n)
    println("inside: " + (w.get()?.name ?: "<gone>"))
    println("still used: " + n.name)
    return w
}

fun main() {
    val w = makeWeak()
    println("after return: " + (w.get()?.name ?: "<gone>"))

    val keep = Node("kept")
    val a = WeakReference(keep)
    val b = WeakReference(keep)
    println("a: " + (a.value?.name ?: "<gone>"))
    println("b: " + (b.get()?.name ?: "<gone>"))
    a.clear()
    println("a cleared: " + (a.get() == null))
    println("b after a.clear: " + (b.get()?.name ?: "<gone>"))

    val strong = b.get()
    println("upgraded: " + (strong?.name ?: "<gone>"))

    val t: Named = Tag("x")
    val wt = WeakReference(t)
    println("interface: " + (wt.get()?.label() ?: "<gone>"))

    val weaks = ArrayList<WeakReference<Node>>()
    val owners = ArrayList<Node>()
    for (i in 0 until 5) { val n = Node("n$i"); owners.add(n); weaks.add(WeakReference(n)) }
    owners.removeAt(1)
    owners.removeAt(2)
    val sb = StringBuilder()
    for (x in weaks) sb.append(x.get()?.name ?: "-").append(' ')
    println(sb.toString())
    println("owners: " + owners.size + " keep: " + keep.name + " t: " + t.label())
}
