// Stored C callbacks with user_data: StableRef hands an object to C, C keeps it alive and releases it.
external fun reg_abi(): Int
external fun reg_add(fn: CPointer, user: CPointer): Int
external fun reg_fire(value: Int): Int
external fun reg_remove(slot: Int): Unit
external fun reg_watch(user: CPointer): Unit
external fun reg_watched_alive(): Int
external fun reg_unwatch(): Unit
external fun reg_live_records(): Long

class Handler(val name: String, val scale: Int) {
    var total = 0
    val log = ArrayList<String>()
}

fun onEvent(user: CPointer, value: Int): Int {
    val h = StableRef<Handler>(user).get()
    h.total += value * h.scale
    h.log.add(h.name + "=" + h.total)
    return h.total
}

fun register(name: String, scale: Int, watch: Boolean): Int {
    val ref = stableRefOf(Handler(name, scale))
    val slot = reg_add(staticCFunction(::onEvent), ref.asCPointer())
    if (watch) reg_watch(ref.asCPointer())
    ref.dispose()
    return slot
}

fun main() {
    println("abi ok: " + reg_abi())
    val a = register("a", 1, true)
    val b = register("b", 10, false)
    println("fire: " + reg_fire(1) + " " + reg_fire(2))
    println("watched alive: " + reg_watched_alive() + " records " + reg_live_records())
    reg_remove(a)
    println("after remove: " + reg_watched_alive() + " fire " + reg_fire(3))
    reg_remove(b)
    println("fire on empty: " + reg_fire(4))

    val kept = Handler("kept", 100)
    val ref = stableRefOf(kept)
    val weak = WeakReference(kept)
    val slot = reg_add(staticCFunction(::onEvent), ref.asCPointer())
    ref.dispose()
    println("kotlin dropped, c holds: " + reg_fire(1) + " " + (weak.get() != null))
    val back = weak.get()!!
    reg_remove(slot)
    println("c dropped, kotlin holds: " + back.log.size + " " + back.total)
    println("gone: " + (weak.get() == null))

    var churn = 0
    for (i in 0 until 2000) {
        val s = register("h$i", i, i % 2 == 0)
        churn += reg_fire(1)
        reg_remove(s)
        churn += reg_watched_alive()
    }
    reg_unwatch()
    println("churn " + churn + " records " + reg_live_records())
}
