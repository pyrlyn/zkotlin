package zkotlin

/*
 * kotlinx libraries written in Kotlin and merged into a program that uses them (like Prelude.kt):
 *
 * - kotlinx.coroutines subset: `runBlocking`, `coroutineScope`, `launch`, `async`/`await`, `Job` (join, cancel,
 *   isActive/isCompleted), `joinAll`, `awaitAll`, `yield`, `delay`, `Channel` (send/receive/trySend/close/cancel/consumeEach/
 *   iteration, all capacities, `SendChannel`/`ReceiveChannel`, `produce`)
 *   and cold `Flow` (`flow { emit(x) }`, `flowOf`, `asFlow`, `map`, `filter`, `collect`, `toList`). Coroutines are CPS:
 *   suspend functions and suspend lambdas are LLVM coroutines (NativeBackend.genCoroutine) driven by a
 *   single-threaded scheduler: `join`, `await`, `receive`, `send` (full or rendezvous channel), `yield` and
 *   `delay` really suspend the calling coroutine. `delay` uses virtual time (timers ordered by wake-up time).
 *   `runBlocking`, `coroutineScope` and `supervisorScope` return their block's value.
 * - kotlinx.serialization: see Serialization.kt.
 */

val COROUTINES_USE = Regex("""\brunBlocking\b|\bcoroutineScope\b|\bChannel<|\bflow(Of)?\s*[<{(]|\bsuspend\b|\bkotlin\.coroutines\b|\bContinuation\b|\bsupervisorScope\b|\bCoroutineExceptionHandler\b|\bkotlinx\.coroutines\b""")
val SYNC_USE = Regex("""\bkotlinx\.coroutines\.sync\b""")
val CLOSEABLE_USE = Regex("""\bAutoCloseable\b""")
/**
 * kotlinx.coroutines on CPS: every suspend function and suspend lambda is an LLVM coroutine (state machine with a
 * heap frame, NativeBackend.genCoroutine); `kxCoSuspend()` is the primitive suspension point, `kxCoStart` /
 * `kxCoResume` / `kxCoDestroy` drive a job's root coroutine from the single-threaded scheduler.
 */
