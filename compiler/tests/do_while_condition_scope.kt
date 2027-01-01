// The condition of a `do` loop sees the variables that the body declares.
class Node(val name: String, var next: Node?)

class Counter {
    var n = 100
    fun rounds(): Int {
        var r = 0
        do { val n = r + 1; r = n } while (n < 3)
        return r + n
    }
}

open class Shape(val kind: String)
class Circle(val r: Int) : Shape("circle")

fun length(s: String) = s.length
fun next(i: Int): String? = if (i < 4) "line $i" else null

/** The body hides a name of the function. */
fun shadow(): String {
    val n = 10
    var rounds = 0
    do { val n = rounds + 1; rounds = n } while (n < 3)
    return "$n $rounds"
}

/** References that only the condition still needs, and ones that it does not need. */
fun references(): String {
    val out = StringBuilder()
    var i = 0
    do {
        val unused = "unused " + i
        val line = next(i++)
        if (line != null) out.append(line).append(';')
    } while (line != null)
    var node: Node? = Node("a", Node("b", Node("c", null)))
    do {
        val at = node!!
        out.append(at.name)
        node = at.next
    } while (at.next != null)
    return out.toString()
}

/** `continue` goes on with the condition; what it leaves behind is released on both ways. */
fun continued(): String {
    val out = StringBuilder()
    var i = 0
    do {
        val text = "t" + i++
        val other = "o" + i
        if (i % 2 == 0) continue
        val late = "late " + other
        for (k in 0..2) { val inner = "k$k"; if (k == 1) continue; out.append(inner) }
        if (i == 5) { val deep = text + late; out.append(deep); continue }
        out.append(late).append(' ')
    } while (length(text) < 3 && text != "t6")
    return out.toString()
}

fun finallyContinue(): Int {
    var i = 0; var cleaned = 0
    do {
        val s = "x".repeat(++i)
        try { if (i < 3) continue } finally { cleaned += 10 }
        cleaned++
    } while (s.length < 4)
    return cleaned
}

fun jumpInCondition(): String {
    var i = 0
    do { val s = "s" + i++ } while (if (s == "s4") break else i < 10)
    var tries = 0
    outer@ do {
        val s = "v" + tries
        do { val s = "inner" + tries; if (tries++ < 2) continue@outer } while (s == "inner3")
    } while (s != "v3" && tries < 9)
    return "$i $tries"
}

/** A narrowed value stays narrowed in the condition. */
fun narrowed(shapes: List<Shape>): Int {
    var i = 0; var sum = 0
    do {
        val s = shapes[i++]
        if (s !is Circle) return sum
        sum += s.r
        if (s.r == 2) continue
        sum += 100
    } while (s.r < 3)
    return -sum
}

fun lambdas(): String {
    val seen = ArrayList<() -> Int>()
    var total = 0
    do {
        var step = total + 1
        seen.add { step * 10 }
        listOf(1, 2).forEach { step += it }
        total = step
    } while (listOf(step).any { it < 12 })
    return seen.map { it() }.joinToString(",") + " " + total
}

fun fails(s: String): Boolean = if (s == "f2") throw IllegalStateException("stop at $s") else true

fun thrown(): String {
    var i = 0
    try { do { val s = "f" + i++; val t = s + "!" } while (fails(s)) } catch (e: IllegalStateException) { return e.message + " " + i }
    return "none"
}

fun returns(k: Int): Int { do { if (k > 0) return k; val m = k - 1; return m } while (m < 0) }

/** Local functions, classes and delegated variables of the body. */
fun localDeclarations(): Int {
    var i = 0
    do {
        if (i++ > 5) return -1
        fun plus(x: Int) = x + i
        val later by lazy { plus(1) }
        val (a, b) = 1 to i
    } while (plus(2) < 6 && later < 9 && a < b + 1)
    do { class Box(val v: Int); val box = Box(i++) } while (box.v < 8)
    return i
}

fun main() {
    println(shadow())
    println(Counter().rounds())
    println(references())
    println(continued())
    println(finallyContinue())
    println(jumpInCondition())
    println(narrowed(listOf(Circle(1), Circle(2), Circle(5))))
    println(narrowed(listOf(Circle(1), Shape("line"))))
    println(lambdas())
    println(thrown())
    println("${returns(4)} ${returns(0)}")
    println(localDeclarations())
    var q = 0
    do q += 2 while (q < 3)
    println(q)
}
