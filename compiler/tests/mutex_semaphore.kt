// Mutex and Semaphore of kotlinx.coroutines.sync: fairness, owners, cancellation of a waiter, permits.
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*

class Account(var balance: Int) {
    private val lock = Mutex()
    suspend fun withdraw(n: Int): Boolean = lock.withLock {
        if (balance < n) return false
        val b = balance
        delay(10)
        balance = b - n
        true
    }
}

suspend fun find(m: Mutex, xs: List<Int>): Int {
    m.withLock { for (x in xs) { yield(); if (x > 1) return x } }
    return -1
}

fun counter() = runBlocking {
    val m = Mutex()
    var n = 0
    val jobs = List(5) { launch { repeat(10) { m.withLock { val c = n; yield(); n = c + 1 } } } }
    jobs.joinAll()
    println("n=$n locked=${m.isLocked}")
}

fun order() = runBlocking {
    val m = Mutex(locked = true)
    for (i in 1..3) launch { m.lock(); println("got $i"); yield(); m.unlock() }
    delay(5)
    println("try ${m.tryLock()}")
    m.unlock()
    // The lock went to the first waiter, so it cannot be taken in between.
    println("try ${m.tryLock()}")
}

fun owners() = runBlocking {
    val m = Mutex()
    m.lock("a")
    println("${m.holdsLock("a")} ${m.holdsLock("b")}")
    try { m.unlock("b") } catch (e: IllegalStateException) { println("wrong owner") }
    try { m.lock("a") } catch (e: IllegalStateException) { println("already locked") }
    m.unlock("a")
    try { m.unlock() } catch (e: IllegalStateException) { println(e.message) }
    println(m.withLock("c") { m.holdsLock("c") })
}

fun failures() = runBlocking {
    val m = Mutex()
    try { m.withLock { error("boom") } } catch (e: IllegalStateException) { println("${e.message} ${m.isLocked}") }
    m.lock()
    println(withTimeoutOrNull(20) { m.lock(); "locked" })
    val j = launch { try { m.lock() } finally { println("cancelled") } }
    val k = launch { m.withLock { println("second") } }
    delay(1)
    j.cancel()
    j.join()
    m.unlock()
    k.join()
    println(m.isLocked)
}

fun permits() = runBlocking {
    val s = Semaphore(2)
    var running = 0
    var most = 0
    val rs = List(6) { i -> async { s.withPermit { running++; if (running > most) most = running; delay(10); running--; i * i } } }
    println(rs.awaitAll())
    println("most=$most free=${s.availablePermits}")
    println("${s.tryAcquire()} ${s.tryAcquire()} ${s.tryAcquire()} ${s.availablePermits}")
    s.release()
    s.release()
    try { s.release() } catch (e: IllegalStateException) { println(e.message) }
    val t = Semaphore(3, 2)
    println(t.availablePermits)
    t.acquire()
    println(withTimeoutOrNull(5) { t.acquire(); 1 })
    t.release()
    println(t.availablePermits)
    try { Semaphore(0) } catch (e: IllegalArgumentException) { println(e.message) }
}

fun main() {
    counter()
    order()
    owners()
    failures()
    permits()
    runBlocking {
        val a = Account(100)
        val rs = List(3) { async { a.withdraw(40) } }.awaitAll()
        println("$rs ${a.balance}")
        println(find(Mutex(), listOf(0, 1, 2, 3)))
    }
}