val KOTLINX_COROUTINES = """
open class CancellationException(message: String) : IllegalStateException(message)
class TimeoutCancellationException(message: String) : CancellationException(message)
class ClosedReceiveChannelException(message: String) : IllegalStateException(message)
enum class CoroutineStart { DEFAULT, LAZY, UNDISPATCHED }
object KxSched {
    // For selectUnbiased: a linear congruential generator with a fixed seed, so runs are repeatable like the clock.
    var seed = 1L
    fun random(bound: Int): Int {
        seed = seed * 6364136223846793005L + 1442695040888963407L
        return ((seed ushr 33) % bound.toLong()).toInt()
    }
    // Ready queue: a ring buffer (capacity a power of two); Job.queued keeps a job in it at most once.
    var ready = ArrayList<Job?>()
    var readyHead = 0
    var readySize = 0
    // Timers: a binary min-heap on (wakeAt, seq), seq keeping equal wake times FIFO. An entry is live while its
    // job's timerSeq still equals the entry's seq; dropped timers are discarded lazily when they surface.
    val heapJob = ArrayList<Job>()
    val heapAt = ArrayList<Long>()
    val heapSeq = ArrayList<Long>()
    var timerCount = 0
    var timerSeq = 0L
    // Started, unfinished jobs (in start order): cancelled and drained when runBlocking cannot make progress.
    // A finished job leaves a null slot (Job.liveIdx); slots are compacted only when a job is added.
    val live = ArrayList<Job?>()
    var liveCount = 0
    var current: Job? = null
    var now = 0L
    fun wake(j: Job) {
        if (j.queued) return
        j.queued = true
        if (readySize == ready.size) {
            val cap = if (ready.size == 0) 16 else ready.size * 2
            val nr = ArrayList<Job?>(cap)
            var i = 0
            while (i < cap) { nr.add(if (i < readySize) ready[(readyHead + i) and (ready.size - 1)] else null); i++ }
            ready = nr
            readyHead = 0
        }
        ready[(readyHead + readySize) and (ready.size - 1)] = j
        readySize++
    }
    fun begin(j: Job, start: CoroutineStart) {
        if (start == CoroutineStart.LAZY) j.lazy = true
        // Runs at once, up to its first suspension.
        else if (start == CoroutineStart.UNDISPATCHED) j.step()
        else wake(j)
    }
    fun popReady(): Job {
        val j = ready[readyHead]!!
        ready[readyHead] = null
        readyHead = (readyHead + 1) and (ready.size - 1)
        readySize--
        j.queued = false
        return j
    }
    fun wakeAll(ws: ArrayList<Job>) {
        for (w in ws) wake(w)
        while (ws.size > 0) ws.removeAt(ws.size - 1)
    }
    private fun heapLess(a: Int, b: Int): Boolean =
        heapAt[a] < heapAt[b] || (heapAt[a] == heapAt[b] && heapSeq[a] < heapSeq[b])
    private fun heapSwap(a: Int, b: Int) {
        val j = heapJob[a]; heapJob[a] = heapJob[b]; heapJob[b] = j
        val t = heapAt[a]; heapAt[a] = heapAt[b]; heapAt[b] = t
        val q = heapSeq[a]; heapSeq[a] = heapSeq[b]; heapSeq[b] = q
    }
    private fun heapPush(j: Job, at: Long, seq: Long) {
        heapJob.add(j); heapAt.add(at); heapSeq.add(seq)
        var i = heapJob.size - 1
        while (i > 0) { val p = (i - 1) / 2; if (!heapLess(i, p)) break; heapSwap(i, p); i = p }
    }
    private fun heapPopMin() {
        val last = heapJob.size - 1
        heapSwap(0, last)
        heapJob.removeAt(last); heapAt.removeAt(last); heapSeq.removeAt(last)
        var i = 0
        val n = heapJob.size
        while (true) {
            val l = 2 * i + 1
            if (l >= n) break
            var m = l
            if (l + 1 < n && heapLess(l + 1, l)) m = l + 1
            if (!heapLess(m, i)) break
            heapSwap(i, m); i = m
        }
    }
    private fun heapClear() {
        while (heapJob.size > 0) { val last = heapJob.size - 1; heapJob.removeAt(last); heapAt.removeAt(last); heapSeq.removeAt(last) }
    }
    fun addTimer(j: Job) {
        if (j.timerSeq >= 0L) timerCount--
        j.timerSeq = timerSeq
        timerSeq++
        timerCount++
        heapPush(j, j.wakeAt, j.timerSeq)
        // Mostly dropped entries: rebuild from the live ones so the heap stays proportional to the pending timers.
        if (heapJob.size > 64 && heapJob.size > 4 * timerCount) {
            val js = ArrayList<Job>(); val ats = ArrayList<Long>(); val sqs = ArrayList<Long>()
            var i = 0
            while (i < heapJob.size) { if (heapJob[i].timerSeq == heapSeq[i]) { js.add(heapJob[i]); ats.add(heapAt[i]); sqs.add(heapSeq[i]) }; i++ }
            heapClear()
            i = 0
            while (i < js.size) { heapPush(js[i], ats[i], sqs[i]); i++ }
        }
    }
    fun dropTimer(j: Job) {
        if (j.timerSeq < 0L) return
        j.timerSeq = -1L
        timerCount--
        if (timerCount == 0) heapClear()
    }
    fun hasTimer(): Boolean = timerCount > 0
    // The earliest pending timer (removed from the heap); the caller checks hasTimer() first.
    fun popTimer(): Job {
        while (true) {
            val j = heapJob[0]
            val seq = heapSeq[0]
            heapPopMin()
            if (j.timerSeq == seq) {
                j.timerSeq = -1L
                timerCount--
                if (timerCount == 0) heapClear()
                return j
            }
        }
    }
    fun addLive(j: Job) {
        if (live.size >= 32 && live.size >= 2 * liveCount) {
            var w = 0
            var i = 0
            while (i < live.size) { val x = live[i]; if (x != null) { live[w] = x; x.liveIdx = w; w++ }; i++ }
            while (live.size > w) live.removeAt(live.size - 1)
        }
        j.liveIdx = live.size
        live.add(j)
        liveCount++
    }
    fun dropLive(j: Job) {
        val i = j.liveIdx
        if (i < 0) return
        live[i] = null
        j.liveIdx = -1
        liveCount--
        if (liveCount == 0) while (live.size > 0) live.removeAt(live.size - 1)
    }
    fun isReady(j: Job): Boolean = j.queued
    // Resumes a suspended job so its suspension point can observe a cancellation; one under NonCancellable goes on waiting.
    fun poke(j: Job) {
        if (current === j || j.isCompleted || !j.cancelling()) return
        dropTimer(j)
        wake(j)
    }
    // Cancels every live job that is not running (start order; jobs cancelled meanwhile only leave null slots).
    fun cancelLive() {
        var i = 0
        while (i < live.size) { val j = live[i]; if (j != null && !j.running) j.cancel(); i++ }
    }
    // A nested runBlocking runs this loop inside a running job; that job is parked until the inner loop returns.
    // On a deadlock every live job is cancelled (so suspended coroutines unwind and free their frames), then it throws.
    fun runUntil(root: Job) {
        val parked = ArrayList<Job>()
        var deadlock = false
        while (!root.isCompleted) {
            if (readySize > 0) { val j = popReady(); if (j.running) parked.add(j) else j.step() }
            else if (hasTimer()) { val j = popTimer(); if (j.wakeAt > now) now = j.wakeAt; if (j.running) parked.add(j) else j.step() }
            else if (!deadlock) {
                deadlock = true
                cancelLive()
                root.cancel()
            }
            else throw IllegalStateException("runBlocking: coroutines cannot be cancelled")
        }
        for (p in parked) wake(p)
        if (deadlock) throw IllegalStateException("runBlocking: deadlock, no coroutine can make progress")
    }
    // After the outermost runBlocking: detached jobs still pending are cancelled and unwound (frames freed).
    fun drainDetached() {
        var rounds = 0
        while (liveCount > 0 && rounds < 1000) {
            cancelLive()
            while (readySize > 0) popReady().step()
            while (hasTimer()) popTimer().step()
            rounds++
        }
    }
    fun me(): Job {
        val c = current
        if (c == null) throw IllegalStateException("suspend function called outside a coroutine")
        return c
    }
}
// Every suspension goes through here: a cancelled job (or one inside a failed scope) resumes with CancellationException.
suspend fun kxSuspend() {
    val j = KxSched.me()
    if (j.cancelling()) { KxSched.dropTimer(j); throw CancellationException("Job was cancelled") }
    kxCoSuspend()
    if (j.cancelling()) throw CancellationException("Job was cancelled")
}
open class Job(body0: suspend () -> Unit = {}) : CoroutineContext {
    var body: suspend () -> Unit = body0
    var handle = 0L
    var started = false
    // Created with CoroutineStart.LAZY and not started yet.
    var lazy = false
    var running = false
    var isCompleted = false
    var isCancelled = false
    var wakeAt = 0L
    // Scheduler bookkeeping: in the ready queue, the live timer entry (-1: none), the slot in KxSched.live
    // (-1: none), and the job this one is registered to join (so a re-suspension does not register it twice).
    var queued = false
    var timerSeq = -1L
    var liveIdx = -1
    var joinTarget: Job? = null
    var scope: CoroutineScope? = null
    // Scopes this job is executing (its own, then nested coroutineScope blocks).
    val scopes = ArrayList<CoroutineScope>()
    val waiters = ArrayList<Job>()
    // Jobs suspended in a select that waits for this one.
    val selectors = ArrayList<Job>()
    // Of `Job()` and `SupervisorJob()`: the coroutines that have this job in their context or in that of their scope.
    val kids = ArrayList<Job>()
    var kxSupervisor = false
    val isActive: Boolean get() = !isCompleted && !isCancelled && !lazy
    fun start(): Boolean {
        if (!lazy || isCompleted) return false
        lazy = false
        KxSched.wake(this)
        return true
    }
    fun cancelling(): Boolean {
        var i = scopes.size - 1
        while (i >= 0) { val s = scopes[i]; if (s.failure != null) return true; if (s.shield) return false; i-- }
        return isCancelled
    }
    fun step() {
        if (isCompleted || running) return
        if (handle == 0L) { started = true; handle = kxCoStart(body); KxSched.addLive(this) }
        val prev = KxSched.current
        KxSched.current = this
        running = true
        val done = kxCoResume(handle)
        running = false
        KxSched.current = prev
        if (done) { kxCoDestroy(handle); handle = 0L; finish() }
    }
    fun finish() {
        isCompleted = true
        body = {}
        scope = null
        while (scopes.size > 0) scopes.removeAt(scopes.size - 1)
        KxSched.dropLive(this)
        // A waiter that gave up joining (cancelled) left a stale entry: only current joiners are woken.
        for (w in waiters) if (w.joinTarget === this) { w.joinTarget = null; KxSched.wake(w) }
        while (waiters.size > 0) waiters.removeAt(waiters.size - 1)
        KxSched.wakeAll(selectors)
    }
    fun cancel() {
        if (isCompleted || isCancelled) return
        isCancelled = true
        val sc = scope
        if (sc != null) for (c in sc.children) c.cancel()
        for (k in kids) k.cancel()
        if (!started) { finish(); return }
        KxSched.poke(this)
    }
    // The joiner registers once per join (a spurious resume does not add it again) and unregisters when it leaves.
    suspend fun join() {
        val me = KxSched.me()
        start()
        try {
            while (!isCompleted) {
                if (me.joinTarget !== this) { waiters.add(me); me.joinTarget = this }
                kxSuspend()
            }
        } finally { if (me.joinTarget === this) me.joinTarget = null }
    }
    // Waits without observing cancellation (a cancelled parent still waits for its children to unwind).
    suspend fun joinQuiet() {
        val me = KxSched.me()
        while (!isCompleted) {
            if (me.joinTarget !== this) { waiters.add(me); me.joinTarget = this }
            kxCoSuspend()
        }
        if (me.joinTarget === this) me.joinTarget = null
    }
}
fun <T> kxUnchecked(x: T?): T = x as T
class Deferred<T>(val compute: suspend () -> T) {
    var result: T? = null
    var hasResult = false
    var failure: Throwable? = null
    val job: Job = Job { try { result = compute(); hasResult = true } catch (e: CancellationException) { } catch (e: Throwable) { failure = e } }
    val isCompleted: Boolean get() = job.isCompleted
    suspend fun await(): T {
        job.join()
        val f = failure
        if (f != null) throw f
        if (!hasResult) throw CancellationException("Deferred was cancelled")
        // hasResult, not `result != null`, says the value is there: T itself may be nullable (`async<String?> { null }`).
        // Generic instances do not track nullability (Deferred<String?> is Deferred${'$'}String), so the value goes through
        // an unchecked cast to an unbounded type parameter, which lets a null pass.
        return kxUnchecked(result)
    }
    fun cancel() { job.cancel() }
    fun start(): Boolean = job.start()
    suspend fun join() { job.join() }
}
open class CoroutineScope(context: CoroutineContext? = null) {
    val children = ArrayList<Job>()
    var failure: Throwable? = null
    var owner: Job? = null
    // supervisorScope: a failed child does not fail the scope; its exception goes to the handler instead.
    var supervisor = false
    // withContext(NonCancellable): what happens to the scopes and the job around it does not reach the code in it.
    var shield = false
    var handler: CoroutineExceptionHandler? = null
    // `CoroutineScope(context)` is outside the tree of jobs: nothing waits for its coroutines. It ends when it or the
    // job in its context is cancelled, or when a coroutine fails and that job is no supervisor.
    val free = context != null
    var freeJob: Job? = null
    init {
        if (context != null) {
            handler = kxHandlerOf(context)
            val j = kxJobOf(context)
            freeJob = j
            if (j != null) supervisor = j.kxSupervisor
        }
    }
    fun ended(): Boolean { val j = freeJob; return failure != null || j != null && j.isCancelled }
    // Enters the new job j, whose context has the job own; one that comes too late is cancelled.
    fun adopt(j: Job, own: Job?) {
        val of = if (own != null) own else freeJob
        if (of != null) { kxForgetDone(of.kids); of.kids.add(j) }
        // A coroutine with a job of its own is not a child: the scope neither waits for it nor cancels it.
        if (own == null) { if (free) kxForgetDone(children); children.add(j) }
        if (of != null && of.isCancelled || own == null && free && ended()) j.cancel()
    }
    suspend fun yield() { kxYield() }
    val isActive: Boolean get() { if (free) return !ended(); val c = KxSched.current; return c == null || !c.cancelling() }
    fun ensureActive() { val c = KxSched.current; if (if (free) ended() else c != null && c.cancelling()) throw CancellationException("Job was cancelled") }
    // A child failed (or the body threw): the first failure wins; siblings and the scope's body are cancelled.
    fun fail(e: Throwable) {
        if (failure == null) failure = e
        cancelChildren()
        val j = freeJob
        if (j != null) j.cancel()
        val o = owner
        if (o != null) KxSched.poke(o)
    }
    fun launch(context: CoroutineContext = EmptyCoroutineContext, start: CoroutineStart = CoroutineStart.DEFAULT, block: suspend CoroutineScope.() -> Unit): Job {
        val child = CoroutineScope()
        return kxLaunch(child, context, start) { block(child) }
    }
    // Starts body as a child job that runs in the given (new) scope.
    fun kxLaunch(child: CoroutineScope, context: CoroutineContext, start: CoroutineStart, body: suspend () -> Unit): Job {
        val parent = this
        val h = kxHandlerOf(context)
        child.handler = if (h != null) h else handler
        // launch(SupervisorJob()): not a child for failure purposes, its exception goes to the handler.
        val own = kxJobOf(context)
        val j = Job {
            kxRunScoped(child, body)
            val f = child.failure
            if (f != null) { if (own != null) { if (!own.kxSupervisor) own.cancel(); kxHandle(child.handler, f) } else parent.childFailed(f, child.handler) }
        }
        j.scope = child; child.owner = j; j.scopes.add(child)
        adopt(j, own)
        if (!j.isCancelled) KxSched.begin(j, start)
        return j
    }
    // A launched child failed: a supervisor hands the exception to the handler, a regular scope fails.
    fun childFailed(e: Throwable, h: CoroutineExceptionHandler?) {
        if (!supervisor) { fail(e); if (!free) return }
        kxHandle(h, e)
    }
    // Like launch: the context's handler is inherited by the child scope, and async(SupervisorJob()) is detached
    // (its failure stays in the Deferred, for await, instead of failing this scope).
    fun <T> async(context: CoroutineContext = EmptyCoroutineContext, start: CoroutineStart = CoroutineStart.DEFAULT, block: suspend CoroutineScope.() -> T): Deferred<T> {
        val child = CoroutineScope()
        val h = kxHandlerOf(context)
        child.handler = if (h != null) h else handler
        val own = kxJobOf(context)
        val parent = this
        val d = Deferred<T> {
            try { val r = block(child); child.joinChildren(); r }
            catch (e: CancellationException) {
                child.joinChildrenQuiet()
                val f = child.failure
                if (f != null) { parent.asyncFailed(f, own); throw f }
                throw e
            }
            catch (e: Throwable) { child.fail(e); child.joinChildrenQuiet(); parent.asyncFailed(e, own); throw e }
        }
        d.job.scope = child; child.owner = d.job; d.job.scopes.add(child)
        adopt(d.job, own)
        if (!d.job.isCancelled) KxSched.begin(d.job, start)
        return d
    }
    fun asyncFailed(e: Throwable, own: Job?) { if (own != null) { if (!own.kxSupervisor) own.cancel() } else if (!supervisor) fail(e) }
    fun cancelChildren() { for (c in children) c.cancel() }
    // The scope of a coroutine is cancelled with it; a nested one (coroutineScope, withContext) ends alone, by throwing.
    fun cancel() {
        val o = owner
        if (o != null && o.scope === this) o.cancel() else fail(CancellationException("Scope was cancelled"))
    }
    suspend fun joinChildren() {
        var i = 0
        while (i < children.size) { children[i].join(); i++ }
        while (children.size > 0) children.removeAt(children.size - 1)
    }
    suspend fun joinChildrenQuiet() {
        var i = 0
        while (i < children.size) { children[i].joinQuiet(); i++ }
        while (children.size > 0) children.removeAt(children.size - 1)
    }
}
// Runs a scope's body and waits for its children; a failure is recorded in the scope (not rethrown here).
suspend fun kxRunScoped(s: CoroutineScope, body: suspend () -> Unit) {
    try { body(); s.joinChildren() }
    catch (e: CancellationException) { }
    catch (e: Throwable) { s.fail(e) }
    s.joinChildrenQuiet()
}
// The block's value travels in a list: T may be nullable or Unit, so "no value yet" needs no sentinel.
fun <T> runBlocking(block: suspend CoroutineScope.() -> T): T {
    val s = CoroutineScope()
    val r = ArrayList<T>()
    val root = Job { kxRunScoped(s) { r.add(block(s)) } }
    s.owner = root; root.scope = s; root.scopes.add(s)
    KxSched.wake(root)
    KxSched.runUntil(root)
    if (KxSched.current == null) KxSched.drainDetached()
    val f = s.failure
    if (f != null) throw f
    if (r.size == 0) throw CancellationException("Job was cancelled")
    return r[0]
}
suspend fun <T> coroutineScope(block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    j.scopes.add(s)
    val r = ArrayList<T>()
    var cancelled: CancellationException? = null
    try { r.add(block(s)); s.joinChildren() }
    catch (e: CancellationException) { cancelled = e; s.cancelChildren() }
    catch (e: Throwable) { s.fail(e) }
    s.joinChildrenQuiet()
    j.scopes.removeAt(j.scopes.size - 1)
    val f = s.failure
    if (f != null) throw f
    val c = cancelled
    if (c != null) throw c
    return r[0]
}
suspend fun <T> supervisorScope(block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    s.supervisor = true
    if (j.scopes.size > 0) s.handler = j.scopes[j.scopes.size - 1].handler
    j.scopes.add(s)
    val r = ArrayList<T>()
    var cancelled: CancellationException? = null
    try { r.add(block(s)); s.joinChildren() }
    catch (e: CancellationException) { cancelled = e; s.cancelChildren() }
    catch (e: Throwable) { s.fail(e) }
    s.joinChildrenQuiet()
    j.scopes.removeAt(j.scopes.size - 1)
    val f = s.failure
    if (f != null) throw f
    val c = cancelled
    if (c != null) throw c
    return r[0]
}
class CoroutineExceptionHandler(val handler: (CoroutineContext, Throwable) -> Unit) : CoroutineContext
data class CoroutineName(val name: String) : CoroutineContext
fun SupervisorJob(): Job { val j = Job(); j.kxSupervisor = true; return j }
fun MainScope(): CoroutineScope = CoroutineScope(SupervisorJob())
fun kxForgetDone(jobs: ArrayList<Job>) { while (jobs.size > 0 && jobs[jobs.size - 1].isCompleted) jobs.removeAt(jobs.size - 1) }
class KxCtx(val a: CoroutineContext, val b: CoroutineContext) : CoroutineContext
operator fun CoroutineContext.plus(other: CoroutineContext): CoroutineContext = KxCtx(this, other)
fun kxHandlerOf(c: CoroutineContext): CoroutineExceptionHandler? {
    if (c is CoroutineExceptionHandler) return c
    if (c is KxCtx) { val r = kxHandlerOf(c.b); if (r != null) return r; return kxHandlerOf(c.a) }
    return null
}
fun kxHandle(h: CoroutineExceptionHandler?, e: Throwable) { if (h != null) h.handler(EmptyCoroutineContext, e) }
fun kxJobOf(c: CoroutineContext): Job? {
    if (c is Job) return c
    if (c is KxCtx) { val r = kxJobOf(c.b); if (r != null) return r; return kxJobOf(c.a) }
    return null
}
object NonCancellable : CoroutineContext
fun kxIsNonCancellable(c: CoroutineContext): Boolean = c === NonCancellable || c is KxCtx && (kxIsNonCancellable(c.a) || kxIsNonCancellable(c.b))
suspend fun kxYield() { KxSched.wake(KxSched.me()); kxSuspend() }
suspend fun yield() { kxYield() }
suspend fun delay(ms: Long) {
    val j = KxSched.me()
    val until = KxSched.now + ms
    j.wakeAt = until
    KxSched.addTimer(j)
    kxSuspend()
    // A wait that was given up (a receive() cut off by withTimeout) leaves the job registered, so something else may
    // resume it before the time is up.
    while (KxSched.now < until) kxSuspend()
    KxSched.dropTimer(j)
}
fun currentTimeVirtual(): Long = KxSched.now
suspend fun Job.cancelAndJoin() { cancel(); join() }
suspend fun joinAll(jobs: List<Job>) { for (j in jobs) j.join() }
suspend fun <T> awaitAll(ds: List<Deferred<T>>): List<T> { val r = ArrayList<T>(); for (d in ds) r.add(d.await()); return r }
suspend fun List<Job>.joinAll() { for (j in this) j.join() }
suspend fun <T> List<Deferred<T>>.awaitAll(): List<T> { val r = ArrayList<T>(); for (d in this) r.add(d.await()); return r }
// What receiveCatching() or trySend() got: the element, or the reason the channel was closed for, or neither when trySend() found no room.
class ChannelResult<T>(val held: ArrayList<T>, val isClosed: Boolean, val cause: Throwable?) {
    val isSuccess: Boolean get() = held.size > 0
    val isFailure: Boolean get() = held.size == 0
    fun getOrNull(): T? = if (held.size > 0) held[0] else null
    fun exceptionOrNull(): Throwable? = cause
    fun getOrThrow(): T {
        if (held.size > 0) return held[0]
        val c = cause
        if (c != null) throw c
        throw IllegalStateException(if (isClosed) "Trying to call 'getOrThrow' on a channel closed without a cause" else "Trying to call 'getOrThrow' on a failed result of a non-closed channel")
    }
    fun kxReceived(): T {
        if (held.size == 0 && cause == null) throw ClosedReceiveChannelException("Channel was closed")
        return getOrThrow()
    }
    override fun toString(): String = if (held.size > 0) "Value(" + held[0] + ")" else if (isClosed) "Closed(" + cause + ")" else "Failed"
}
interface SendChannel<T> {
    val isClosedForSend: Boolean
    suspend fun send(x: T)
    fun trySend(x: T): ChannelResult<Unit>
    fun close(cause: Throwable? = null): Boolean
    fun kxChannel(): Channel<T>
}
interface ReceiveChannel<T> {
    val isEmpty: Boolean
    val isClosedForReceive: Boolean
    suspend fun receive(): T
    suspend fun receiveCatching(): ChannelResult<T>
    fun tryReceive(): ChannelResult<T>
    suspend fun consumeEach(f: suspend (T) -> Unit)
    suspend fun kxEach(f: suspend (T) -> Unit)
    fun cancel()
    operator fun iterator(): ChannelIterator<T>
}
class Channel<T>(requested: Int = RENDEZVOUS) : SendChannel<T>, ReceiveChannel<T> {
    companion object {
        const val RENDEZVOUS = 0
        const val CONFLATED = -1
        const val BUFFERED = -2
        const val UNLIMITED = 2147483647
    }
    val capacity: Int = if (requested == BUFFERED) 64 else requested
    val buf = ArrayList<T>()
    // Coroutines suspended in a receive, in the order they came; an element goes straight to the first one.
    val takers = ArrayList<KxTaker<T>>()
    val senders = ArrayList<Job>()
    // Selects suspended with an onReceive or onSend clause for this channel.
    val receivers = ArrayList<Job>()
    val offers = ArrayList<KxOffer<T>>()
    val sendSelectors = ArrayList<Job>()
    var sent = 0L
    var received = 0L
    var closed = false
    var closeCause: Throwable? = null
    var cancelled = false
    // The coroutine of `produce`, cancelled together with the channel.
    var producer: Job? = null
    override val isClosedForSend: Boolean get() = closed
    override val isEmpty: Boolean get() = buf.size == 0
    override val isClosedForReceive: Boolean get() = closed && buf.size == 0
    // Whether a receiver waits; one that was cancelled is still in the list until it runs, and gets nothing.
    private fun awaited(): Boolean {
        while (takers.size > 0 && takers[0].job.cancelling()) takers.removeAt(0)
        return takers.size > 0
    }
    private fun put(x: T) {
        sent++
        if (awaited()) {
            val t = takers.removeAt(0)
            t.held.add(x)
            received++
            KxSched.wake(t.job)
            return
        }
        // Conflated: an element nobody received yet is replaced by the newer one.
        if (capacity == CONFLATED && buf.size > 0) buf[0] = x else buf.add(x)
        KxSched.wakeAll(receivers)
    }
    private fun closedError(message: String): Throwable {
        val c = closeCause
        return if (c != null) c else IllegalStateException(message)
    }
    override suspend fun send(x: T) {
        if (closed) throw closedError("Channel was closed")
        if (kxTrySend(x, null)) return
        while (capacity > 0 && buf.size >= capacity) {
            senders.add(KxSched.me()); kxSuspend()
            if (cancelled) throw closedError("Channel was closed")
        }
        val ticket = sent
        put(x)
        // Rendezvous (capacity 0): the sender resumes once a receiver took its element.
        while (capacity == 0 && received <= ticket) {
            senders.add(KxSched.me()); kxSuspend()
            if (cancelled) throw closedError("Channel was closed")
        }
    }
    override fun trySend(x: T): ChannelResult<Unit> {
        val held = ArrayList<Unit>()
        if (kxTrySend(x, null)) held.add(Unit)
        return ChannelResult<Unit>(held, held.size == 0 && closed, if (held.size == 0) closeCause else null)
    }
    override fun kxChannel(): Channel<T> = this
    private fun offerFor(sel: KxSelect?): KxOffer<T>? {
        for (o in offers) if (o.sel !== sel && o.sel.chosen < 0) return o
        return null
    }
    // Whether an element can go through without suspending: into the buffer, or to a receiver that already waits.
    fun kxCanSend(sel: KxSelect?): Boolean =
        !closed && (capacity < 0 || buf.size < capacity || (capacity == 0 && (awaited() || (buf.size == 0 && offerFor(sel) != null))))
    fun kxTrySend(x: T, sel: KxSelect?): Boolean {
        if (!kxCanSend(sel)) return false
        val o = if (capacity == 0 && !awaited()) offerFor(sel) else null
        if (o == null) { put(x); return true }
        // The waiting select is decided here, so none of its other clauses can win once the element is sent.
        o.held.add(x)
        o.sel.chosen = o.clause
        sent++
        received++
        KxSched.wake(o.sel.job)
        return true
    }
    // Waits for an element and puts it into held; false when the channel is closed and drained, or its close cause is thrown.
    suspend fun kxNext(held: ArrayList<T>): Boolean {
        if (kxNextOrClosed(held)) return true
        val c = closeCause
        if (c != null) throw c
        return false
    }
    suspend fun kxNextOrClosed(held: ArrayList<T>): Boolean {
        if (buf.size > 0) { held.add(kxTake()); return true }
        if (closed) return false
        val t = KxTaker<T>(KxSched.me(), held)
        takers.add(t)
        KxSched.wakeAll(sendSelectors)
        try { while (held.size == 0 && !closed) kxSuspend() }
        finally {
            var i = takers.size - 1
            while (i >= 0) { if (takers[i] === t) takers.removeAt(i); i-- }
        }
        return held.size > 0
    }
    private fun wakeTakers() { for (t in takers) KxSched.wake(t.job) }
    fun kxTake(): T {
        received++
        KxSched.wakeAll(senders)
        KxSched.wakeAll(sendSelectors)
        return buf.removeAt(0)
    }
    override suspend fun receive(): T {
        val held = ArrayList<T>()
        if (!kxNext(held)) throw ClosedReceiveChannelException("Channel was closed")
        return held[0]
    }
    // Only a closed channel gives a failed result: cancelling the receiver still throws.
    override suspend fun receiveCatching(): ChannelResult<T> {
        val held = ArrayList<T>()
        if (!kxNextOrClosed(held)) return ChannelResult<T>(held, true, closeCause)
        return ChannelResult<T>(held, false, null)
    }
    override fun tryReceive(): ChannelResult<T> {
        val held = ArrayList<T>()
        if (buf.size == 0) return ChannelResult<T>(held, closed, if (closed) closeCause else null)
        held.add(kxTake())
        return ChannelResult<T>(held, false, null)
    }
    override fun close(cause: Throwable?): Boolean {
        if (closed) return false
        closed = true
        closeCause = cause
        wakeTakers()
        KxSched.wakeAll(receivers)
        KxSched.wakeAll(sendSelectors)
        return true
    }
    // Drops the buffered elements and fails every pending and later operation.
    override fun cancel() {
        if (cancelled) return
        cancelled = true
        if (!closed) closeCause = CancellationException(if (producer != null) "ProducerCoroutine was cancelled" else "Channel was cancelled")
        closed = true
        while (buf.size > 0) buf.removeAt(buf.size - 1)
        wakeTakers()
        KxSched.wakeAll(receivers)
        KxSched.wakeAll(senders)
        KxSched.wakeAll(sendSelectors)
        val p = producer
        producer = null
        if (p != null) p.cancel()
    }
    override suspend fun kxEach(f: suspend (T) -> Unit) { val held = ArrayList<T>(); while (kxNext(held)) f(held.removeAt(0)) }
    // A failing action cancels the channel, so its producer does not wait for a receiver that is gone.
    override suspend fun consumeEach(f: suspend (T) -> Unit) {
        try { kxEach(f) } catch (e: Throwable) { cancel(); throw e }
    }
    override operator fun iterator(): ChannelIterator<T> = ChannelIterator<T>(this)
}
class KxTaker<T>(val job: Job, val held: ArrayList<T>)
// `for (x in channel)`: hasNext() suspends until there is an element and holds it for next().
class ChannelIterator<T>(val channel: Channel<T>) {
    val held = ArrayList<T>()
    suspend operator fun hasNext(): Boolean {
        return held.size > 0 || channel.kxNext(held)
    }
    operator fun next(): T = held.removeAt(0)
}
class ProducerScope<T>(val channel: Channel<T>) : CoroutineScope(), SendChannel<T> {
    override val isClosedForSend: Boolean get() = channel.isClosedForSend
    override suspend fun send(x: T) { channel.send(x) }
    override fun trySend(x: T): ChannelResult<Unit> = channel.trySend(x)
    override fun close(cause: Throwable?): Boolean = channel.close(cause)
    override fun kxChannel(): Channel<T> = channel
}
// The channel closes when the block and its children are done, with their failure if there was one.
fun <T> CoroutineScope.produce(context: CoroutineContext = EmptyCoroutineContext, capacity: Int = 0, block: suspend ProducerScope<T>.() -> Unit): ReceiveChannel<T> {
    val ch = Channel<T>(capacity)
    val p = ProducerScope<T>(ch)
    ch.producer = kxLaunch(p, context, CoroutineStart.DEFAULT) {
        try { block(p); p.joinChildren(); ch.close() }
        catch (e: Throwable) { val f = p.failure; ch.close(if (f != null) f else e); throw e }
    }
    return ch
}
// ---- select: waits for several operations at once and runs the block of the first one that can proceed ----
// chosen: the clause a sender decided on while the select was suspended (-1: none).
class KxSelect(val job: Job) { var chosen = -1 }
// An onReceive clause of a suspended select; a sender may hand it an element.
class KxOffer<T>(val sel: KxSelect, val clause: Int) { val held = ArrayList<T>() }
fun kxForget(jobs: ArrayList<Job>, j: Job) {
    var i = jobs.size - 1
    while (i >= 0) { if (jobs[i] === j) jobs.removeAt(i); i-- }
}
abstract class KxClause<R> {
    abstract fun ready(sel: KxSelect): Boolean
    abstract fun register(sel: KxSelect, index: Int)
    abstract fun unregister(sel: KxSelect)
    abstract suspend fun run(sel: KxSelect): R
}
class KxReceiveClause<T, R>(val ch: Channel<T>, val f: suspend (ChannelResult<T>) -> R) : KxClause<R>() {
    var offer: KxOffer<T>? = null
    override fun ready(sel: KxSelect): Boolean = !ch.isEmpty || ch.closed
    override fun register(sel: KxSelect, index: Int) {
        val o = KxOffer<T>(sel, index)
        offer = o
        ch.offers.add(o)
        ch.receivers.add(sel.job)
        KxSched.wakeAll(ch.sendSelectors)
    }
    override fun unregister(sel: KxSelect) {
        var i = ch.offers.size - 1
        while (i >= 0) { if (ch.offers[i] === offer) ch.offers.removeAt(i); i-- }
        kxForget(ch.receivers, sel.job)
    }
    override suspend fun run(sel: KxSelect): R {
        val o = offer
        if (o != null && o.held.size > 0) return f(ChannelResult<T>(o.held, false, null))
        return f(ch.receiveCatching())
    }
}
class KxSendClause<T, R>(val ch: Channel<T>, val x: T, val f: suspend (SendChannel<T>) -> R) : KxClause<R>() {
    override fun ready(sel: KxSelect): Boolean = ch.closed || ch.kxCanSend(sel)
    override fun register(sel: KxSelect, index: Int) { ch.sendSelectors.add(sel.job) }
    override fun unregister(sel: KxSelect) { kxForget(ch.sendSelectors, sel.job) }
    // On a closed channel send() throws the reason.
    override suspend fun run(sel: KxSelect): R { if (!ch.kxTrySend(x, sel)) ch.send(x); return f(ch) }
}
class KxJobClause<R>(val job: Job, val f: suspend () -> R) : KxClause<R>() {
    override fun ready(sel: KxSelect): Boolean = job.isCompleted
    override fun register(sel: KxSelect, index: Int) { job.selectors.add(sel.job) }
    override fun unregister(sel: KxSelect) { kxForget(job.selectors, sel.job) }
    override suspend fun run(sel: KxSelect): R = f()
}
class KxTimeoutClause<R>(val at: Long, val f: suspend () -> R) : KxClause<R>() {
    override fun ready(sel: KxSelect): Boolean = KxSched.now >= at
    // Of several timeouts the earliest one sets the job's timer.
    override fun register(sel: KxSelect, index: Int) {
        val j = sel.job
        if (j.timerSeq >= 0L && j.wakeAt <= at) return
        j.wakeAt = at
        KxSched.addTimer(j)
    }
    override fun unregister(sel: KxSelect) { KxSched.dropTimer(sel.job) }
    override suspend fun run(sel: KxSelect): R = f()
}
class SelectBuilder<R> {
    val clauses = ArrayList<KxClause<R>>()
    fun <T> ReceiveChannel<T>.onReceive(f: suspend (T) -> R) { clauses.add(KxReceiveClause<T, R>(iterator().channel) { r -> f(r.kxReceived()) }) }
    fun <T> ReceiveChannel<T>.onReceiveCatching(f: suspend (ChannelResult<T>) -> R) { clauses.add(KxReceiveClause<T, R>(iterator().channel, f)) }
    fun <T> SendChannel<T>.onSend(x: T, f: suspend (SendChannel<T>) -> R) { clauses.add(KxSendClause<T, R>(kxChannel(), x, f)) }
    fun <T> Deferred<T>.onAwait(f: suspend (T) -> R) { val d = this; clauses.add(KxJobClause<R>(job) { f(d.await()) }) }
    fun Job.onJoin(f: suspend () -> R) { clauses.add(KxJobClause<R>(this, f)) }
    fun onTimeout(timeMillis: Long, f: suspend () -> R) { clauses.add(KxTimeoutClause<R>(KxSched.now + timeMillis, f)) }
}
// Biased to the first clause: when several can proceed, the one written first wins.
suspend fun <R> select(builder: SelectBuilder<R>.() -> Unit): R {
    val b = SelectBuilder<R>()
    builder(b)
    return kxSelect(b)
}
// Fair: the clauses are tried in random order.
suspend fun <R> selectUnbiased(builder: SelectBuilder<R>.() -> Unit): R {
    val b = SelectBuilder<R>()
    builder(b)
    var i = b.clauses.size - 1
    while (i > 0) {
        val k = KxSched.random(i + 1)
        val c = b.clauses[i]
        b.clauses[i] = b.clauses[k]
        b.clauses[k] = c
        i--
    }
    return kxSelect(b)
}
suspend fun <R> kxSelect(b: SelectBuilder<R>): R {
    val sel = KxSelect(KxSched.me())
    while (true) {
        var i = 0
        while (i < b.clauses.size && sel.chosen < 0) { if (b.clauses[i].ready(sel)) sel.chosen = i; i++ }
        if (sel.chosen >= 0) return b.clauses[sel.chosen].run(sel)
        i = 0
        while (i < b.clauses.size) { b.clauses[i].register(sel, i); i++ }
        try { kxSuspend() } finally { for (c in b.clauses) c.unregister(sel) }
    }
}
class FlowCollector<T>(val sink: suspend (T) -> Unit) { suspend fun emit(x: T) { sink(x) } }
open class Flow<T>(val run: suspend (FlowCollector<T>) -> Unit) {
    suspend fun collect(f: suspend (T) -> Unit) { run(FlowCollector<T>(f)) }
    suspend fun toList(): List<T> { val r = ArrayList<T>(); collect { r.add(it) }; return r }
}
fun <T> flow(block: suspend FlowCollector<T>.() -> Unit): Flow<T> = Flow<T> { c -> block(c) }
fun <T> flowOf(vararg xs: T): Flow<T> = Flow<T> { c -> for (x in xs) c.emit(x) }
fun <T> List<T>.asFlow(): Flow<T> { val xs = this; return Flow<T> { c -> for (x in xs) c.emit(x) } }
fun <T, R> Flow<T>.map(f: suspend (T) -> R): Flow<R> { val src = this; return Flow<R> { out -> src.collect { out.emit(f(it)) } } }
fun <T> Flow<T>.filter(p: suspend (T) -> Boolean): Flow<T> { val src = this; return Flow<T> { out -> src.collect { if (p(it)) out.emit(it) } } }
fun <T> Flow<T>.onEach(f: suspend (T) -> Unit): Flow<T> { val src = this; return Flow<T> { out -> src.collect { f(it); out.emit(it) } } }
fun <T> Flow<T>.drop(n: Int): Flow<T> { val src = this; return Flow<T> { out -> var i = 0; src.collect { if (i >= n) out.emit(it); i++ } } }
fun <T, R> Flow<T>.transform(f: suspend FlowCollector<R>.(T) -> Unit): Flow<R> { val src = this; return Flow<R> { out -> src.collect { f(out, it) } } }
// take(n): the upstream is stopped with a private exception once n values went through.
class KxTag
class KxFlowAbort(val owner: KxTag) : CancellationException("Flow was aborted")
fun <T> Flow<T>.take(n: Int): Flow<T> {
    val src = this
    return Flow<T> { out ->
        if (n > 0) {
            var i = 0
            val tag = KxTag()
            try { src.collect { out.emit(it); i++; if (i >= n) throw KxFlowAbort(tag) } }
            catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
        }
    }
}
suspend fun <T, R> Flow<T>.fold(initial: R, f: suspend (R, T) -> R): R { var acc = initial; collect { acc = f(acc, it) }; return acc }
suspend fun <T> Flow<T>.count(): Int { var n = 0; collect { n++ }; return n }
suspend fun <T> Flow<T>.first(): T {
    val r = ArrayList<T>()
    val tag = KxTag()
    try { collect { r.add(it); throw KxFlowAbort(tag) } } catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
    if (r.size == 0) throw NoSuchElementException("Expected at least one element")
    return r[0]
}
fun <T, R> Flow<T>.flatMapConcat(f: suspend (T) -> Flow<R>): Flow<R> { val src = this; return Flow<R> { out -> src.collect { f(it).collect { out.emit(it) } } } }
// Up to concurrency inner flows run at once; a channel brings their elements back to the collecting coroutine.
fun <T, R> Flow<T>.flatMapMerge(concurrency: Int = 16, f: suspend (T) -> Flow<R>): Flow<R> {
    if (concurrency <= 0) throw IllegalArgumentException("Expected positive concurrency level, but had " + concurrency)
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val permits = Channel<Int>(concurrency)
            val merged = produce<R> {
                src.collect { x ->
                    permits.send(0)
                    launch { f(x).collect { send(it) }; permits.receive() }
                }
            }
            merged.consumeEach { out.emit(it) }
        }
    }
}
// A new upstream element cancels the inner flow of the previous one.
fun <T, R> Flow<T>.flatMapLatest(f: suspend (T) -> Flow<R>): Flow<R> {
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val latest = produce<R> {
                var previous: Job? = null
                src.collect { x ->
                    val p = previous
                    if (p != null) { p.cancel(); p.join() }
                    previous = launch { f(x).collect { send(it) } }
                }
            }
            latest.consumeEach { out.emit(it) }
        }
    }
}
// Pairs elements by position; the result ends, and the longer flow is cancelled, when the shorter one ends.
fun <XA, XB, R> Flow<XA>.zip(other: Flow<XB>, f: suspend (XA, XB) -> R): Flow<R> {
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val second = produce<XB> { other.collect { send(it) } }
            val it2 = second.iterator()
            val tag = KxTag()
            try { src.collect { a -> if (!it2.hasNext()) throw KxFlowAbort(tag); out.emit(f(a, it2.next())) } }
            catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
            second.cancel()
        }
    }
}
// Emits for every new element of either flow, with the latest element of the other, once both have one.
fun <XA, XB, R> Flow<XA>.combine(other: Flow<XB>, f: suspend (XA, XB) -> R): Flow<R> {
    val src = this
    return Flow<R> { out ->
        coroutineScope {
            val lastA = ArrayList<XA>()
            val lastB = ArrayList<XB>()
            val newA = ArrayList<XA>()
            val newB = ArrayList<XB>()
            val changes = produce<Int>(capacity = 2) {
                launch { src.collect { newA.add(it); send(0); yield() } }
                launch { other.collect { newB.add(it); send(1); yield() } }
            }
            // As kotlinx.coroutines does: changes that arrive together, at most one of each flow, make one value.
            var change = changes.receiveCatching()
            while (change.isSuccess) {
                var a = false
                var b = false
                while (change.isSuccess) {
                    val first = change.getOrThrow() == 0
                    if (first) { val x = newA.removeAt(0); if (lastA.size == 0) lastA.add(x) else lastA[0] = x }
                    else { val x = newB.removeAt(0); if (lastB.size == 0) lastB.add(x) else lastB[0] = x }
                    if (if (first) a else b) break
                    if (first) a = true else b = true
                    change = changes.tryReceive()
                }
                if (lastA.size > 0 && lastB.size > 0) out.emit(f(lastA[0], lastB[0]))
                change = changes.receiveCatching()
            }
        }
    }
}
suspend fun <T> ReceiveChannel<T>.toList(): List<T> { val out = ArrayList<T>(); consumeEach { out.add(it) }; return out }
fun <T> ReceiveChannel<T>.receiveAsFlow(): Flow<T> { val ch = this; return Flow<T> { out -> ch.kxEach { out.emit(it) } } }
// ---- withTimeout / withContext / Dispatchers (single-threaded: dispatchers only name the context) ----
object Dispatchers {
    val Default: CoroutineContext = EmptyCoroutineContext
    val IO: CoroutineContext = EmptyCoroutineContext
    val Main: CoroutineContext = EmptyCoroutineContext
    val Unconfined: CoroutineContext = EmptyCoroutineContext
}
suspend fun <T> withContext(context: CoroutineContext, block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    if (j.scopes.size > 0) s.handler = j.scopes[j.scopes.size - 1].handler
    s.shield = kxIsNonCancellable(context)
    j.scopes.add(s)
    val r = ArrayList<T>()
    var err: Throwable? = null
    try { r.add(block(s)); s.joinChildren() } catch (e: Throwable) { err = e; s.fail(e) }
    if (err != null) s.joinChildrenQuiet()
    j.scopes.removeAt(j.scopes.size - 1)
    val f = s.failure
    if (f != null) throw f
    return r[0]
}
// The block runs in a scope of the calling job; a timer job fails that scope after ms (virtual time), so the
// block's next suspension throws and the timeout surfaces as TimeoutCancellationException.
class KxTimeout { var fired = false; var done = false }
suspend fun <T> withTimeout(ms: Long, block: suspend CoroutineScope.() -> T): T {
    val j = KxSched.me()
    val s = CoroutineScope()
    s.owner = j
    j.scopes.add(s)
    val t = KxTimeout()
    val timer = Job { try { delay(ms); if (!t.done) { t.fired = true; s.fail(TimeoutCancellationException("Timed out waiting for " + ms + " ms")) } } catch (e: CancellationException) { } }
    KxSched.wake(timer)
    val r = ArrayList<T>()
    var err: Throwable? = null
    try { r.add(block(s)); s.joinChildren() } catch (e: Throwable) { err = e }
    if (err != null) s.joinChildrenQuiet()
    t.done = true; timer.cancel(); j.scopes.removeAt(j.scopes.size - 1)
    if (t.fired) throw TimeoutCancellationException("Timed out waiting for " + ms + " ms")
    val e = err
    if (e != null) throw e
    return r[0]
}
suspend fun <T> withTimeoutOrNull(ms: Long, block: suspend CoroutineScope.() -> T): T? {
    try { return withTimeout(ms, block) } catch (e: TimeoutCancellationException) { return null }
}
// ---- kotlin.coroutines (low level): Continuation, startCoroutine, createCoroutine, suspendCoroutine ----
interface CoroutineContext
object EmptyCoroutineContext : CoroutineContext
interface Continuation<T> {
    val context: CoroutineContext
    fun resumeWith(result: Result<T>)
}
class KcLambdaContinuation<T>(override val context: CoroutineContext, val f: (Result<T>) -> Unit) : Continuation<T> {
    override fun resumeWith(result: Result<T>) { f(result) }
}
fun <T> Continuation(context: CoroutineContext, resumeWith: (Result<T>) -> Unit): Continuation<T> = KcLambdaContinuation<T>(context, resumeWith)
// `c as Continuation<B>` for a `Continuation<A>` (unchecked in Kotlin): resumes c with the value cast back to A.
class KcCastCont<XA, XB>(val c: Continuation<XA>) : Continuation<XB> {
    override val context: CoroutineContext get() = c.context
    override fun resumeWith(result: Result<XB>) {
        val e = result.exceptionOrNull()
        if (e != null) c.resumeWith(Result.failure<XA>(e)) else c.resumeWith(Result.success<XA>(result.getOrNull() as XA))
    }
}
fun <T> Continuation<T>.resume(value: T) { resumeWith(Result.success(value)) }
fun <T> Continuation<T>.resumeWithException(exception: Throwable) { resumeWith(Result.failure<T>(exception)) }
// Drives one started coroutine (the root of a chain of awaiting LLVM coroutines); resuming any continuation of the
// chain resumes the root, whose awaits resume down to the suspended leaf.
class KcDriver(val body: suspend () -> Unit) {
    var handle = 0L
    var running = false
    var again = false
    var done = false
    fun pump() {
        if (done) return
        if (running) { again = true; return }
        if (handle == 0L) handle = kxCoStart(body)
        val prev = KcCur.driver
        KcCur.driver = this
        running = true
        var fin = kxCoResume(handle)
        while (!fin && again) { again = false; fin = kxCoResume(handle) }
        again = false
        running = false
        KcCur.driver = prev
        if (fin) { kxCoDestroy(handle); handle = 0L; done = true; body = {} }
    }
}
object KcCur { var driver: KcDriver? = null }
class KcSafeContinuation<T>(override val context: CoroutineContext, val driver: KcDriver) : Continuation<T> {
    var result: Result<T>? = null
    override fun resumeWith(result: Result<T>) {
        if (this.result != null) throw IllegalStateException("Already resumed")
        this.result = result
        driver.pump()
    }
}
suspend fun <T> suspendCoroutine(block: (Continuation<T>) -> Unit): T {
    val d = KcCur.driver
    if (d == null) throw IllegalStateException("suspendCoroutine outside startCoroutine")
    val c = KcSafeContinuation<T>(EmptyCoroutineContext, d)
    block(c)
    while (c.result == null) kxCoSuspend()
    return c.result!!.getOrThrow()
}
class KcStarter<T>(val f: suspend () -> T, val completion: Continuation<T>) : Continuation<Unit> {
    override val context: CoroutineContext get() = completion.context
    var started = false
    val driver: KcDriver = KcDriver {
        var res: Result<T>? = null
        try { res = Result.success(f()) } catch (e: Throwable) { res = Result.failure<T>(e) }
        completion.resumeWith(res!!)
    }
    override fun resumeWith(result: Result<Unit>) {
        if (started) throw IllegalStateException("Already resumed")
        started = true
        driver.pump()
    }
}
fun <T> (suspend () -> T).createCoroutine(completion: Continuation<T>): Continuation<Unit> = KcStarter<T>(this, completion)
fun <T> (suspend () -> T).startCoroutine(completion: Continuation<T>) { createCoroutine(completion).resume(Unit) }
fun <R, T> (suspend R.() -> T).startCoroutine(receiver: R, completion: Continuation<T>) {
    val f = this
    val g: suspend () -> T = { f(receiver) }
    g.startCoroutine(completion)
}
fun <R, T> (suspend (R) -> T).startCoroutine(receiver: R, completion: Continuation<T>) {
    val f = this
    val g: suspend () -> T = { f(receiver) }
    g.startCoroutine(completion)
}
fun <R, T> (suspend R.() -> T).createCoroutine(receiver: R, completion: Continuation<T>): Continuation<Unit> {
    val f = this
    val g: suspend () -> T = { f(receiver) }
    return g.createCoroutine(completion)
}
"""

