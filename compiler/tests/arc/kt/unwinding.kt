// Releases on every control-flow path: exceptions, finally, break/continue, closures.
class Res(val name: String) {
    var uses = 0
}

fun state(w: WeakReference<Res>): String = if (w.get() != null) "alive" else "freed"

fun use(r: Res, fail: Boolean): Int {
    r.uses++
    if (fail) throw IllegalStateException("boom " + r.name)
    return r.uses
}

fun thrown(): WeakReference<Res> {
    var w = WeakReference(Res("none"))
    try {
        val r = Res("a")
        w = WeakReference(r)
        use(r, true)
        println("unreachable " + r.name)
    } catch (e: IllegalStateException) {
        println("caught " + e.message + ", " + state(w))
    } finally {
        println("finally " + state(w))
    }
    return w
}

fun nested(depth: Int, r: Res): Int {
    val local = Res("level$depth")
    try {
        if (depth == 0) return use(r, true)
        return nested(depth - 1, r) + local.uses
    } finally {
        r.uses += 10
    }
}

fun rethrow(): String {
    val r = Res("deep")
    val w = WeakReference(r)
    try {
        nested(5, r)
    } catch (e: IllegalStateException) {
        return "rethrow: " + e.message + " uses=" + r.uses + " " + state(w)
    }
    return "no exception"
}

fun loops(): Int {
    var kept = 0
    var i = 0
    while (true) {
        i++
        val r = Res("loop$i")
        val w = WeakReference(r)
        if (i % 3 == 0) continue
        if (i > 20) break
        try {
            use(r, i % 5 == 0)
        } catch (e: IllegalStateException) {
            continue
        } finally {
            if (w.get() != null) kept += r.uses
        }
    }
    return kept
}

fun counter(r: Res): () -> Int = { r.uses++; r.uses }

fun closures() {
    val r = Res("captured")
    val w = WeakReference(r)
    val inc = counter(r)
    println("closure: " + inc() + " " + inc() + " " + state(w))
    val fs = ArrayList<() -> Int>()
    for (k in 0 until 3) fs.add(counter(Res("c$k")))
    var sum = 0
    for (f in fs) sum += f() + f()
    println("closure list: " + sum)
    println("closure dropped: " + state(w))
}

fun weakSelf(): String {
    val owner = Res("owner")
    val w = WeakReference(owner)
    val describe = { val o = w.get(); if (o != null) o.name else "gone" }
    val first = describe() + " " + owner.uses
    return first + " then " + describe()
}

fun main() {
    println("after try: " + state(thrown()))
    println(rethrow())
    println("loops kept: " + loops())
    closures()
    println("weak self: " + weakSelf())
    var ok = 0
    for (i in 0 until 5000) {
        try {
            use(Res("r$i"), i % 2 == 0)
            ok++
        } catch (e: IllegalStateException) {
        }
    }
    println("repeated: " + ok)
}
