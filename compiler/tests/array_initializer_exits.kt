// The initializer of an array can leave before the array is complete. What it has made so far is released.
class Item(val id: Int)

fun strings(stop: Int): String {
    val a = Array(5) { i ->
        if (i == stop) return "left at $i"
        "s$i"
    }
    return a.joinToString()
}

fun items(stop: Int): Int {
    val a = Array(4) { i ->
        if (i == stop) return -i
        Item(i * 10)
    }
    return a.sumOf { it.id }
}

fun ints(stop: Int): Int {
    val a = IntArray(5) { i ->
        if (i == stop) return -i
        i * i
    }
    return a.sum()
}

fun nested(stop: Int): Int {
    val rows = Array(3) { r ->
        IntArray(3) { c ->
            if (r * 3 + c == stop) return -stop
            r * 3 + c
        }
    }
    return rows.sumOf { it.sum() }
}

fun number(s: String): Int = s.toIntOrNull() ?: throw IllegalArgumentException("not a number: $s")

fun parse(parts: List<String>): String = try {
    val a = Array(parts.size) { Item(number(parts[it])) }
    val b = LongArray(parts.size) { number(parts[it]).toLong() }
    "${a.sumOf { it.id }} ${b.sum()}"
} catch (e: IllegalArgumentException) {
    e.message ?: ""
}

fun longs(parts: List<String>): Long {
    var total = 0L
    for (p in parts) {
        try {
            total += LongArray(3) { i -> if (i == 2) number(p).toLong() else 1L }.sum()
        } catch (e: IllegalArgumentException) {
            total += 100
        }
    }
    return total
}

fun main() {
    println(strings(3))
    println(strings(9))
    println(items(2))
    println(items(9))
    println(ints(4))
    println(ints(9))
    println(nested(5))
    println(nested(99))
    println(parse(listOf("1", "2", "3")))
    println(parse(listOf("1", "x", "3")))
    println(longs(listOf("5", "y", "7")))
}
