data class Point(val x: Int, val y: Int)
class Node(val name: String)
enum class Color { RED, GREEN }
fun main() {
    val m = HashMap<Point, String>()
    m[Point(1, 2)] = "a"
    m[Point(3, 4)] = "b"
    m[Point(1, 2)] = "c"
    println(m.size)
    println(m[Point(1, 2)])
    println(m.containsKey(Point(3, 4)))
    println(m.containsKey(Point(9, 9)))
    for ((k, v) in m) println("${k.x},${k.y} -> $v")
    m.remove(Point(3, 4))
    println(m.keys.map { it.x })
    val n1 = Node("n1"); val n2 = Node("n1")
    val ids = mutableMapOf<Node, Int>()
    ids[n1] = 1; ids[n2] = 2; ids[n1] = 3
    println(ids.size.toString() + " " + ids[n1] + " " + ids[n2])
    val counts = mutableMapOf(Color.RED to 1)
    counts[Color.GREEN] = (counts[Color.GREEN] ?: 0) + 5
    counts[Color.RED] = counts[Color.RED]!! + 1
    for ((c, n) in counts) println("$c $n")
    val byPoint = mapOf(Point(0, 0) to "origin", Point(1, 1) to "diag")
    println(byPoint[Point(1, 1)])
    m.clear()
    println(m.isEmpty())
}