/** Flow operators beyond the core ones above, `SharedFlow` and `StateFlow`: only for programs that import `kotlinx.coroutines.flow`. */
val FLOW_USE = Regex("""\bkotlinx\.coroutines\.flow\b""")
val KOTLINX_FLOW = """
fun <T> emptyFlow(): Flow<T> = Flow<T> { }
fun <T> channelFlow(block: suspend ProducerScope<T>.() -> Unit): Flow<T> = Flow<T> { out -> coroutineScope { produce<T>(block = block).consumeEach { out.emit(it) } } }
fun <T> ReceiveChannel<T>.consumeAsFlow(): Flow<T> {
    val ch = this; var used = false
    return Flow<T> { out ->
        if (used) throw IllegalStateException("ReceiveChannel.consumeAsFlow can be collected just once")
        used = true
        ch.consumeEach { out.emit(it) }
    }
}
suspend fun <T> FlowCollector<T>.emitAll(flow: Flow<T>) { flow.collect { emit(it) } }
fun <T> Flow<T>.launchIn(scope: CoroutineScope): Job { val src = this; return scope.launch { src.collect { } } }
// Handles what the flow above it throws: not what the collector below throws, nor the cancellation of the job itself.
fun <T> Flow<T>.catch(action: suspend FlowCollector<T>.(Throwable) -> Unit): Flow<T> {
    val src = this
    return Flow<T> { out ->
        var below: Throwable? = null
        var caught: Throwable? = null
        try { src.collect { try { out.emit(it) } catch (e: Throwable) { below = e; throw e } } }
        catch (e: Throwable) { if (e === below || KxSched.me().cancelling()) throw e; caught = e }
        val c = caught
        if (c != null) action(out, c)
    }
}
fun <T> Flow<T>.onStart(action: suspend FlowCollector<T>.() -> Unit): Flow<T> { val src = this; return Flow<T> { out -> action(out); src.collect { out.emit(it) } } }
fun <T> Flow<T>.onCompletion(action: suspend FlowCollector<T>.(Throwable?) -> Unit): Flow<T> {
    val src = this
    return Flow<T> { out ->
        try { src.collect { out.emit(it) } } catch (e: Throwable) { action(FlowCollector<T> { throw e }, e); throw e }
        action(out, null)
    }
}
fun <T> Flow<T>.onEmpty(action: suspend FlowCollector<T>.() -> Unit): Flow<T> { val src = this; return Flow<T> { out -> var empty = true; src.collect { empty = false; out.emit(it) }; if (empty) action(out) } }
fun <T> Flow<T>.retry(retries: Long = 9223372036854775807L, predicate: suspend (Throwable) -> Boolean = { true }): Flow<T> {
    val src = this
    return Flow<T> { out ->
        var left = retries
        var again = true
        while (again) {
            again = false
            var below: Throwable? = null
            try { src.collect { try { out.emit(it) } catch (e: Throwable) { below = e; throw e } } }
            catch (e: Throwable) { if (e === below || left <= 0L || KxSched.me().cancelling() || !predicate(e)) throw e; left--; again = true }
        }
    }
}
fun <T> Flow<T>.filterNot(predicate: suspend (T) -> Boolean): Flow<T> { val src = this; return Flow<T> { out -> src.collect { if (!predicate(it)) out.emit(it) } } }
fun <T, R> Flow<T>.mapNotNull(transform: suspend (T) -> R?): Flow<R> { val src = this; return Flow<R> { out -> src.collect { val r = transform(it); if (r != null) out.emit(r) } } }
fun <T> Flow<T>.takeWhile(predicate: suspend (T) -> Boolean): Flow<T> {
    val src = this
    return Flow<T> { out ->
        val tag = KxTag()
        try { src.collect { if (predicate(it)) out.emit(it) else throw KxFlowAbort(tag) } } catch (e: KxFlowAbort) { if (e.owner !== tag) throw e }
    }
}
fun <T> Flow<T>.dropWhile(predicate: suspend (T) -> Boolean): Flow<T> { val src = this; return Flow<T> { out -> var on = false; src.collect { if (!on && !predicate(it)) on = true; if (on) out.emit(it) } } }
fun <T> Flow<T>.withIndex(): Flow<IndexedValue<T>> { val src = this; return Flow<IndexedValue<T>> { out -> var i = 0; src.collect { out.emit(IndexedValue<T>(i, it)); i++ } } }
fun <T, R> Flow<T>.scan(initial: R, operation: suspend (R, T) -> R): Flow<R> { val src = this; return Flow<R> { out -> var acc = initial; out.emit(acc); src.collect { acc = operation(acc, it); out.emit(acc) } } }
fun <T, R> Flow<T>.runningFold(initial: R, operation: suspend (R, T) -> R): Flow<R> = scan(initial, operation)
fun <T> Flow<T>.distinctUntilChanged(): Flow<T> { val src = this; return Flow<T> { out -> val last = ArrayList<T>(); src.collect { if (last.size == 0) { last.add(it); out.emit(it) } else if (last[0] != it) { last[0] = it; out.emit(it) } } } }
fun <T, K> Flow<T>.distinctUntilChangedBy(keySelector: (T) -> K): Flow<T> { val src = this; return Flow<T> { out -> val last = ArrayList<K>(); src.collect { val k = keySelector(it); if (last.size == 0) { last.add(k); out.emit(it) } else if (last[0] != k) { last[0] = k; out.emit(it) } } } }
// Everything runs on one thread: a dispatcher changes nothing.
fun <T> Flow<T>.flowOn(context: CoroutineContext): Flow<T> = this
// The flow runs in a coroutine of its own, up to capacity elements ahead of the collector.
fun <T> Flow<T>.buffer(capacity: Int = 64): Flow<T> { val src = this; return Flow<T> { out -> coroutineScope { produce<T>(capacity = capacity) { src.collect { send(it) } }.consumeEach { out.emit(it) } } } }
fun <T> Flow<T>.conflate(): Flow<T> = buffer(-1)
fun <T, R> Flow<T>.mapLatest(transform: suspend (T) -> R): Flow<R> = flatMapLatest { x -> flow<R> { emit(transform(x)) } }
suspend fun <T> Flow<T>.collectLatest(action: suspend (T) -> Unit) { flatMapLatest { x -> flow<Int> { action(x) } }.collect { } }
suspend fun <T> Flow<T>.collectIndexed(action: suspend (Int, T) -> Unit) { var i = 0; collect { action(i, it); i++ } }
suspend fun <T> Flow<T>.reduce(operation: suspend (T, T) -> T): T {
    val acc = ArrayList<T>()
    collect { if (acc.size == 0) acc.add(it) else acc[0] = operation(acc[0], it) }
    if (acc.size == 0) throw NoSuchElementException("Empty flow can't be reduced")
    return acc[0]
}
suspend fun <T> Flow<T>.kxa1_first(predicate: suspend (T) -> Boolean): T = filter(predicate).first()
suspend fun <T> Flow<T>.kxa1_firstOrNull(predicate: suspend (T) -> Boolean): T? = filter(predicate).firstOrNull()
suspend fun <T> Flow<T>.kxa1_count(predicate: suspend (T) -> Boolean): Int = filter(predicate).count()
suspend fun <T> Flow<T>.firstOrNull(): T? { val r = take(1).toList(); return if (r.size == 0) null else r[0] }
suspend fun <T> Flow<T>.last(): T { val r = ArrayList<T>(); collect { if (r.size == 0) r.add(it) else r[0] = it }; if (r.size == 0) throw NoSuchElementException("Expected at least one element"); return r[0] }
suspend fun <T> Flow<T>.lastOrNull(): T? { val r = ArrayList<T>(); collect { if (r.size == 0) r.add(it) else r[0] = it }; return if (r.size == 0) null else r[0] }
suspend fun <T> Flow<T>.single(): T {
    val r = ArrayList<T>()
    collect { if (r.size > 0) throw IllegalArgumentException("Flow has more than one element"); r.add(it) }
    if (r.size == 0) throw NoSuchElementException("Flow is empty")
    return r[0]
}
fun <XA, XB, R> combine(flow: Flow<XA>, flow2: Flow<XB>, transform: suspend (XA, XB) -> R): Flow<R> = flow.combine(flow2, transform)
fun <XA, XB, XC, R> combine(flow: Flow<XA>, flow2: Flow<XB>, flow3: Flow<XC>, transform: suspend (XA, XB, XC) -> R): Flow<R> =
    flow.combine(flow2) { a, b -> KxBoth<XA, XB>(a, b) }.combine(flow3) { p, c -> transform(p.a, p.b, c) }
class KxBoth<XA, XB>(val a: XA, val b: XB)
// Emits an element once the flow was quiet for the timeout; the last element does not wait when the flow ends.
fun <T> Flow<T>.debounce(timeoutMillis: Long): Flow<T> {
    if (timeoutMillis < 0L) throw IllegalArgumentException("Debounce timeout should not be negative")
    return kxDebounce { timeoutMillis }
}
fun <T> Flow<T>.kxp_debounce(timeoutMillis: (T) -> Long): Flow<T> = kxDebounce { x ->
    val ms = timeoutMillis(x)
    if (ms < 0L) throw IllegalArgumentException("Debounce timeout should not be negative")
    ms
}
fun <T> Flow<T>.kxDebounce(timeout: (T) -> Long): Flow<T> {
    val src = this
    return Flow<T> { out ->
        coroutineScope {
            val values = produce<T> { src.collect { send(it) } }
            val last = ArrayList<T>()
            var open = true
            while (open) {
                val ms = if (last.size > 0) timeout(last[0]) else 0L
                if (last.size > 0 && ms == 0L) out.emit(last.removeAt(0))
                select<Unit> {
                    if (last.size > 0) onTimeout(ms) { out.emit(last.removeAt(0)) }
                    values.onReceiveCatching { r ->
                        if (r.isSuccess) { last.clear(); last.add(r.getOrThrow()) }
                        else {
                            val c = r.exceptionOrNull()
                            if (c != null) throw c
                            if (last.size > 0) out.emit(last.removeAt(0))
                            open = false
                        }
                    }
                }
            }
        }
    }
}
// Emits the latest element of every period that brought one; what came after the last tick is lost, as in kotlinx.coroutines.
fun <T> Flow<T>.sample(periodMillis: Long): Flow<T> {
    if (periodMillis <= 0L) throw IllegalArgumentException("Sample period should be positive")
    val src = this
    return Flow<T> { out ->
        coroutineScope {
            val values = produce<T>(capacity = -1) { src.collect { send(it) } }
            val ticks = produce<Int> { while (true) { delay(periodMillis); send(0) } }
            val last = ArrayList<T>()
            var open = true
            while (open) {
                select<Unit> {
                    values.onReceiveCatching { r ->
                        if (r.isSuccess) { last.clear(); last.add(r.getOrThrow()) }
                        else {
                            val c = r.exceptionOrNull()
                            if (c != null) throw c
                            ticks.cancel()
                            open = false
                        }
                    }
                    ticks.onReceive { if (last.size > 0) out.emit(last.removeAt(0)) }
                }
            }
        }
    }
}
// ---- SharedFlow: a log of elements, and for each collector the index of the one it takes next ----
enum class BufferOverflow { SUSPEND, DROP_OLDEST, DROP_LATEST }
// emitter: the coroutine whose emit() waits until there is room for the element (null: the element is in the buffer).
class KxShared<T>(val value: T, var emitter: Job?)
class KxSubscriber(val job: Job, var next: Long) { var waits = false }
class KxSharedLog<T>(val replay: Int, val capacity: Int, val overflow: BufferOverflow) {
    // The elements from index head on: first the buffered ones, up to end, then those of waiting emitters.
    val log = ArrayList<KxShared<T>>()
    var head = 0L
    var end = 0L
    // Where a new collector starts.
    var replayFrom = 0L
    val subscribers = ArrayList<KxSubscriber>()
    val count = KxState<Int>(0)
    private fun slowest(): Long {
        var m = -1L
        for (s in subscribers) if (m < 0L || s.next < m) m = s.next
        return m
    }
    private fun canTake(s: KxSubscriber): Boolean = s.next < end || (capacity == 0 && s.next == end && head + log.size > end)
    // Brings the log up to date after an emission or a step of a collector: takes in the elements of waiting emitters
    // there is room for, drops what nobody will read, and resumes the coroutines this concerns.
    private fun settle() {
        while (head + log.size > end) {
            val low = slowest()
            // Without a buffer an emitter waits until every collector took its element.
            if (low >= 0L && low <= end && end - low >= capacity) break
            val x = log[(end - head).toInt()]
            val e = x.emitter
            x.emitter = null
            end++
            if (e != null) KxSched.wake(e)
        }
        if (end - replay > replayFrom) replayFrom = end - replay
        val low = slowest()
        val keep = if (low >= 0L && low < replayFrom) low else replayFrom
        while (head < keep && log.size > 0) { log.removeAt(0); head++ }
        for (s in subscribers) if (s.waits && canTake(s)) { s.waits = false; KxSched.wake(s.job) }
    }
    fun offer(x: T): Boolean {
        val low = slowest()
        if (low >= 0L && end - low >= capacity) {
            if (overflow == BufferOverflow.SUSPEND) return false
            if (overflow == BufferOverflow.DROP_LATEST) return true
            for (s in subscribers) if (s.next <= end - capacity) s.next = end - capacity + 1
        }
        log.add(KxShared<T>(x, null))
        end++
        settle()
        return true
    }
    suspend fun put(x: T) {
        if (offer(x)) return
        val item = KxShared<T>(x, KxSched.me())
        log.add(item)
        settle()
        try { while (item.emitter != null) kxSuspend() }
        finally { if (item.emitter != null) withdraw(item) }
    }
    // The emitter was cancelled: collectors that did not take its element yet do not get it.
    private fun withdraw(item: KxShared<T>) {
        var i = 0
        while (log[i] !== item) i++
        log.removeAt(i)
        for (s in subscribers) if (s.next > head + i) s.next--
        settle()
    }
    suspend fun follow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) {
        val me = KxSched.me()
        val s = KxSubscriber(me, replayFrom)
        subscribers.add(s)
        count.put(subscribers.size)
        try {
            subscribed(out)
            while (true) {
                while (!canTake(s)) { s.waits = true; kxSuspend() }
                if (me.cancelling()) throw CancellationException("Job was cancelled")
                val x = log[(s.next - head).toInt()].value
                s.next++
                settle()
                out.emit(x)
            }
        } finally {
            var i = subscribers.size - 1
            while (i >= 0) { if (subscribers[i] === s) subscribers.removeAt(i); i-- }
            count.put(subscribers.size)
            settle()
        }
    }
    fun cache(): List<T> { val r = ArrayList<T>(); var i = replayFrom; while (i < end) { r.add(log[(i - head).toInt()].value); i++ }; return r }
    fun forget() { replayFrom = end; settle() }
}
abstract class SharedFlow<T>(run: suspend (FlowCollector<T>) -> Unit) : Flow<T>(run) {
    abstract val replayCache: List<T>
    // Collects like the flow itself, with an action between the subscription and the first element.
    abstract suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit)
}
class KxSubscribing<T>(val src: SharedFlow<T>, val action: suspend (FlowCollector<T>) -> Unit) : SharedFlow<T>({ out: FlowCollector<T> -> src.kxFollow(out, action) }) {
    override val replayCache: List<T> get() = src.replayCache
    override suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) { src.kxFollow(out) { subscribed(it); action(it) } }
}
fun <T> SharedFlow<T>.onSubscription(action: suspend FlowCollector<T>.() -> Unit): SharedFlow<T> = KxSubscribing<T>(this) { out -> action(out) }
open class KxSharedFlow<T>(val kxLog: KxSharedLog<T>) : SharedFlow<T>({ out: FlowCollector<T> -> kxLog.follow(out) { } }) {
    override val replayCache: List<T> get() = kxLog.cache()
    override suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) { kxLog.follow(out, subscribed) }
}
fun <T> kxSharedLog(replay: Int, extra: Int, overflow: BufferOverflow): KxSharedLog<T> {
    if (replay < 0) throw IllegalArgumentException("replay cannot be negative, but was " + replay)
    if (extra < 0) throw IllegalArgumentException("extraBufferCapacity cannot be negative, but was " + extra)
    if (replay == 0 && extra == 0 && overflow != BufferOverflow.SUSPEND) throw IllegalArgumentException("replay or extraBufferCapacity must be positive with non-default onBufferOverflow strategy " + overflow)
    val total = replay + extra
    return KxSharedLog<T>(replay, if (total < 0) 2147483647 else total, overflow)
}
class MutableSharedFlow<T>(replay: Int = 0, extraBufferCapacity: Int = 0, onBufferOverflow: BufferOverflow = BufferOverflow.SUSPEND) : KxSharedFlow<T>(kxSharedLog<T>(replay, extraBufferCapacity, onBufferOverflow)) {
    val subscriptionCount: StateFlow<Int> get() = StateFlow<Int>(kxLog.count)
    suspend fun emit(value: T) { kxLog.put(value) }
    fun tryEmit(value: T): Boolean = kxLog.offer(value)
    fun resetReplayCache() { kxLog.forget() }
    fun asSharedFlow(): SharedFlow<T> = this
}
// ---- StateFlow: a value and the collectors waiting for another one ----
class KxState<T>(var value: T) {
    val waiting = ArrayList<Job>()
    // The number of collectors, for those who ask for it: itself a state, so made on demand.
    var collectors = 0
    var count: KxState<Int>? = null
    fun put(x: T) { if (x != value) { value = x; KxSched.wakeAll(waiting) } }
    private fun add(n: Int) { collectors += n; val c = count; if (c != null) c.put(collectors) }
    fun counted(): KxState<Int> {
        val c = count
        if (c != null) return c
        val made = KxState<Int>(collectors)
        count = made
        return made
    }
    // A slow collector sees the latest value only, and never the same one twice in a row.
    suspend fun follow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) {
        val seen = ArrayList<T>()
        val me = KxSched.me()
        add(1)
        try {
            subscribed(out)
            while (true) {
                val x = value
                if (seen.size == 0) { seen.add(x); out.emit(x) }
                else if (seen[0] != x) { seen[0] = x; out.emit(x) }
                else { waiting.add(me); try { kxSuspend() } finally { kxForget(waiting, me) } }
            }
        } finally { add(-1) }
    }
}
open class StateFlow<T>(val kxState: KxState<T>) : SharedFlow<T>({ out: FlowCollector<T> -> kxState.follow(out) { } }) {
    open val value: T get() = kxState.value
    override val replayCache: List<T> get() { val r = ArrayList<T>(); r.add(kxState.value); return r }
    override suspend fun kxFollow(out: FlowCollector<T>, subscribed: suspend (FlowCollector<T>) -> Unit) { kxState.follow(out, subscribed) }
}
class MutableStateFlow<T>(initial: T) : StateFlow<T>(KxState<T>(initial)) {
    override var value: T
        get() = kxState.value
        set(x) { kxState.put(x) }
    val subscriptionCount: StateFlow<Int> get() = StateFlow<Int>(kxState.counted())
    fun compareAndSet(expect: T, update: T): Boolean { if (kxState.value != expect) return false; kxState.put(update); return true }
    suspend fun emit(value: T) { kxState.put(value) }
    fun tryEmit(value: T): Boolean { kxState.put(value); return true }
    fun update(function: (T) -> T) { kxState.put(function(kxState.value)) }
    fun updateAndGet(function: (T) -> T): T { kxState.put(function(kxState.value)); return kxState.value }
    fun getAndUpdate(function: (T) -> T): T { val old = kxState.value; kxState.put(function(old)); return old }
    fun asStateFlow(): StateFlow<T> = this
}
// ---- shareIn, stateIn: one collector of a cold flow serves many ----
class SharingStarted(val kind: Int, val stopTimeout: Long, val replayExpiration: Long) {
    companion object {
        val Eagerly = SharingStarted(0, 0L, 0L)
        val Lazily = SharingStarted(1, 0L, 0L)
        fun WhileSubscribed(stopTimeoutMillis: Long = 0L, replayExpirationMillis: Long = 9223372036854775807L): SharingStarted {
            if (stopTimeoutMillis < 0L) throw IllegalArgumentException("stopTimeout(" + stopTimeoutMillis + " ms) cannot be negative")
            if (replayExpirationMillis < 0L) throw IllegalArgumentException("replayExpiration(" + replayExpirationMillis + " ms) cannot be negative")
            return SharingStarted(2, stopTimeoutMillis, replayExpirationMillis)
        }
    }
}
// Runs collect while the policy wants it; reset is for the end of the replay expiration.
suspend fun SharingStarted.kxShare(count: KxState<Int>, collect: suspend () -> Unit, reset: () -> Unit) {
    val policy = this
    val subscribers = StateFlow<Int>(count)
    if (policy.kind == 1) subscribers.filter { it > 0 }.first()
    if (policy.kind < 2) { collect(); return }
    coroutineScope {
        var job: Job? = null
        var stopping: Job? = null
        subscribers.map { it > 0 }.dropWhile { !it }.distinctUntilChanged().collectLatest { on ->
            // A collector that came back within the timeout finds the upstream still running.
            if (on) {
                val old = stopping
                if (old != null) old.join()
                if (job == null) job = launch { collect() }
            } else {
                delay(policy.stopTimeout)
                val old = job
                job = null
                stopping = old
                if (old != null) old.cancelAndJoin()
                if (policy.replayExpiration < 9223372036854775807L) { delay(policy.replayExpiration); reset() }
            }
        }
    }
}
fun <T> Flow<T>.shareIn(scope: CoroutineScope, started: SharingStarted, replay: Int = 0): SharedFlow<T> {
    val src = this
    val shared = MutableSharedFlow<T>(replay, if (replay < 64) 64 - replay else 0)
    scope.launch { started.kxShare(shared.kxLog.count, { src.collect { shared.emit(it) } }, { shared.resetReplayCache() }) }
    return shared
}
fun <T> Flow<T>.stateIn(scope: CoroutineScope, started: SharingStarted, initialValue: T): StateFlow<T> {
    val src = this
    val state = KxState<T>(initialValue)
    scope.launch { started.kxShare(state.counted(), { src.collect { state.put(it) } }, { state.put(initialValue) }) }
    return StateFlow<T>(state)
}
// Waits for the first element, which is the initial value.
suspend fun <T> Flow<T>.kxa1_stateIn(scope: CoroutineScope): StateFlow<T> {
    val src = this
    val made = ArrayList<KxState<T>>()
    val ready = Channel<Int>(1)
    scope.launch {
        try { src.collect { if (made.size == 0) { made.add(KxState<T>(it)); ready.send(0) } else made[0].put(it) } }
        catch (e: Throwable) { ready.close(e); throw e }
        ready.close(NoSuchElementException("Expected at least one element"))
    }
    ready.receive()
    return StateFlow<T>(made[0])
}
"""

