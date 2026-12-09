// An object shared with C threads through handles: counts stay exact, and destruction stays on this thread.
external fun th_start(handle: CPointer, rounds: Int): Unit
external fun th_join(): Int
external fun th_misses(): Int
external fun th_release_elsewhere(): Unit
external fun th_alive(): Int
external fun th_alive_elsewhere(): Int
external fun th_forget(): Unit
external fun th_deferred(): Long
external fun th_live_records(): Long

class Shared(val id: Int) {
    val data = ArrayList<String>()
}

// The object is used by this thread while eight others retain, release and upgrade handles to it.
fun storm(id: Int, rounds: Int, report: Boolean): Int {
    val s = Shared(id)
    val ref = stableRefOf(s)
    th_start(ref.asCPointer(), rounds)
    ref.dispose()
    var local = 0
    for (i in 0 until rounds) {
        s.data.add("x")
        val again = stableRefOf(s)
        local += again.get().data.size - i
        again.dispose()
    }
    val upgrades = th_join()
    if (report) println("storm $id: upgrades " + upgrades + " misses " + th_misses() + " local " + local + " size " + s.data.size)
    return upgrades
}

fun main() {
    storm(1, 20000, true)
    // This thread no longer names the object; the C registry's handle is the last reference.
    println("held by c: " + th_alive() + " from another thread: " + th_alive_elsewhere())
    val before = th_deferred()
    th_release_elsewhere()
    println("released on another thread: deferred " + (th_deferred() - before) + " alive " + th_alive_elsewhere())
    arcDrain()
    println("after drain: alive " + th_alive() + " records " + th_live_records())
    th_forget()
    println("records " + th_live_records())
    var total = 0
    for (k in 0 until 20) {
        total += storm(100 + k, 500, false)
        th_release_elsewhere()
        th_forget()
    }
    arcDrain()
    println("total " + total + " records " + th_live_records())
}
