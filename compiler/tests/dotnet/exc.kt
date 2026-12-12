fun tag(s: String?): String = if (s == null) "null" else s
fun detail(n: Int): String = "n=" + n

fun inner(n: Int): Int {
    if (n < 0) throw IllegalArgumentException("negative")
    if (n == 0) throw ArithmeticException("zero")
    return n
}

fun outer(n: Int): Int = inner(n) + 1

fun catchIt(n: Int): String {
    try {
        outer(n)
        return "ok"
    } catch (e: IllegalArgumentException) {
        return "arg " + tag(e.message)
    } catch (e: ArithmeticException) {
        return "arith " + tag(e.message)
    }
}

fun hierarchy(): String {
    try {
        throw NumberFormatException("fmt")
    } catch (e: Error) {
        return "error"
    } catch (e: IllegalArgumentException) {
        return "ia " + tag(e.message)
    }
}

fun causeText(): String {
    val child = IllegalArgumentException(detail(1))
    try {
        throw Throwable(detail(2), child)
    } catch (e: Throwable) {
        val c = e.cause
        if (c == null) return "no-cause"
        return tag(e.message) + " " + tag(c.message)
    }
}

fun rethrow(): String {
    try {
        try {
            throw Exception("x")
        } catch (e: Exception) {
            throw e
        } finally {
            print("F")
        }
    } catch (e: Exception) {
        return "C" + tag(e.message)
    }
}

fun finallyReturn(): Int {
    try {
        return 1
    } finally {
        return 2
    }
}

fun finallyBreak(): Int {
    var n = 0
    while (n < 5) {
        try {
            n = n + 1
            if (n == 2) continue
            if (n == 4) break
        } finally {
            print(n)
        }
    }
    return n
}

fun overrideSeen(): String {
    var s = "a"
    try {
        try {
            throw IllegalArgumentException("hidden")
        } finally {
            s = "b"
            return s
        }
    } catch (e: Exception) {
        return "caught"
    }
}

fun finallyThrows(): String {
    try {
        try {
            throw IllegalArgumentException("first")
        } finally {
            throw RuntimeException("second")
        }
    } catch (e: RuntimeException) {
        return tag(e.message)
    }
}

fun div(n: Int): String {
    try {
        val d = n - 1
        return "" + (10 / d)
    } catch (e: ArithmeticException) {
        return "div"
    }
}

fun nil(): String {
    try {
        val s: String? = null
        return "" + s!!.length
    } catch (e: NullPointerException) {
        return "npe"
    }
}

fun at(a: IntArray, i: Int): Int = a[i]

fun bounds(): String {
    try {
        return "" + at(IntArray(1), 2)
    } catch (e: IndexOutOfBoundsException) {
        return "oob"
    }
}

fun len(): Int = 0 - 1

fun neg(): String {
    try {
        val a = IntArray(len())
        return "" + a.size
    } catch (e: IllegalArgumentException) {
        return "neg"
    }
}

fun nestedFinally(): String {
    try {
        try {
            throw RuntimeException("r")
        } finally {
            print("[1]")
        }
    } catch (e: RuntimeException) {
        return "got " + tag(e.message)
    }
}

fun unmatched(): String {
    var s = "start"
    try {
        try {
            throw IllegalArgumentException("a")
        } catch (e: Error) {
            s = "error"
        }
        s = s + "-fell"
    } catch (e: Exception) {
        s = s + "-caught"
    }
    return s
}

fun emptyMessage(): String {
    try {
        throw UnsupportedOperationException()
    } catch (e: Exception) {
        return tag(e.message)
    }
}

fun matched(): String {
    val e = IllegalStateException("m")
    return tag(e.message)
}

fun isExact(): String {
    try {
        throw NumberFormatException("fmt")
    } catch (e: Exception) {
        if (e is NumberFormatException) return "nf"
        return "other"
    }
}

fun isParent(): String {
    try {
        throw NumberFormatException("fmt")
    } catch (e: Exception) {
        if (e is Error) return "err"
        if (e is IllegalArgumentException) return "ia"
        return "no"
    }
}

fun owned(): String {
    try {
        throw IllegalStateException(detail(7))
    } catch (e: IllegalStateException) {
        return tag(e.message)
    }
}

fun main() {
    println(catchIt(1))
    println(catchIt(-1))
    println(catchIt(0))
    println(hierarchy())
    println(causeText())
    println(rethrow())
    println(finallyReturn())
    println(finallyBreak())
    println(overrideSeen())
    println(finallyThrows())
    println(div(1))
    println(nil())
    println(bounds())
    println(neg())
    println(nestedFinally())
    println(unmatched())
    println(emptyMessage())
    println(matched())
    println(isExact())
    println(isParent())
    println(owned())
}
