package zkotlin

/** Programs with a generator: the loops over sequences of such programs close their iterators (NativeBackend.genFor). */
val SEQUENCE_BUILDER_USE = Regex("""\b(sequence|iterator)\s*(<[^{}()]*>)?\s*\{|\bSequenceScope\b""")

/** Programs that use sequences or implement the iterator interfaces get [SEQUENCES]. */
val SEQUENCES_USE = Regex("""\b(asSequence|sequenceOf|emptySequence|generateSequence|lineSequence|splitToSequence|Sequence|(Mutable)?Iterator|Iterable)\b|\.iterator\(|${SEQUENCE_BUILDER_USE.pattern}""")

/**
 * Lazy sequences. Every operator evaluates its elements in the same order and at the same moment as Kotlin's (`map`
 * calls its function in `next()`, `filter` looks for its next element in `hasNext()`), because the functions passed to
 * them may have side effects.
 *
 * Functions without a lambda that need every element work on the list of the elements.
 */
val SEQUENCES = """
interface Iterator<T> { operator fun next(): T; operator fun hasNext(): Boolean }
interface Iterable<T> { operator fun iterator(): Iterator<T> }
interface Sequence<T> { operator fun iterator(): Iterator<T> }
class KxListIterable<T>(val a: List<T>) : Iterable<T> {
    override fun iterator(): Iterator<T> = KxListIter<T>(a)
    override fun toString(): String = a.toString()
}
class KxFunSeq<T>(val make: () -> Iterator<T>) : Sequence<T> { override fun iterator(): Iterator<T> = make() }
// The iterator of the program may be used after a loop over the sequence: it is not closed.
class KxOwnIter<T>(val s: Iterator<T>) : Iterator<T> { override fun hasNext(): Boolean = s.hasNext(); override fun next(): T = s.next() }
fun <T> Sequence(iterator: () -> Iterator<T>): Sequence<T> = KxFunSeq<T>({ KxOwnIter<T>(iterator()) })

// An iterator of the library. kxClose() is called when a loop over a sequence is left: it ends the generators below.
abstract class KxIter<T> : Iterator<T> { open fun kxClose() {} }
fun <T> kxCloseIter(i: Iterator<T>) { if (i is KxIter<T>) i.kxClose() }

class KxListIter<T>(val a: ArrayList<T>) : Iterator<T> {
    var i = 0
    override fun hasNext(): Boolean = i < a.size
    override fun next(): T { if (i >= a.size) throw NoSuchElementException(null); val x = a.get(i); i++; return x }
}
class KxListSeq<T>(val a: ArrayList<T>) : Sequence<T> { override fun iterator(): Iterator<T> = KxListIter<T>(a) }
fun <T> ArrayList<T>.asSequence(): Sequence<T> = KxListSeq<T>(this)
// Collections that are not lists are copied when the iteration starts.
class KxCopySeq<T>(val copy: () -> ArrayList<T>) : Sequence<T> { override fun iterator(): Iterator<T> = KxListIter<T>(copy()) }
class KxOnceSeq<T>(var source: Iterator<T>?) : Sequence<T> {
    override fun iterator(): Iterator<T> {
        val s = source
        if (s == null) throw IllegalStateException("This sequence can be consumed only once.")
        source = null
        return s
    }
}
fun <T> Iterable<T>.asSequence(): Sequence<T> { val s = this; return KxFunSeq<T>({ s.iterator() }) }
fun <T> Iterator<T>.asSequence(): Sequence<T> = KxOnceSeq<T>(KxOwnIter<T>(this))
fun <T> Sequence<T>.asSequence(): Sequence<T> = this
fun <T> Sequence<T>.constrainOnce(): Sequence<T> { val s = this; var used = false; return KxFunSeq<T>({ if (used) throw IllegalStateException("This sequence can be consumed only once."); used = true; s.iterator() }) }
fun <T> emptySequence(): Sequence<T> = KxListSeq<T>(ArrayList<T>())
fun <T> sequenceOf(vararg xs: T): Sequence<T> = KxListSeq<T>(xs)
class KxIntIter(val last: Int, val step: Int, var at: Long) : Iterator<Int> {
    override fun hasNext(): Boolean = if (step > 0) at <= last.toLong() else at >= last.toLong()
    override fun next(): Int { if (!hasNext()) throw NoSuchElementException(null); val x = at.toInt(); at += step.toLong(); return x }
}
fun IntProgression.asSequence(): Sequence<Int> { val p = this; return KxFunSeq<Int>({ KxIntIter(p.last, p.step, p.first.toLong()) }) }
fun LongProgression.asSequence(): Sequence<Long> { val p = this; return KxCopySeq<Long>({ p.toList() }) }
fun CharProgression.asSequence(): Sequence<Char> { val p = this; return KxCopySeq<Char>({ p.toList() }) }

// An iterator that has to compute the next element to know whether there is one: advance() adds it to `held`.
abstract class KxAhead<T> : KxIter<T>() {
    val held = ArrayList<T>()
    var done = false
    abstract fun advance()
    override fun hasNext(): Boolean {
        if (held.size == 0 && !done) { advance(); if (held.size == 0) done = true }
        return held.size > 0
    }
    override fun next(): T { if (!hasNext()) throw NoSuchElementException(null); return held.removeAt(0) }
}

class KxGenIter<T>(val first: () -> T?, val following: (T) -> T?) : KxAhead<T>() {
    var last: T? = null
    var started = false
    override fun advance() {
        val l = last
        val x = if (!started) first() else following(l!!)
        started = true
        last = x
        if (x != null) held.add(x)
    }
}
fun <T> generateSequence(seed: T?, nextFunction: (T) -> T?): Sequence<T> = KxFunSeq<T>({ KxGenIter<T>({ seed }, nextFunction) })
fun <T> kxGenerateFrom(seedFunction: () -> T?, nextFunction: (T) -> T?): Sequence<T> = KxFunSeq<T>({ KxGenIter<T>(seedFunction, nextFunction) })
fun <T> kxGenerateFromSome(seedFunction: () -> T, nextFunction: (T) -> T?): Sequence<T> = KxFunSeq<T>({ KxGenIter<T>({ seedFunction() }, nextFunction) })
fun <T> kxGenerate(nextFunction: () -> T?): Sequence<T> = KxOnceSeq<T>(KxGenIter<T>(nextFunction, { nextFunction() }))

class KxMapIter<T, R>(val s: Iterator<T>, val f: (T) -> R) : KxIter<R>() {
    override fun kxClose() { kxCloseIter(s) }
    override fun hasNext(): Boolean = s.hasNext()
    override fun next(): R = f(s.next())
}
fun <T, R> Sequence<T>.map(transform: (T) -> R): Sequence<R> { val s = this; return KxFunSeq<R>({ KxMapIter<T, R>(s.iterator(), transform) }) }
class KxMapIndexedIter<T, R>(val s: Iterator<T>, val f: (Int, T) -> R) : KxIter<R>() {
    override fun kxClose() { kxCloseIter(s) }
    var i = 0
    override fun hasNext(): Boolean = s.hasNext()
    override fun next(): R { val k = i; i++; return f(k, s.next()) }
}
fun <T, R> Sequence<T>.mapIndexed(transform: (Int, T) -> R): Sequence<R> { val s = this; return KxFunSeq<R>({ KxMapIndexedIter<T, R>(s.iterator(), transform) }) }
fun <T> Sequence<T>.onEach(action: (T) -> Unit): Sequence<T> = map({ action(it); it })
fun <T> Sequence<T>.onEachIndexed(action: (Int, T) -> Unit): Sequence<T> = mapIndexed({ i, x -> action(i, x); x })

class KxFilterIter<T>(val s: Iterator<T>, val p: (T) -> Boolean) : KxAhead<T>() {
    override fun kxClose() { kxCloseIter(s) }
    override fun advance() { while (s.hasNext()) { val x = s.next(); if (p(x)) { held.add(x); return } } }
}
fun <T> Sequence<T>.filter(predicate: (T) -> Boolean): Sequence<T> { val s = this; return KxFunSeq<T>({ KxFilterIter<T>(s.iterator(), predicate) }) }
fun <T> Sequence<T>.filterNot(predicate: (T) -> Boolean): Sequence<T> { val s = this; return KxFunSeq<T>({ KxFilterIter<T>(s.iterator(), { !predicate(it) }) }) }
class KxFilterIndexedIter<T>(val s: Iterator<T>, val p: (Int, T) -> Boolean) : KxAhead<T>() {
    override fun kxClose() { kxCloseIter(s) }
    var i = 0
    override fun advance() { while (s.hasNext()) { val x = s.next(); val k = i; i++; if (p(k, x)) { held.add(x); return } } }
}
fun <T> Sequence<T>.filterIndexed(predicate: (Int, T) -> Boolean): Sequence<T> { val s = this; return KxFunSeq<T>({ KxFilterIndexedIter<T>(s.iterator(), predicate) }) }
class KxMapNotNullIter<T, R>(val s: Iterator<T>, val f: (T) -> R?) : KxAhead<R>() {
    override fun kxClose() { kxCloseIter(s) }
    override fun advance() { while (s.hasNext()) { val y = f(s.next()); if (y != null) { held.add(y); return } } }
}
fun <T, R> Sequence<T>.mapNotNull(transform: (T) -> R?): Sequence<R> { val s = this; return KxFunSeq<R>({ KxMapNotNullIter<T, R>(s.iterator(), transform) }) }
fun <T> Sequence<T?>.filterNotNull(): Sequence<T> { val s = this; return KxFunSeq<T>({ KxMapNotNullIter<T?, T>(s.iterator(), { it }) }) }

class KxTakeIter<T>(val s: Iterator<T>, var left: Int) : KxIter<T>() {
    override fun kxClose() { kxCloseIter(s) }
    override fun hasNext(): Boolean = left > 0 && s.hasNext()
    override fun next(): T { if (left == 0) throw NoSuchElementException(null); left--; return s.next() }
}
fun kxSeqCount(n: Int) { if (n < 0) throw IllegalArgumentException("Requested element count " + n + " is less than zero.") }
fun <T> Sequence<T>.take(n: Int): Sequence<T> { kxSeqCount(n); val s = this; return if (n == 0) emptySequence<T>() else KxFunSeq<T>({ KxTakeIter<T>(s.iterator(), n) }) }
class KxDropIter<T>(val s: Iterator<T>, var left: Int) : KxIter<T>() {
    override fun kxClose() { kxCloseIter(s) }
    fun skip() { while (left > 0 && s.hasNext()) { s.next(); left-- } }
    override fun hasNext(): Boolean { skip(); return s.hasNext() }
    override fun next(): T { skip(); return s.next() }
}
fun <T> Sequence<T>.drop(n: Int): Sequence<T> { kxSeqCount(n); val s = this; return if (n == 0) s else KxFunSeq<T>({ KxDropIter<T>(s.iterator(), n) }) }
class KxTakeWhileIter<T>(val s: Iterator<T>, val p: (T) -> Boolean) : KxAhead<T>() {
    override fun kxClose() { kxCloseIter(s) }
    override fun advance() { if (s.hasNext()) { val x = s.next(); if (p(x)) held.add(x) } }
}
fun <T> Sequence<T>.takeWhile(predicate: (T) -> Boolean): Sequence<T> { val s = this; return KxFunSeq<T>({ KxTakeWhileIter<T>(s.iterator(), predicate) }) }
class KxDropWhileIter<T>(val s: Iterator<T>, val p: (T) -> Boolean) : KxAhead<T>() {
    override fun kxClose() { kxCloseIter(s) }
    var dropping = true
    override fun advance() {
        while (s.hasNext()) { val x = s.next(); if (!dropping || !p(x)) { dropping = false; held.add(x); return } }
    }
}
fun <T> Sequence<T>.dropWhile(predicate: (T) -> Boolean): Sequence<T> { val s = this; return KxFunSeq<T>({ KxDropWhileIter<T>(s.iterator(), predicate) }) }

class KxDistinctIter<T, K>(val s: Iterator<T>, val key: (T) -> K) : KxAhead<T>() {
    override fun kxClose() { kxCloseIter(s) }
    val seen = HashSet<K>()
    override fun advance() { while (s.hasNext()) { val x = s.next(); if (seen.add(key(x))) { held.add(x); return } } }
}
fun <T, K> Sequence<T>.distinctBy(selector: (T) -> K): Sequence<T> { val s = this; return KxFunSeq<T>({ KxDistinctIter<T, K>(s.iterator(), selector) }) }
fun <T> Sequence<T>.distinct(): Sequence<T> { val s = this; return KxFunSeq<T>({ KxDistinctIter<T, T>(s.iterator(), { it }) }) }

class KxFlatIter<T, R>(val s: Iterator<T>, val f: (T) -> Iterator<R>) : KxIter<R>() {
    override fun kxClose() { val i = inner; if (i != null) kxCloseIter(i); kxCloseIter(s) }
    var inner: Iterator<R>? = null
    override fun hasNext(): Boolean {
        val i = inner
        if (i != null) { if (i.hasNext()) return true; inner = null }
        while (s.hasNext()) { val n = f(s.next()); if (n.hasNext()) { inner = n; return true } }
        return false
    }
    override fun next(): R { if (!hasNext()) throw NoSuchElementException(null); return inner!!.next() }
}
fun <T, R> Sequence<T>.kxFlatMapSeq(transform: (T) -> Sequence<R>): Sequence<R> { val s = this; return KxFunSeq<R>({ KxFlatIter<T, R>(s.iterator(), { transform(it).iterator() }) }) }
fun <T, R> Sequence<T>.kxFlatMapList(transform: (T) -> ArrayList<R>): Sequence<R> { val s = this; return KxFunSeq<R>({ KxFlatIter<T, R>(s.iterator(), { KxListIter<R>(transform(it)) }) }) }
fun <T> Sequence<Sequence<T>>.flatten(): Sequence<T> { val s = this; return KxFunSeq<T>({ KxFlatIter<Sequence<T>, T>(s.iterator(), { it.iterator() }) }) }
fun <T> Sequence<ArrayList<T>>.kxFlattenLists(): Sequence<T> { val s = this; return KxFunSeq<T>({ KxFlatIter<ArrayList<T>, T>(s.iterator(), { KxListIter<T>(it) }) }) }

class KxChainIter<T>(val a: Iterator<T>, val b: () -> Iterator<T>) : KxIter<T>() {
    override fun kxClose() { val i = second; if (i != null) kxCloseIter(i); kxCloseIter(a) }
    var second: Iterator<T>? = null
    override fun hasNext(): Boolean {
        val s = second
        if (s != null) return s.hasNext()
        if (a.hasNext()) return true
        val t = b()
        second = t
        return t.hasNext()
    }
    override fun next(): T { if (!hasNext()) throw NoSuchElementException(null); val s = second; return if (s != null) s.next() else a.next() }
}
fun <T> Sequence<T>.plus(element: T): Sequence<T> { val s = this; return KxFunSeq<T>({ KxChainIter<T>(s.iterator(), { val r = ArrayList<T>(); r.add(element); KxListIter<T>(r) }) }) }
fun <T> Sequence<T>.kxPlusSeq(elements: Sequence<T>): Sequence<T> { val s = this; return KxFunSeq<T>({ KxChainIter<T>(s.iterator(), { elements.iterator() }) }) }
fun <T> Sequence<T>.kxPlusList(elements: ArrayList<T>): Sequence<T> { val s = this; return KxFunSeq<T>({ KxChainIter<T>(s.iterator(), { KxListIter<T>(elements) }) }) }
fun <T> Sequence<T>.minus(element: T): Sequence<T> {
    val s = this
    return KxFunSeq<T>({ var removed = false; KxFilterIter<T>(s.iterator(), { if (!removed && it == element) { removed = true; false } else true }) })
}
fun <T> Sequence<T>.kxMinusSeq(elements: Sequence<T>): Sequence<T> { val s = this; return KxFunSeq<T>({ val rest = elements.toList(); KxFilterIter<T>(s.iterator(), { rest.indexOf(it) < 0 }) }) }
fun <T> Sequence<T>.kxMinusList(elements: ArrayList<T>): Sequence<T> = kxMinusSeq(KxListSeq<T>(elements))
fun <T> Sequence<T>?.orEmpty(): Sequence<T> = if (this == null) emptySequence<T>() else this
class KxIfEmptyIter<T>(val a: Iterator<T>, val other: () -> Sequence<T>) : KxIter<T>() {
    override fun kxClose() { val i = chosen; if (i != null) kxCloseIter(i); kxCloseIter(a) }
    var chosen: Iterator<T>? = null
    fun source(): Iterator<T> {
        val c = chosen
        if (c != null) return c
        val n = if (a.hasNext()) a else other().iterator()
        chosen = n
        return n
    }
    override fun hasNext(): Boolean = source().hasNext()
    override fun next(): T = source().next()
}
fun <T> Sequence<T>.ifEmpty(defaultValue: () -> Sequence<T>): Sequence<T> { val s = this; return KxFunSeq<T>({ KxIfEmptyIter<T>(s.iterator(), defaultValue) }) }

class KxZipIter<XA, XB, R>(val a: Iterator<XA>, val b: Iterator<XB>, val f: (XA, XB) -> R) : KxIter<R>() {
    override fun kxClose() { kxCloseIter(a); kxCloseIter(b) }
    override fun hasNext(): Boolean = a.hasNext() && b.hasNext()
    override fun next(): R { val x = a.next(); return f(x, b.next()) }
}
fun <T, R> Sequence<T>.zip(other: Sequence<R>): Sequence<Pair<T, R>> { val s = this; return KxFunSeq<Pair<T, R>>({ KxZipIter<T, R, Pair<T, R>>(s.iterator(), other.iterator(), { a, b -> Pair<T, R>(a, b) }) }) }
fun <T, R, V> Sequence<T>.kxa2_zip(other: Sequence<R>, transform: (T, R) -> V): Sequence<V> { val s = this; return KxFunSeq<V>({ KxZipIter<T, R, V>(s.iterator(), other.iterator(), transform) }) }
class KxPairsIter<T, R>(val s: Iterator<T>, val f: (T, T) -> R) : KxAhead<R>() {
    override fun kxClose() { kxCloseIter(s) }
    val last = ArrayList<T>()
    override fun advance() {
        if (last.size == 0) { if (!s.hasNext()) return; last.add(s.next()) }
        if (!s.hasNext()) return
        val x = s.next()
        held.add(f(last[0], x))
        last[0] = x
    }
}
fun <T> Sequence<T>.zipWithNext(): Sequence<Pair<T, T>> { val s = this; return KxFunSeq<Pair<T, T>>({ KxPairsIter<T, Pair<T, T>>(s.iterator(), { a, b -> Pair<T, T>(a, b) }) }) }
fun <T, R> Sequence<T>.kxp_zipWithNext(transform: (T, T) -> R): Sequence<R> { val s = this; return KxFunSeq<R>({ KxPairsIter<T, R>(s.iterator(), transform) }) }
fun <T> Sequence<T>.withIndex(): Sequence<IndexedValue<T>> = mapIndexed({ i, x -> IndexedValue<T>(i, x) })

class KxScanIter<T, R>(val s: Iterator<T>, var acc: R, val f: (R, T) -> R) : KxAhead<R>() {
    override fun kxClose() { kxCloseIter(s) }
    var started = false
    override fun advance() {
        if (!started) started = true else if (s.hasNext()) acc = f(acc, s.next()) else return
        held.add(acc)
    }
}
fun <T, R> Sequence<T>.runningFold(initial: R, operation: (R, T) -> R): Sequence<R> { val s = this; return KxFunSeq<R>({ KxScanIter<T, R>(s.iterator(), initial, operation) }) }
fun <T> Sequence<T>.runningReduce(operation: (T, T) -> T): Sequence<T> {
    val s = this
    return KxFunSeq<T>({ val acc = ArrayList<T>(); KxMapIter<T, T>(s.iterator(), { x -> if (acc.size == 0) { acc.add(x) } else { acc[0] = operation(acc[0], x) }; acc[0] }) })
}
fun <T, R> Sequence<T>.scan(initial: R, operation: (R, T) -> R): Sequence<R> = runningFold(initial, operation)

class KxWindowIter<T>(val s: Iterator<T>, val size: Int, val step: Int, val partial: Boolean) : KxAhead<ArrayList<T>>() {
    override fun kxClose() { kxCloseIter(s) }
    var window = ArrayList<T>()
    var skip = 0
    override fun advance() {
        while (skip > 0 && window.size > 0) { window.removeAt(0); skip-- }
        while (window.size < size && s.hasNext()) {
            val x = s.next()
            if (skip > 0) skip-- else window.add(x)
        }
        if (window.size == 0 || (window.size < size && !partial)) return
        val r = ArrayList<T>()
        for (x in window) r.add(x)
        held.add(r)
        skip = step
    }
}
fun <T> Sequence<T>.windowed(size: Int, step: Int = 1, partialWindows: Boolean = false): Sequence<ArrayList<T>> {
    if (size <= 0 || step <= 0) throw IllegalArgumentException(if (size != step) "Both size " + size + " and step " + step + " must be greater than zero." else "size " + size + " must be greater than zero.")
    val s = this
    return KxFunSeq<ArrayList<T>>({ KxWindowIter<T>(s.iterator(), size, step, partialWindows) })
}
fun <T> Sequence<T>.chunked(size: Int): Sequence<ArrayList<T>> = windowed(size, size, true)

fun <T> Sequence<T>.toList(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); return r }
fun <T> Sequence<T>.toMutableList(): ArrayList<T> = toList()
fun <T> Sequence<T>.toSet(): HashSet<T> { val r = HashSet<T>(); for (x in this) r.add(x); return r }
fun <T> Sequence<T>.toMutableSet(): HashSet<T> = toSet()
fun <T> Sequence<T>.toHashSet(): HashSet<T> = toSet()
fun <T> Sequence<T>.sorted(): Sequence<T> { val s = this; return KxCopySeq<T>({ s.toList().sorted() }) }
fun <T> Sequence<T>.sortedDescending(): Sequence<T> { val s = this; return KxCopySeq<T>({ s.toList().sortedDescending() }) }
fun <T, K> Sequence<T>.sortedBy(selector: (T) -> K): Sequence<T> { val s = this; return KxCopySeq<T>({ s.toList().sortedBy(selector) }) }
fun <T, K> Sequence<T>.sortedByDescending(selector: (T) -> K): Sequence<T> { val s = this; return KxCopySeq<T>({ s.toList().sortedByDescending(selector) }) }

fun <T> Sequence<T>.forEach(action: (T) -> Unit) { for (x in this) action(x) }
fun <T> Sequence<T>.forEachIndexed(action: (Int, T) -> Unit) { var i = 0; for (x in this) { action(i, x); i++ } }
fun <T> Sequence<T>.count(): Int { var n = 0; for (x in this) n++; return n }
fun <T> Sequence<T>.kxp_count(predicate: (T) -> Boolean): Int { var n = 0; for (x in this) if (predicate(x)) n++; return n }
fun <T> Sequence<T>.any(): Boolean { for (x in this) return true; return false }
fun <T> Sequence<T>.kxp_any(predicate: (T) -> Boolean): Boolean { for (x in this) if (predicate(x)) return true; return false }
fun <T> Sequence<T>.none(): Boolean { for (x in this) return false; return true }
fun <T> Sequence<T>.kxp_none(predicate: (T) -> Boolean): Boolean { for (x in this) if (predicate(x)) return false; return true }
fun <T> Sequence<T>.all(predicate: (T) -> Boolean): Boolean { for (x in this) if (!predicate(x)) return false; return true }
fun <T> Sequence<T>.contains(element: T): Boolean { for (x in this) if (x == element) return true; return false }
fun <T> Sequence<T>.indexOf(element: T): Int { var i = 0; for (x in this) { if (x == element) return i; i++ }; return -1 }
fun <T> Sequence<T>.indexOfFirst(predicate: (T) -> Boolean): Int { var i = 0; for (x in this) { if (predicate(x)) return i; i++ }; return -1 }
fun <T> Sequence<T>.indexOfLast(predicate: (T) -> Boolean): Int { var i = 0; var r = -1; for (x in this) { if (predicate(x)) r = i; i++ }; return r }
fun <T> Sequence<T>.first(): T { for (x in this) return x; throw NoSuchElementException("Sequence is empty.") }
fun <T> Sequence<T>.kxp_first(predicate: (T) -> Boolean): T { for (x in this) if (predicate(x)) return x; throw NoSuchElementException("Sequence contains no element matching the predicate.") }
fun <T> Sequence<T>.firstOrNull(): T? { for (x in this) return x; return null }
fun <T> Sequence<T>.kxp_firstOrNull(predicate: (T) -> Boolean): T? { for (x in this) if (predicate(x)) return x; return null }
fun <T> Sequence<T>.find(predicate: (T) -> Boolean): T? { for (x in this) if (predicate(x)) return x; return null }
fun <T> Sequence<T>.last(): T { val r = toList(); if (r.size == 0) throw NoSuchElementException("Sequence is empty."); return r.get(r.size - 1) }
fun <T> Sequence<T>.kxp_last(predicate: (T) -> Boolean): T { val r = filter(predicate).toList(); if (r.size == 0) throw NoSuchElementException("Sequence contains no element matching the predicate."); return r.get(r.size - 1) }
fun <T> Sequence<T>.lastOrNull(): T? { val r = toList(); return if (r.size == 0) null else r.get(r.size - 1) }
fun <T> Sequence<T>.kxp_lastOrNull(predicate: (T) -> Boolean): T? { val r = filter(predicate).toList(); return if (r.size == 0) null else r.get(r.size - 1) }
fun <T> Sequence<T>.elementAtOrNull(index: Int): T? { if (index < 0) return null; var i = 0; for (x in this) { if (i == index) return x; i++ }; return null }
fun <T> Sequence<T>.elementAt(index: Int): T {
    if (index >= 0) { var i = 0; for (x in this) { if (i == index) return x; i++ } }
    throw IndexOutOfBoundsException("Sequence doesn't contain element at index " + index + ".")
}
fun <T> Sequence<T>.single(): T {
    val r = ArrayList<T>()
    for (x in this) { if (r.size > 0) throw IllegalArgumentException("Sequence has more than one element."); r.add(x) }
    if (r.size == 0) throw NoSuchElementException("Sequence is empty.")
    return r.get(0)
}
fun <T> Sequence<T>.singleOrNull(): T? { val r = ArrayList<T>(); for (x in this) { if (r.size > 0) return null; r.add(x) }; return if (r.size == 0) null else r.get(0) }
fun <T, R> Sequence<T>.fold(initial: R, operation: (R, T) -> R): R { var a = initial; for (x in this) a = operation(a, x); return a }
fun <T, R> Sequence<T>.foldIndexed(initial: R, operation: (Int, R, T) -> R): R { var a = initial; var i = 0; for (x in this) { a = operation(i, a, x); i++ }; return a }
fun <T> Sequence<T>.reduce(operation: (T, T) -> T): T {
    val r = ArrayList<T>()
    for (x in this) if (r.size == 0) { r.add(x) } else { r[0] = operation(r[0], x) }
    if (r.size == 0) throw UnsupportedOperationException("Empty sequence can't be reduced.")
    return r.get(0)
}
fun <T> Sequence<T>.reduceOrNull(operation: (T, T) -> T): T? {
    val r = ArrayList<T>()
    for (x in this) if (r.size == 0) { r.add(x) } else { r[0] = operation(r[0], x) }
    return if (r.size == 0) null else r.get(0)
}
fun <T, K> Sequence<T>.maxByOrNull(selector: (T) -> K): T? {
    val i = iterator()
    if (!i.hasNext()) return null
    var r = i.next()
    if (!i.hasNext()) return r
    var m = selector(r)
    while (i.hasNext()) { val x = i.next(); val k = selector(x); if (k > m) { r = x; m = k } }
    return r
}
fun <T, K> Sequence<T>.maxBy(selector: (T) -> K): T { val r = ArrayList<T>(); for (x in this) r.add(x); if (r.size == 0) throw NoSuchElementException(); return r.asSequence().maxByOrNull(selector)!! }
fun <T, K> Sequence<T>.minByOrNull(selector: (T) -> K): T? {
    val i = iterator()
    if (!i.hasNext()) return null
    var r = i.next()
    if (!i.hasNext()) return r
    var m = selector(r)
    while (i.hasNext()) { val x = i.next(); val k = selector(x); if (k < m) { r = x; m = k } }
    return r
}
fun <T, K> Sequence<T>.minBy(selector: (T) -> K): T { val r = ArrayList<T>(); for (x in this) r.add(x); if (r.size == 0) throw NoSuchElementException(); return r.asSequence().minByOrNull(selector)!! }
fun <T> Sequence<T>.joinToString(separator: String = ", ", prefix: String = "", postfix: String = "", limit: Int = -1, truncated: String = "..."): String = toList().joinToString(separator, prefix, postfix, limit, truncated)
fun <T> Sequence<T>.kxp_joinToString(separator: String = ", ", prefix: String = "", postfix: String = "", limit: Int = -1, truncated: String = "...", transform: (T) -> String): String {
    val r = ArrayList<String>()
    var n = 0
    // One element past the limit is taken, to know that something was left out.
    for (x in this) { n++; if (limit >= 0 && n > limit) { r.add(truncated); break }; r.add(transform(x)) }
    return prefix + r.joinToString(separator) + postfix
}
fun <T, K> Sequence<T>.groupBy(keySelector: (T) -> K): HashMap<K, ArrayList<T>> {
    val m = HashMap<K, ArrayList<T>>()
    for (x in this) { val k = keySelector(x); var l = m.get(k); if (l == null) { l = ArrayList<T>(); m.put(k, l) }; l!!.add(x) }
    return m
}
fun <T, K, V> Sequence<T>.kxa2_groupBy(keySelector: (T) -> K, valueTransform: (T) -> V): HashMap<K, ArrayList<V>> {
    val m = HashMap<K, ArrayList<V>>()
    for (x in this) { val k = keySelector(x); var l = m.get(k); if (l == null) { l = ArrayList<V>(); m.put(k, l) }; l!!.add(valueTransform(x)) }
    return m
}
fun <T, K, V> Sequence<T>.kxa2_associateBy(keySelector: (T) -> K, valueTransform: (T) -> V): HashMap<K, V> { val m = HashMap<K, V>(); for (x in this) m.put(keySelector(x), valueTransform(x)); return m }
fun <T, K> Sequence<T>.associateBy(keySelector: (T) -> K): HashMap<K, T> { val m = HashMap<K, T>(); for (x in this) m.put(keySelector(x), x); return m }
fun <T, V> Sequence<T>.associateWith(valueSelector: (T) -> V): HashMap<T, V> { val m = HashMap<T, V>(); for (x in this) m.put(x, valueSelector(x)); return m }
fun <T, K, V> Sequence<T>.associate(transform: (T) -> Pair<K, V>): HashMap<K, V> { val m = HashMap<K, V>(); for (x in this) { val p = transform(x); m.put(p.first, p.second) }; return m }
fun <K, V> Sequence<Pair<K, V>>.toMap(): HashMap<K, V> { val m = HashMap<K, V>(); for (p in this) m.put(p.first, p.second); return m }
fun <T, R> Sequence<Pair<T, R>>.unzip(): Pair<ArrayList<T>, ArrayList<R>> { val a = ArrayList<T>(); val b = ArrayList<R>(); for (p in this) { a.add(p.first); b.add(p.second) }; return Pair<ArrayList<T>, ArrayList<R>>(a, b) }
fun <T> Sequence<T>.partition(predicate: (T) -> Boolean): Pair<ArrayList<T>, ArrayList<T>> {
    val a = ArrayList<T>()
    val b = ArrayList<T>()
    for (x in this) if (predicate(x)) a.add(x) else b.add(x)
    return Pair<ArrayList<T>, ArrayList<T>>(a, b)
}
"""

