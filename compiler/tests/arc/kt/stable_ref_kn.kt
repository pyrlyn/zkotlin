// StableRef in the spelling of Kotlin/Native: StableRef.create, asCPointer, asStableRef<T>, get, dispose.
class Session(val id: Int) {
    fun hello(): String = "session " + id
}

class Registry {
    val slots = ArrayList<CPointer>()
    fun add(s: Session) { slots.add(StableRef.create(s).asCPointer()) }
    fun greet(i: Int): String = slots[i].asStableRef<Session>().get().hello()
    fun clear() {
        for (p in slots) p.asStableRef<Session>().dispose()
        slots.clear()
    }
}

fun main() {
    val ref = StableRef.create(Session(7))
    val p: CPointer = ref.asCPointer()
    val back = p.asStableRef<Session>()
    println(back.get().hello())
    println(back.get().id + ref.get().id)
    back.dispose()

    val weak = WeakReference(Session(1))
    println("unowned: " + (weak.get() == null))

    val s = Session(2)
    val w = WeakReference(s)
    val reg = Registry()
    reg.add(s)
    reg.add(Session(3))
    println(reg.greet(0) + ", " + reg.greet(1))
    println("held by the registry: " + (w.get() != null))
    reg.clear()
    println("after clear: " + (w.get() == null))
}