/** Apart from [KOTLINX_FLOW]: it needs the sets of the library. */
val KOTLINX_FLOW_SET = """
suspend fun <T> Flow<T>.toSet(): Set<T> = toList().toSet()
"""

/** `kotlinx.coroutines.sync`, on the scheduler of [KOTLINX_COROUTINES]. */
val KOTLINX_SYNC = """
class KxPermitWaiter(val job: Job) { var granted = false }
interface Semaphore {
    val availablePermits: Int
    suspend fun acquire()
    fun tryAcquire(): Boolean
    fun release()
}
class KxSemaphore(val permits: Int, acquired: Int) : Semaphore {
    var free = permits - acquired
    val waiters = ArrayList<KxPermitWaiter>()
    override val availablePermits: Int get() = free
    override fun tryAcquire(): Boolean {
        if (free == 0) return false
        free--
        return true
    }
    override suspend fun acquire() {
        if (tryAcquire()) return
        val w = KxPermitWaiter(KxSched.me())
        waiters.add(w)
        try {
            // Something else may resume the job first (a timer left by an earlier wait that was given up).
            while (!w.granted) kxSuspend()
        } catch (e: Throwable) {
            // Cancelled after the permit was handed over: it goes to the next waiter.
            if (w.granted) release() else waiters.remove(w)
            throw e
        }
    }
    // A permit goes straight to the first waiter, so that nobody can take it before that waiter runs.
    override fun release() {
        if (waiters.size > 0) {
            val w = waiters.removeAt(0)
            w.granted = true
            KxSched.wake(w.job)
            return
        }
        if (free == permits) throw IllegalStateException("The number of released permits cannot be greater than " + permits)
        free++
    }
}
fun Semaphore(permits: Int, acquiredPermits: Int = 0): Semaphore {
    if (permits <= 0) throw IllegalArgumentException("Semaphore should have at least 1 permit, but had " + permits)
    if (acquiredPermits < 0 || acquiredPermits > permits) throw IllegalArgumentException("The number of acquired permits should be in 0.." + permits)
    return KxSemaphore(permits, acquiredPermits)
}
suspend fun <T> Semaphore.withPermit(action: suspend () -> T): T {
    acquire()
    try { return action() } finally { release() }
}
interface Mutex {
    val isLocked: Boolean
    suspend fun lock(owner: Any? = null)
    fun tryLock(owner: Any? = null): Boolean
    fun holdsLock(owner: Any): Boolean
    fun unlock(owner: Any? = null)
}
class KxMutex(locked: Boolean) : Mutex {
    val permit = KxSemaphore(1, if (locked) 1 else 0)
    var holder: Any? = null
    override val isLocked: Boolean get() = permit.free == 0
    // Owners are compared by identity. Strings and numbers have none here: two boxes of one value are the same owner.
    private fun isHolder(owner: Any): Boolean {
        val h = holder
        if (h == null) return false
        return kxSame(h, owner) || ((owner is String || owner is Int || owner is Long || owner is Char) && h == owner)
    }
    private fun checkOwner(owner: Any?) {
        if (owner != null && isLocked && isHolder(owner)) throw IllegalStateException("This mutex is already locked by the specified owner: " + owner)
    }
    override suspend fun lock(owner: Any?) {
        checkOwner(owner)
        permit.acquire()
        holder = owner
    }
    override fun tryLock(owner: Any?): Boolean {
        checkOwner(owner)
        if (!permit.tryAcquire()) return false
        holder = owner
        return true
    }
    override fun holdsLock(owner: Any): Boolean = isLocked && isHolder(owner)
    override fun unlock(owner: Any?) {
        if (!isLocked) throw IllegalStateException("This mutex is not locked")
        if (owner != null && !isHolder(owner)) throw IllegalStateException("This mutex is locked by " + holder + ", but " + owner + " is expected")
        holder = null
        permit.release()
    }
}
fun Mutex(locked: Boolean = false): Mutex = KxMutex(locked)
suspend fun <T> Mutex.withLock(owner: Any? = null, action: suspend () -> T): T {
    lock(owner)
    try { return action() } finally { unlock(owner) }
}
"""

/** `AutoCloseable` and `use`. */
val CLOSEABLE = """
interface AutoCloseable { fun close() }
class KxCloseable(val action: () -> Unit) : AutoCloseable { override fun close() { action() } }
fun AutoCloseable(closeAction: () -> Unit): AutoCloseable = KxCloseable(closeAction)
fun <T : AutoCloseable?, R> T.use(block: (T) -> R): R {
    var failure: Throwable? = null
    try { return block(this) } catch (e: Throwable) { failure = e; throw e } finally {
        val f = failure
        if (this != null) {
            if (f == null) close() else try { close() } catch (e: Throwable) { f.addSuppressed(e) }
        }
    }
}
"""