/** Thrown into a generator that nobody resumes any more to release what its frame holds; see NativeBackend.genTry. */
const val ABANDONED = "KxAbandoned"

/**
 * `sequence { yield(x) }` and `iterator { yield(x) }`: the block is a coroutine that every request for an element resumes.
 *
 * Kotlin leaves an unfinished generator to the garbage collector. The frame of a coroutine is not an object of the
 * collector here, so a generator is ended when the loop over it is left: `yield` throws [ABANDONED], which no `catch` or
 * `finally` of the program sees. The frame of a generator that the program drives by hand and leaves unfinished stays.
 */
val SEQUENCE_BUILDER = """
class $ABANDONED(message: String?) : Throwable(message, null)
class SequenceScope<T>(val slot: ArrayList<T>) {
    var closed = false
    suspend fun yield(value: T) { slot.add(value); kxCoSuspend(); if (closed) throw $ABANDONED(null) }
    suspend fun yieldAll(elements: Sequence<T>) { for (x in elements) yield(x) }
    suspend fun kxYieldAllList(elements: ArrayList<T>) { for (x in elements) yield(x) }
    suspend fun kxYieldAllIter(elements: Iterator<T>) { while (elements.hasNext()) yield(elements.next()) }
}
class KxBuilderIter<T>(val block: suspend SequenceScope<T>.() -> Unit) : KxAhead<T>() {
    val scope = SequenceScope<T>(held)
    var handle = 0L
    var body: suspend () -> Unit = {}
    var failure: Throwable? = null
    // The body refers to this iterator: a cycle that lasts while the generator is suspended.
    fun resume() {
        if (kxCoResume(handle)) { kxCoDestroy(handle); handle = 0L; done = true; body = {} }
    }
    override fun advance() {
        if (handle == 0L) {
            body = { try { block(scope) } catch (e: $ABANDONED) {} catch (e: Throwable) { failure = e } }
            handle = kxCoStart(body)
        }
        resume()
        val f = failure
        if (f != null) { failure = null; throw f }
    }
    override fun kxClose() { if (handle != 0L) { scope.closed = true; resume() } }
}
fun <T> sequence(block: suspend SequenceScope<T>.() -> Unit): Sequence<T> = KxFunSeq<T>({ KxBuilderIter<T>(block) })
fun <T> iterator(block: suspend SequenceScope<T>.() -> Unit): Iterator<T> = KxBuilderIter<T>(block)
"""

