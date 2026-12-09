// Observers held weakly: a subject does not keep its listeners alive, and dead ones are pruned.
interface Listener {
    fun on(event: String)
}

class Logger(val tag: String, val log: StringBuilder) : Listener {
    override fun on(event: String) { log.append(tag).append(':').append(event).append(' ') }
}

class Counter : Listener {
    var seen = 0
    override fun on(event: String) { seen++ }
}

class Subject {
    val listeners = ArrayList<WeakReference<Listener>>()

    fun subscribe(l: Listener) { listeners.add(WeakReference(l)) }

    fun emit(event: String): Int {
        var delivered = 0
        val live = ArrayList<WeakReference<Listener>>()
        for (w in listeners) {
            val l = w.get()
            if (l != null) { l.on(event); delivered++; live.add(w) }
        }
        listeners.clear()
        for (w in live) listeners.add(w)
        return delivered
    }
}

fun attachTemporary(s: Subject, log: StringBuilder) {
    val t = Logger("tmp", log)
    s.subscribe(t)
    // `t` is named after the emit: a local is released at its last use, not at the closing brace.
    println("inside: " + s.emit("a") + " " + t.tag)
}

fun main() {
    val log = StringBuilder()
    val s = Subject()
    val keep = Logger("keep", log)
    val count = Counter()
    s.subscribe(keep)
    s.subscribe(count)
    attachTemporary(s, log)
    println("after: " + s.emit("b") + " listeners " + s.listeners.size)
    for (i in 0 until 1000) {
        s.subscribe(Logger("x$i", log))
        s.subscribe(count)
    }
    println("storm: " + s.emit("c") + " listeners " + s.listeners.size)
    println(log.toString())
    println("seen " + count.seen + " " + keep.tag)
}
