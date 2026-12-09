// The warning is about what a class can do, not what the program does: this list never forms a cycle.
class Cell(val value: Int) {
    var next: Cell? = null
}

fun main() {
    val head = Cell(0)
    var cur = head
    for (i in 1 until 100) {
        val c = Cell(i)
        cur.next = c
        cur = c
    }
    var sum = 0
    var p: Cell? = head
    while (p != null) { sum += p.value; p = p.next }
    println(sum)
}