/** `asSequence()` and `iterator()` of the other collections, which need the library parts of those. */
val SEQUENCE_SOURCES = """
fun String.iterator(): Iterator<Char> = KxListIter<Char>(toList())
fun IntProgression.iterator(): Iterator<Int> = asSequence().iterator()
fun LongProgression.iterator(): Iterator<Long> = asSequence().iterator()
fun CharProgression.iterator(): Iterator<Char> = asSequence().iterator()
fun <K, V> HashMap<K, V>.iterator(): Iterator<MapEntry__<K, V>> = KxListIter<MapEntry__<K, V>>(kxEntries())
fun String.lineSequence(): Sequence<String> = KxListSeq<String>(lines())
fun String.splitToSequence(delimiter: String): Sequence<String> = KxListSeq<String>(split(delimiter))
"""

/** `sortedWith` for programs with comparators. */
val SEQUENCE_SORTED_WITH = """
fun <T> Sequence<T>.sortedWith(comparator: Comparator<T>): Sequence<T> { val s = this; return KxCopySeq<T>({ s.toList().sortedWith(comparator) }) }
"""

/** Functions of sequences that need all elements and call no function of the program: they are those of the list. */
val SEQUENCE_AS_LIST = setOf("sum", "average", "min", "max", "minOrNull", "maxOrNull")

/** `maxOf { f(it) }` is `map { f(it) }.max()`. */
val SEQUENCE_OF_MAPPED = mapOf("sumOf" to "sum", "maxOf" to "max", "minOf" to "min", "maxOfOrNull" to "maxOrNull", "minOfOrNull" to "minOrNull")

private val ARRAY_ITERATOR = Regex("""class (\w+)ArrayIterator\(val a: \w+\) \{ var i = 0; fun hasNext(.*?); fun next""")

/** The library [source] with the iterators of its collections as implementations of the interface `Iterator<T>`. */
fun withIterators(source: String): String = source
    .replace("fun <T> ArrayList<T>.iterator(): ListIterator__<T> = ListIterator__(this)", "fun <T> ArrayList<T>.iterator(): Iterator<T> = KxListIter<T>(this)")
    .replace(ARRAY_ITERATOR) { m -> "class ${m.groupValues[1]}ArrayIterator(val a: ${m.groupValues[1]}Array) : Iterator<${m.groupValues[1]}> { var i = 0; override fun hasNext${m.groupValues[2]}; override fun next" }
