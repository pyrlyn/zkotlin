package zkotlin

/**
 * Library code written in ZKotlin compiler itself, merged into a program that uses it: ranges and progressions as values
 * (`IntRange`, `IntProgression`, `LongRange`, `LongProgression`, `CharRange`, `CharProgression`).
 * Range operators outside a `for` header call the `kt_*` functions; `for` over a progression value iterates its fields.
 */
private val INT_PROGRESSION = """
fun kt_modI(a: Int, b: Int): Int { val m = a % b; return if (m >= 0) m else m + b }
fun kt_lastI(start: Int, end: Int, step: Int): Int {
    if (step > 0) {
        if (start >= end) return end
        return end - kt_modI(kt_modI(end, step) - kt_modI(start, step), step)
    }
    if (start <= end) return end
    return end + kt_modI(kt_modI(start, 0 - step) - kt_modI(end, 0 - step), 0 - step)
}
open class IntProgression(val first: Int, val last: Int, val step: Int) {
    fun isEmpty(): Boolean = if (step > 0) first > last else first < last
    fun contains(x: Int): Boolean {
        if (isEmpty()) return false
        if (step > 0) { if (x < first || x > last) return false } else { if (x > first || x < last) return false }
        return (x.toLong() - first.toLong()) % step.toLong() == 0L
    }
    override fun toString(): String = if (step > 0) "" + first + ".." + last + " step " + step else "" + first + " downTo " + last + " step " + (0 - step)
    fun reversed(): IntProgression = IntProgression(last, first, 0 - step)
    fun count(): Int {
        if (isEmpty()) return 0
        if (step > 0) return ((last.toLong() - first.toLong()) / step.toLong() + 1L).toInt()
        return ((first.toLong() - last.toLong()) / (0L - step.toLong()) + 1L).toInt()
    }
    fun toList(): List<Int> {
        val r = ArrayList<Int>()
        for (x in this) r.add(x)
        return r
    }
}
class IntRange(start: Int, endInclusive: Int) : IntProgression(start, endInclusive, 1) {
    val start: Int = start
    val endInclusive: Int = endInclusive
    override fun toString(): String = "" + first + ".." + last
}
fun kt_rangeToI(a: Int, b: Int): IntRange = IntRange(a, b)
fun kt_untilI(a: Int, b: Int): IntRange = if (b == -2147483647 - 1) IntRange(1, 0) else IntRange(a, b - 1)
fun kt_downToI(a: Int, b: Int): IntProgression = IntProgression(a, b, -1)
fun kt_stepI(p: IntProgression, n: Int): IntProgression {
    if (n <= 0) throw IllegalArgumentException("Step must be positive, was: " + n + ".")
    val s = if (p.step > 0) n else 0 - n
    return IntProgression(p.first, kt_lastI(p.first, p.last, s), s)
}
"""

private val LONG_PROGRESSION = """
fun kt_modL(a: Long, b: Long): Long { val m = a % b; return if (m >= 0L) m else m + b }
fun kt_lastL(start: Long, end: Long, step: Long): Long {
    if (step > 0L) {
        if (start >= end) return end
        return end - kt_modL(kt_modL(end, step) - kt_modL(start, step), step)
    }
    if (start <= end) return end
    return end + kt_modL(kt_modL(start, 0L - step) - kt_modL(end, 0L - step), 0L - step)
}
open class LongProgression(val first: Long, val last: Long, val step: Long) {
    fun isEmpty(): Boolean = if (step > 0L) first > last else first < last
    fun contains(x: Long): Boolean {
        if (isEmpty()) return false
        if (step > 0L) { if (x < first || x > last) return false } else { if (x > first || x < last) return false }
        return (x - first) % step == 0L
    }
    override fun toString(): String = if (step > 0L) "" + first + ".." + last + " step " + step else "" + first + " downTo " + last + " step " + (0L - step)
    fun reversed(): LongProgression = LongProgression(last, first, 0L - step)
    fun count(): Int {
        if (isEmpty()) return 0
        if (step > 0L) return ((last - first) / step + 1L).toInt()
        return ((first - last) / (0L - step) + 1L).toInt()
    }
    fun toList(): List<Long> {
        // Not a `for` loop: the iterator that sequences add goes through this list.
        val r = ArrayList<Long>(); var x = first
        if (!isEmpty()) while (true) { r.add(x); if (x == last) break; x = x + step }
        return r
    }
}
class LongRange(start: Long, endInclusive: Long) : LongProgression(start, endInclusive, 1L) {
    val start: Long = start
    val endInclusive: Long = endInclusive
    override fun toString(): String = "" + first + ".." + last
}
fun kt_rangeToL(a: Long, b: Long): LongRange = LongRange(a, b)
fun kt_untilL(a: Long, b: Long): LongRange = if (b == -9223372036854775807L - 1L) LongRange(1L, 0L) else LongRange(a, b - 1L)
fun kt_downToL(a: Long, b: Long): LongProgression = LongProgression(a, b, -1L)
fun kt_stepL(p: LongProgression, n: Long): LongProgression {
    if (n <= 0L) throw IllegalArgumentException("Step must be positive, was: " + n + ".")
    val s = if (p.step > 0L) n else 0L - n
    return LongProgression(p.first, kt_lastL(p.first, p.last, s), s)
}
"""

private val CHAR_PROGRESSION = """
open class CharProgression(val first: Char, val last: Char, val step: Int) {
    fun isEmpty(): Boolean = if (step > 0) first > last else first < last
    fun contains(x: Char): Boolean {
        if (isEmpty()) return false
        if (step > 0) { if (x < first || x > last) return false } else { if (x > first || x < last) return false }
        return (x - first) % step == 0
    }
    override fun toString(): String = if (step > 0) "" + first + ".." + last + " step " + step else "" + first + " downTo " + last + " step " + (0 - step)
    fun reversed(): CharProgression = CharProgression(last, first, 0 - step)
    fun count(): Int {
        if (isEmpty()) return 0
        if (step > 0) return (last - first) / step + 1
        return (first - last) / (0 - step) + 1
    }
    fun toList(): List<Char> {
        // Not a `for` loop: the iterator that sequences add goes through this list.
        val r = ArrayList<Char>(); var x = first
        if (!isEmpty()) while (true) { r.add(x); if (x == last) break; x = x + step }
        return r
    }
}
class CharRange(start: Char, endInclusive: Char) : CharProgression(start, endInclusive, 1) {
    val start: Char = start
    val endInclusive: Char = endInclusive
    override fun toString(): String = "" + first + ".." + last
}
fun kt_rangeToC(a: Char, b: Char): CharRange = CharRange(a, b)
fun kt_untilC(a: Char, b: Char): CharRange = if (b.code == 0) CharRange(1.toChar(), 0.toChar()) else CharRange(a, b - 1)
fun kt_downToC(a: Char, b: Char): CharProgression = CharProgression(a, b, -1)
fun kt_stepC(p: CharProgression, n: Int): CharProgression {
    if (n <= 0) throw IllegalArgumentException("Step must be positive, was: " + n + ".")
    val s = if (p.step > 0) n else 0 - n
    return CharProgression(p.first, kt_lastI(p.first.code, p.last.code, s).toChar(), s)
}
"""

private val UNSIGNED_PROGRESSION = """
fun kt_diffU(a: UInt, b: UInt, c: UInt): UInt { val ac = a % c; val bc = b % c; return if (ac >= bc) ac - bc else ac - bc + c }
fun kt_lastU(start: UInt, end: UInt, step: Int): UInt {
    if (step > 0) { if (start >= end) return end; return end - kt_diffU(end, start, step.toUInt()) }
    if (start <= end) return end
    return end + kt_diffU(start, end, (0 - step).toUInt())
}
open class UIntProgression(val first: UInt, val last: UInt, val step: Int) {
    fun isEmpty(): Boolean = if (step > 0) first > last else first < last
    fun contains(x: UInt): Boolean {
        if (isEmpty()) return false
        if (step > 0) { if (x < first || x > last) return false; return (x - first) % step.toUInt() == 0u }
        if (x > first || x < last) return false
        return (first - x) % (0 - step).toUInt() == 0u
    }
    override fun toString(): String = if (step > 0) "" + first + ".." + last + " step " + step else "" + first + " downTo " + last + " step " + (0 - step)
    fun reversed(): UIntProgression = UIntProgression(last, first, 0 - step)
    fun count(): Int {
        if (isEmpty()) return 0
        if (step > 0) return ((last - first) / step.toUInt() + 1u).toInt()
        return ((first - last) / (0 - step).toUInt() + 1u).toInt()
    }
    fun toList(): List<UInt> {
        val r = ArrayList<UInt>()
        for (x in this) r.add(x)
        return r
    }
}
class UIntRange(start: UInt, endInclusive: UInt) : UIntProgression(start, endInclusive, 1) {
    val start: UInt = start
    val endInclusive: UInt = endInclusive
    override fun toString(): String = "" + first + ".." + last
}
fun kt_rangeToU(a: UInt, b: UInt): UIntRange = UIntRange(a, b)
fun kt_untilU(a: UInt, b: UInt): UIntRange = if (b == 0u) UIntRange(1u, 0u) else UIntRange(a, b - 1u)
fun kt_downToU(a: UInt, b: UInt): UIntProgression = UIntProgression(a, b, 0 - 1)
fun kt_stepU(p: UIntProgression, n: Int): UIntProgression {
    if (n <= 0) throw IllegalArgumentException("Step must be positive, was: " + n + ".")
    val s = if (p.step > 0) n else 0 - n
    return UIntProgression(p.first, kt_lastU(p.first, p.last, s), s)
}

fun kt_diffUL(a: ULong, b: ULong, c: ULong): ULong { val ac = a % c; val bc = b % c; return if (ac >= bc) ac - bc else ac - bc + c }
fun kt_lastUL(start: ULong, end: ULong, step: Long): ULong {
    if (step > 0L) { if (start >= end) return end; return end - kt_diffUL(end, start, step.toULong()) }
    if (start <= end) return end
    return end + kt_diffUL(start, end, (0L - step).toULong())
}
open class ULongProgression(val first: ULong, val last: ULong, val step: Long) {
    fun isEmpty(): Boolean = if (step > 0L) first > last else first < last
    fun contains(x: ULong): Boolean {
        if (isEmpty()) return false
        if (step > 0L) { if (x < first || x > last) return false; return (x - first) % step.toULong() == 0uL }
        if (x > first || x < last) return false
        return (first - x) % (0L - step).toULong() == 0uL
    }
    override fun toString(): String = if (step > 0L) "" + first + ".." + last + " step " + step else "" + first + " downTo " + last + " step " + (0L - step)
    fun reversed(): ULongProgression = ULongProgression(last, first, 0L - step)
    fun count(): Int {
        if (isEmpty()) return 0
        if (step > 0L) return ((last - first) / step.toULong() + 1uL).toInt()
        return ((first - last) / (0L - step).toULong() + 1uL).toInt()
    }
    fun toList(): List<ULong> {
        val r = ArrayList<ULong>()
        for (x in this) r.add(x)
        return r
    }
}
class ULongRange(start: ULong, endInclusive: ULong) : ULongProgression(start, endInclusive, 1L) {
    val start: ULong = start
    val endInclusive: ULong = endInclusive
    override fun toString(): String = "" + first + ".." + last
}
fun kt_rangeToUL(a: ULong, b: ULong): ULongRange = ULongRange(a, b)
fun kt_untilUL(a: ULong, b: ULong): ULongRange = if (b == 0uL) ULongRange(1uL, 0uL) else ULongRange(a, b - 1uL)
fun kt_downToUL(a: ULong, b: ULong): ULongProgression = ULongProgression(a, b, 0L - 1L)
fun kt_stepUL(p: ULongProgression, n: Long): ULongProgression {
    if (n <= 0L) throw IllegalArgumentException("Step must be positive, was: " + n + ".")
    val s = if (p.step > 0L) n else 0L - n
    return ULongProgression(p.first, kt_lastUL(p.first, p.last, s), s)
}
"""

/** Standard exception classes; a missing message or cause is passed as null. */
private val EXCEPTION_CLASSES = """
open class Throwable(val message: String?, val cause: Throwable? = null)
open class Exception(message: String?, cause: Throwable? = null) : Throwable(message, cause)
open class Error(message: String?, cause: Throwable? = null) : Throwable(message, cause)
open class RuntimeException(message: String?, cause: Throwable? = null) : Exception(message, cause)
open class IllegalStateException(message: String?, cause: Throwable? = null) : RuntimeException(message, cause)
open class IllegalArgumentException(message: String?, cause: Throwable? = null) : RuntimeException(message, cause)
open class UnsupportedOperationException(message: String?, cause: Throwable? = null) : RuntimeException(message, cause)
open class ArithmeticException(message: String?) : RuntimeException(message)
open class IndexOutOfBoundsException(message: String?) : RuntimeException(message)
open class ArrayIndexOutOfBoundsException(message: String?) : IndexOutOfBoundsException(message)
open class NoSuchElementException(message: String?) : RuntimeException(message)
open class UninitializedPropertyAccessException(message: String?) : RuntimeException(message)
open class NullPointerException(message: String?) : RuntimeException(message)
open class ClassCastException(message: String?) : RuntimeException(message)
open class NumberFormatException(message: String?) : IllegalArgumentException(message)
open class ConcurrentModificationException(message: String?, cause: Throwable? = null) : RuntimeException(message, cause)
open class AssertionError(message: String?, cause: Throwable? = null) : Error(message, cause)
open class NotImplementedError(message: String?) : Error(message)
"""

private val SUPPRESSED_USE = Regex("""\b(addSuppressed|suppressedExceptions|AutoCloseable)\b""")

/**
 * [EXCEPTION_CLASSES]; exceptions only have a place for suppressed ones in programs that use them. `kxExcName` gives the
 * name of the object's own class. The dotnet target keeps exceptions as records of the runtime, without methods.
 */
private fun exceptionClasses(src: String): String {
    val head = "open class Throwable(val message: String?, val cause: Throwable? = null)"
    val text = if (compilationContext.clrExceptions) "" else """
    override fun toString(): String {
        val m = message
        return if (m == null) kxExcName(this) else kxExcName(this) + ": " + m
    }"""
    val suppressed = if (!SUPPRESSED_USE.containsMatchIn(src)) "" else """
    private var suppressed: ArrayList<Throwable>? = null
    val suppressedExceptions: List<Throwable> get() {
        val r = ArrayList<Throwable>()
        val s = suppressed
        if (s != null) for (e in s) r.add(e)
        return r
    }
    fun addSuppressed(exception: Throwable) {
        if (exception === this) return
        val s = suppressed ?: ArrayList<Throwable>()
        s.add(exception)
        suppressed = s
    }"""
    return if (text.isEmpty() && suppressed.isEmpty()) EXCEPTION_CLASSES else EXCEPTION_CLASSES.replace(head, "$head {$text$suppressed\n}")
}

/** Exception class names declared by the prelude (constructors may omit the message). */
val PRELUDE_EXCEPTIONS = setOf("Throwable", "Exception", "Error", "RuntimeException", "IllegalStateException", "IllegalArgumentException", "UnsupportedOperationException", "ArithmeticException", "IndexOutOfBoundsException", "ArrayIndexOutOfBoundsException", "NoSuchElementException", "NullPointerException", "ClassCastException", "NumberFormatException", "ConcurrentModificationException", "AssertionError", "NotImplementedError")

/** Progression class name -> element kind suffix of its `kt_*` functions (I, L, C). */
val PROGRESSIONS = mapOf("UIntProgression" to "U", "UIntRange" to "U", "ULongProgression" to "UL", "ULongRange" to "UL", "IntProgression" to "I", "IntRange" to "I", "LongProgression" to "L", "LongRange" to "L",
    "CharProgression" to "C", "CharRange" to "C")

private val UNSIGNED_USE = Regex("""\bU(Int|Long)\b|\d[uU]""")
private val RANGE_USE = Regex("""\.\.|\brangeTo\b|\buntil\b|\bdownTo\b|\bstep\b|Range\b|Progression\b""")

// A class extending a standard exception (`class E : Throwable("m")`) needs the prelude classes too.
private val EXC_USE = Regex("""\btry\b|\bassertFails|[:<,]\s*(Throwable|Exception|Error)\b|:\s*(Throwable|Exception|Error|[A-Z]\w*(Exception|Error))\s*\(|[=(,>{]\s*(Throwable|[A-Z]\w*(Exception|Error))\b""")

/**
 * Merges the prelude into [p] when the source may use it. Exception classes are included for programs with
 * `try` (or `assertFailsWith`); their presence switches the backend to catchable exceptions.
 *
 * Library functions that only throw must not ask for them: a check after every call would more than double the code of
 * programs that catch nothing. So they write `throw E(message)` with a standard exception, which the backend can
 * also compile without the classes, and never hold an exception in a value.
 */
/** `Result<T>`: a success value or a failure exception (a class, not an inline value class). */
const val RESULT = """
class Result<T>(val value__: T?, val exc__: Throwable?) {
    val isSuccess: Boolean get() = exc__ == null
    val isFailure: Boolean get() = exc__ != null
    fun getOrNull(): T? = if (exc__ == null) value__ else null
    fun exceptionOrNull(): Throwable? = exc__
    fun failure__(): Throwable = exc__!!
    fun getOrThrow(): T { val e = exc__; if (e != null) throw e; return value__ as T }
    fun getOrDefault(defaultValue: T): T = if (exc__ == null) value__ as T else defaultValue
    fun <R> fold(onSuccess: (T) -> R, onFailure: (Throwable) -> R): R { val e = exc__; return if (e == null) onSuccess(value__ as T) else onFailure(e) }
    fun getOrElse(onFailure: (Throwable) -> T): T { val e = exc__; return if (e == null) value__ as T else onFailure(e) }
    fun onSuccess(action: (T) -> Unit): Result<T> { if (exc__ == null) action(value__ as T); return this }
    fun onFailure(action: (Throwable) -> Unit): Result<T> { val e = exc__; if (e != null) action(e); return this }
    fun <R> map(transform: (T) -> R): Result<R> { val e = exc__; return if (e == null) Result<R>(transform(value__ as T), null) else Result<R>(null, e) }
    fun <R> mapCatching(transform: (T) -> R): Result<R> {
        val e = exc__; if (e != null) return Result<R>(null, e)
        try { return Result<R>(transform(value__ as T), null) } catch (x: Throwable) { return Result<R>(null, x) }
    }
    fun recover(transform: (Throwable) -> T): Result<T> { val e = exc__; return if (e == null) this else Result<T>(transform(e), null) }
    fun recoverCatching(transform: (Throwable) -> T): Result<T> {
        val e = exc__; if (e == null) return this
        try { return Result<T>(transform(e), null) } catch (x: Throwable) { return Result<T>(null, x) }
    }
    override fun toString(): String = if (exc__ == null) "Success(" + value__ + ")" else "Failure(" + exc__ + ")"
    override fun equals(other: Any?): Boolean = other is Result<*> && other.toString() == toString()
    override fun hashCode(): Int = toString().hashCode()
    companion object {
        fun <T> success(value: T): Result<T> = Result<T>(value, null)
        fun <T> failure(exception: Throwable): Result<T> = Result<T>(null, exception)
    }
}
fun <T> success__(value: T): Result<T> = Result<T>(value, null)
fun <T> runCatching(block: () -> T): Result<T> {
    try { return Result<T>(block(), null) } catch (e: Throwable) { return Result<T>(null, e) }
}
"""
/** `x.runCatching { }`, whose block has the receiver `x`. */
private const val RUN_CATCHING_EXT = """
fun <T, R> T.runCatching(block: T.() -> R): Result<R> {
    try { return Result<R>(block(this), null) } catch (e: Throwable) { return Result<R>(null, e) }
}
"""
private val RESULT_USE = Regex("""\bResult\b|\brunCatching\b""")

/**
 * `Pair`, `Triple` and `to`. The library does not call a type parameter `A`, `B` or `C`: in the instances it would hide
 * the class of that name that many programs have.
 */
const val PAIRS = """
data class Pair<XA, XB>(val first: XA, val second: XB) {
    override fun toString(): String = "(" + first + ", " + second + ")"
}
data class Triple<XA, XB, XC>(val first: XA, val second: XB, val third: XC) {
    override fun toString(): String = "(" + first + ", " + second + ", " + third + ")"
}
infix fun <XA, XB> XA.to(that: XB): Pair<XA, XB> = Pair(this, that)
"""
private val PAIR_USE = Regex("\\bPair\\b|\\bTriple\\b|\\bto\\b")

const val COMPARABLE = """
interface Comparable<T> { fun compareTo(other: T): Int }
"""
private val COMPARABLE_USE = Regex("\\bComparable\\b")

/** Common list operations as generic extensions (monomorphized per element type). */
const val LIST_EXT = """
fun <T> ArrayList<T>.indexOf(x: T): Int { var i = 0; val n = size; while (i < n) { if (get(i) == x) return i; i++ }; return -1 }
fun <T> ArrayList<T>.lastIndexOf(x: T): Int { var i = size - 1; while (i >= 0) { if (get(i) == x) return i; i-- }; return -1 }
fun <T> ArrayList<T>.contains(x: T): Boolean = indexOf(x) >= 0
fun <T> ArrayList<T>.remove(x: T): Boolean { val i = indexOf(x); if (i < 0) return false; removeAt(i); return true }
fun <T> ArrayList<T>.isEmpty(): Boolean = size == 0
fun <T> ArrayList<T>.isNotEmpty(): Boolean = size != 0
fun <T> ArrayList<T>.clear() { while (size > 0) removeAt(size - 1) }
fun <T> ArrayList<T>.first(): T { if (size == 0) throw NoSuchElementException("List is empty."); return get(0) }
fun <T> ArrayList<T>.last(): T { if (size == 0) throw NoSuchElementException("List is empty."); return get(size - 1) }
fun <T> ArrayList<T>.firstOrNull(): T? = if (size == 0) null else get(0)
fun <T> ArrayList<T>.lastOrNull(): T? = if (size == 0) null else get(size - 1)
// A sequence over a list is the list itself here (eager operations; iteration order and values are the same).
fun <T> ArrayList<T>.forEachIndexed(action: (Int, T) -> Unit) { var i = 0; for (x in this) { action(i, x); i++ } }
fun <T> ArrayList<T>.indexOfFirst(predicate: (T) -> Boolean): Int { var i = 0; for (x in this) { if (predicate(x)) return i; i++ }; return -1 }
fun <T> ArrayList<T>.indexOfLast(predicate: (T) -> Boolean): Int { var i = size - 1; while (i >= 0) { if (predicate(get(i))) return i; i-- }; return -1 }
fun <T> ArrayList<T>.addAll(xs: ArrayList<T>): Boolean { for (x in xs) add(x); return xs.size != 0 }
// In-place stable merge sort (natural order of the element type).
fun <T> ArrayList<T>.kxMergeSort(tmp: ArrayList<T>, lo: Int, hi: Int, desc: Boolean) {
    if (hi - lo < 2) return
    val mid = (lo + hi) / 2
    kxMergeSort(tmp, lo, mid, desc); kxMergeSort(tmp, mid, hi, desc)
    var i = lo; var j = mid; var k = lo
    while (k < hi) {
        val takeLeft = j >= hi || (i < mid && (if (desc) !(get(i) < get(j)) else !(get(j) < get(i))))
        if (takeLeft) { tmp[k] = get(i); i++ } else { tmp[k] = get(j); j++ }
        k++
    }
    k = lo
    while (k < hi) { this[k] = tmp[k]; k++ }
}
fun <T> ArrayList<T>.sort() { val tmp = ArrayList<T>(); for (x in this) tmp.add(x); kxMergeSort(tmp, 0, size, false) }
fun <T> ArrayList<T>.sortDescending() { val tmp = ArrayList<T>(); for (x in this) tmp.add(x); kxMergeSort(tmp, 0, size, true) }
fun <T, K> ArrayList<T>.kxMergeSortBy(tmp: ArrayList<T>, lo: Int, hi: Int, desc: Boolean, sel: (T) -> K) {
    if (hi - lo < 2) return
    val mid = (lo + hi) / 2
    kxMergeSortBy(tmp, lo, mid, desc, sel); kxMergeSortBy(tmp, mid, hi, desc, sel)
    var i = lo; var j = mid; var k = lo
    while (k < hi) {
        val takeLeft = j >= hi || (i < mid && (if (desc) !(sel(get(i)) < sel(get(j))) else !(sel(get(j)) < sel(get(i)))))
        if (takeLeft) { tmp[k] = get(i); i++ } else { tmp[k] = get(j); j++ }
        k++
    }
    k = lo
    while (k < hi) { this[k] = tmp[k]; k++ }
}
fun <T, K> ArrayList<T>.sortBy(sel: (T) -> K) { val tmp = ArrayList<T>(); for (x in this) tmp.add(x); kxMergeSortBy(tmp, 0, size, false, sel) }
fun <T, K> ArrayList<T>.sortByDescending(sel: (T) -> K) { val tmp = ArrayList<T>(); for (x in this) tmp.add(x); kxMergeSortBy(tmp, 0, size, true, sel) }
fun <T> ArrayList<T>.sorted(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.sort(); return r }
fun <T> ArrayList<T>.sortedDescending(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.sortDescending(); return r }
fun <T, K> ArrayList<T>.sortedBy(sel: (T) -> K): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.sortBy(sel); return r }
fun <T, K> ArrayList<T>.sortedByDescending(sel: (T) -> K): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.sortByDescending(sel); return r }
data class IndexedValue<T>(val index: Int, val value: T)
fun <T> ArrayList<T>.withIndex(): ArrayList<IndexedValue<T>> { val r = ArrayList<IndexedValue<T>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun String.withIndex(): ArrayList<IndexedValue<Char>> { val r = ArrayList<IndexedValue<Char>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun IntArray.withIndex(): ArrayList<IndexedValue<Int>> { val r = ArrayList<IndexedValue<Int>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun LongArray.withIndex(): ArrayList<IndexedValue<Long>> { val r = ArrayList<IndexedValue<Long>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun ByteArray.withIndex(): ArrayList<IndexedValue<Byte>> { val r = ArrayList<IndexedValue<Byte>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun DoubleArray.withIndex(): ArrayList<IndexedValue<Double>> { val r = ArrayList<IndexedValue<Double>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun FloatArray.withIndex(): ArrayList<IndexedValue<Float>> { val r = ArrayList<IndexedValue<Float>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun CharArray.withIndex(): ArrayList<IndexedValue<Char>> { val r = ArrayList<IndexedValue<Char>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun BooleanArray.withIndex(): ArrayList<IndexedValue<Boolean>> { val r = ArrayList<IndexedValue<Boolean>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun UIntArray.withIndex(): ArrayList<IndexedValue<UInt>> { val r = ArrayList<IndexedValue<UInt>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun ULongArray.withIndex(): ArrayList<IndexedValue<ULong>> { val r = ArrayList<IndexedValue<ULong>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
"""
/** Copies of primitive arrays: `reversedArray()`, `copyOf()`, `contentToString()`, `toList()`, `reversed()` (also for lists), `iterator()` (arrays and lists). */
const val ARRAY_EXT = """
fun IntArray.reversedArray(): IntArray { val n = size; val r = IntArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun IntArray.copyOf(): IntArray { val n = size; val r = IntArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun LongArray.reversedArray(): LongArray { val n = size; val r = LongArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun LongArray.copyOf(): LongArray { val n = size; val r = LongArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun ByteArray.reversedArray(): ByteArray { val n = size; val r = ByteArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun ByteArray.copyOf(): ByteArray { val n = size; val r = ByteArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun DoubleArray.reversedArray(): DoubleArray { val n = size; val r = DoubleArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun DoubleArray.copyOf(): DoubleArray { val n = size; val r = DoubleArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun FloatArray.reversedArray(): FloatArray { val n = size; val r = FloatArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun FloatArray.copyOf(): FloatArray { val n = size; val r = FloatArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun CharArray.reversedArray(): CharArray { val n = size; val r = CharArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun CharArray.copyOf(): CharArray { val n = size; val r = CharArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun BooleanArray.reversedArray(): BooleanArray { val n = size; val r = BooleanArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun BooleanArray.copyOf(): BooleanArray { val n = size; val r = BooleanArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun UIntArray.reversedArray(): UIntArray { val n = size; val r = UIntArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun UIntArray.copyOf(): UIntArray { val n = size; val r = UIntArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun ULongArray.reversedArray(): ULongArray { val n = size; val r = ULongArray(n); var i = 0; while (i < n) { r[i] = this[n - 1 - i]; i++ }; return r }
fun ULongArray.copyOf(): ULongArray { val n = size; val r = ULongArray(n); var i = 0; while (i < n) { r[i] = this[i]; i++ }; return r }
fun IntArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun IntArray.toList(): ArrayList<Int> { val r = ArrayList<Int>(); for (x in this) r.add(x); return r }
fun LongArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun LongArray.toList(): ArrayList<Long> { val r = ArrayList<Long>(); for (x in this) r.add(x); return r }
fun ByteArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun ByteArray.toList(): ArrayList<Byte> { val r = ArrayList<Byte>(); for (x in this) r.add(x); return r }
fun DoubleArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun DoubleArray.toList(): ArrayList<Double> { val r = ArrayList<Double>(); for (x in this) r.add(x); return r }
fun FloatArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun FloatArray.toList(): ArrayList<Float> { val r = ArrayList<Float>(); for (x in this) r.add(x); return r }
fun CharArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun CharArray.toList(): ArrayList<Char> { val r = ArrayList<Char>(); for (x in this) r.add(x); return r }
fun BooleanArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun BooleanArray.toList(): ArrayList<Boolean> { val r = ArrayList<Boolean>(); for (x in this) r.add(x); return r }
fun UIntArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun UIntArray.toList(): ArrayList<UInt> { val r = ArrayList<UInt>(); for (x in this) r.add(x); return r }
fun ULongArray.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun ULongArray.toList(): ArrayList<ULong> { val r = ArrayList<ULong>(); for (x in this) r.add(x); return r }
fun IntArray.reversed(): ArrayList<Int> { val r = ArrayList<Int>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun LongArray.reversed(): ArrayList<Long> { val r = ArrayList<Long>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun ByteArray.reversed(): ArrayList<Byte> { val r = ArrayList<Byte>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun DoubleArray.reversed(): ArrayList<Double> { val r = ArrayList<Double>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun FloatArray.reversed(): ArrayList<Float> { val r = ArrayList<Float>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun CharArray.reversed(): ArrayList<Char> { val r = ArrayList<Char>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun BooleanArray.reversed(): ArrayList<Boolean> { val r = ArrayList<Boolean>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun UIntArray.reversed(): ArrayList<UInt> { val r = ArrayList<UInt>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun ULongArray.reversed(): ArrayList<ULong> { val r = ArrayList<ULong>(); var i = size - 1; while (i >= 0) { r.add(this[i]); i-- }; return r }
fun <T> ArrayList<T>.reversed(): ArrayList<T> { val r = ArrayList<T>(); var i = size - 1; while (i >= 0) { r.add(get(i)); i-- }; return r }
fun <T> ArrayList<T>.toList(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); return r }
fun String.toList(): ArrayList<Char> { val r = ArrayList<Char>(); for (c in this) r.add(c); return r }
class IntArrayIterator(val a: IntArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): Int { val x = a[i]; i++; return x } }
fun IntArray.iterator(): IntArrayIterator = IntArrayIterator(this)
class LongArrayIterator(val a: LongArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): Long { val x = a[i]; i++; return x } }
fun LongArray.iterator(): LongArrayIterator = LongArrayIterator(this)
class ByteArrayIterator(val a: ByteArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): Byte { val x = a[i]; i++; return x } }
fun ByteArray.iterator(): ByteArrayIterator = ByteArrayIterator(this)
class DoubleArrayIterator(val a: DoubleArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): Double { val x = a[i]; i++; return x } }
fun DoubleArray.iterator(): DoubleArrayIterator = DoubleArrayIterator(this)
class FloatArrayIterator(val a: FloatArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): Float { val x = a[i]; i++; return x } }
fun FloatArray.iterator(): FloatArrayIterator = FloatArrayIterator(this)
class CharArrayIterator(val a: CharArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): Char { val x = a[i]; i++; return x } }
fun CharArray.iterator(): CharArrayIterator = CharArrayIterator(this)
class BooleanArrayIterator(val a: BooleanArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): Boolean { val x = a[i]; i++; return x } }
fun BooleanArray.iterator(): BooleanArrayIterator = BooleanArrayIterator(this)
class UIntArrayIterator(val a: UIntArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): UInt { val x = a[i]; i++; return x } }
fun UIntArray.iterator(): UIntArrayIterator = UIntArrayIterator(this)
class ULongArrayIterator(val a: ULongArray) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): ULong { val x = a[i]; i++; return x } }
fun ULongArray.iterator(): ULongArrayIterator = ULongArrayIterator(this)
class ListIterator__<T>(val a: ArrayList<T>) { var i = 0; fun hasNext(): Boolean = i < a.size; fun next(): T { val x = a.get(i); i++; return x } }
fun <T> ArrayList<T>.iterator(): ListIterator__<T> = ListIterator__(this)
operator fun StringBuilder.get(i: Int): Char = toString()[i]
fun StringBuilder.withIndex(): ArrayList<IndexedValue<Char>> { val r = ArrayList<IndexedValue<Char>>(); var i = 0; for (x in toString()) { r.add(IndexedValue(i, x)); i++ }; return r }
fun IntArray.contentEquals(o: IntArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun LongArray.contentEquals(o: LongArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun ByteArray.contentEquals(o: ByteArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun DoubleArray.contentEquals(o: DoubleArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (!this[i].equals(o[i])) return false; i++ }; return true }
fun FloatArray.contentEquals(o: FloatArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (!this[i].equals(o[i])) return false; i++ }; return true }
fun CharArray.contentEquals(o: CharArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun BooleanArray.contentEquals(o: BooleanArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun UIntArray.contentEquals(o: UIntArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun ULongArray.contentEquals(o: ULongArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun <T> ArrayList<T>.contentToString(): String { var s = "["; var i = 0; for (x in this) { if (i > 0) s += ", "; s += x; i++ }; return s + "]" }
fun <T> ArrayList<T>.contentEquals(o: ArrayList<T>): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (get(i) != o.get(i)) return false; i++ }; return true }
"""
private val ARRAY_EXT_USE = Regex("""\.(reversedArray|copyOf|contentToString|toList|toMutableList|reversed|iterator|contentEquals)\(|[(,=]\s*\*\s*\w|\bvararg\b[^)]*=|\bStringBuilder\b""")
/** Sets: an insertion-ordered `HashSet<T>` class over the keys of a map (Kotlin's default sets keep insertion order too). */
const val SETS = """
class HashSet<T>() {
    val kxMap = HashMap<T, Boolean>()
    val size: Int get() = kxMap.size
    fun add(x: T): Boolean { if (kxMap.containsKey(x)) return false; kxMap.put(x, true); return true }
    fun addAll(xs: ArrayList<T>): Boolean { var ch = false; for (x in xs) if (add(x)) ch = true; return ch }
    fun remove(x: T): Boolean { if (!kxMap.containsKey(x)) return false; kxMap.remove(x); return true }
    fun contains(x: T): Boolean = kxMap.containsKey(x)
    fun isEmpty(): Boolean = kxMap.isEmpty()
    fun isNotEmpty(): Boolean = kxMap.isNotEmpty()
    fun clear() { kxMap.clear() }
    fun toList(): ArrayList<T> = kxMap.keys
    fun first(): T { for ((k, v) in kxMap) return k; throw NoSuchElementException("Collection is empty.") }
    override fun hashCode(): Int { var h = 0; for ((k, v) in kxMap) h += k.hashCode(); return h }
    fun equals(o: HashSet<T>): Boolean { if (o.size != size) return false; for ((k, v) in kxMap) if (!o.contains(k)) return false; return true }
    operator fun iterator() = kxMap.keys.iterator()
    override fun toString(): String = "" + kxMap.keys
}
fun <T> emptySet(): HashSet<T> = HashSet<T>()
fun <T> setOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> mutableSetOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> hashSetOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> linkedSetOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> ArrayList<T>.toSet(): HashSet<T> { val s = HashSet<T>(); for (x in this) s.add(x); return s }
fun <T> ArrayList<T>.toMutableSet(): HashSet<T> { val s = HashSet<T>(); for (x in this) s.add(x); return s }
fun String.toSet(): HashSet<Char> = toList().toMutableSet()
fun <T> ArrayList<T>.toHashSet(): HashSet<T> = toMutableSet()
"""
private val SETS_USE = Regex("""\b(Set|MutableSet|HashSet|LinkedHashSet|emptySet|setOf|mutableSetOf|hashSetOf|linkedSetOf|toSet|toMutableSet|toHashSet|buildSet|union|intersect|subtract)\b""")
/** `zip` of two lists into pairs (needs the pair prelude). */
const val ZIP_EXT = """
fun <T, R> ArrayList<T>.zip(o: ArrayList<R>): ArrayList<Pair<T, R>> { val r = ArrayList<Pair<T, R>>(); val n = if (size < o.size) size else o.size; var i = 0; while (i < n) { r.add(Pair(get(i), o.get(i))); i++ }; return r }
"""
private val ZIP_USE = Regex("""\bzip\b""")
/** `withIndex()` of progressions (needs both the range and the list prelude). */
const val RANGE_LIST_EXT = """
fun IntProgression.withIndex(): ArrayList<IndexedValue<Int>> { val r = ArrayList<IndexedValue<Int>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
"""
/** `withIndex()` of unsigned progressions (merged with [RANGE_LIST_EXT] when unsigned ranges are in the prelude). */
const val UNSIGNED_RANGE_LIST_EXT = """
fun UIntProgression.withIndex(): ArrayList<IndexedValue<UInt>> { val r = ArrayList<IndexedValue<UInt>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
fun ULongProgression.withIndex(): ArrayList<IndexedValue<ULong>> { val r = ArrayList<IndexedValue<ULong>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
"""
private val LIST_USE = Regex("""\.(indexOf|lastIndexOf|contains|remove|isEmpty|isNotEmpty|clear|first|last|firstOrNull|lastOrNull|withIndex|forEachIndexed|indexOfFirst|indexOfLast|addAll|sort|sortDescending|sortBy|sortByDescending|sorted|sortedDescending|sortedBy|sortedByDescending)\s*[({]|-=|\bin\b""")

/**
 * Further list operations. `kxp_name` is the overload of `name` that takes a predicate or a transform; the backend picks
 * it by the arguments. Other collections use these functions through `toList()` (NativeStdlibMethods.kt).
 */
private const val MORE_COLLECTION_FUNS = """
fun <T> ArrayList<T>.removeFirst(): T { if (size == 0) throw NoSuchElementException("List is empty."); return removeAt(0) }
fun <T> ArrayList<T>.removeLast(): T { if (size == 0) throw NoSuchElementException("List is empty."); return removeAt(size - 1) }
fun <T> ArrayList<T>.removeFirstOrNull(): T? = if (size == 0) null else removeAt(0)
fun <T> ArrayList<T>.removeLastOrNull(): T? = if (size == 0) null else removeAt(size - 1)
fun <T> ArrayList<T>.fill(value: T) { var i = 0; while (i < size) { this[i] = value; i++ } }
fun <T> ArrayList<T>.kxa2_set(index: Int, element: T): T { val old = get(index); this[index] = element; return old }
fun <T> ArrayList<T>.kxa2_add(index: Int, element: T) {
    if (index < 0 || index > size) throw IndexOutOfBoundsException("Index: " + index + ", Size: " + size)
    add(element); var i = size - 1
    while (i > index) { this[i] = get(i - 1); i-- }
    this[index] = element
}
fun <T> ArrayList<T>.kxa2_addAll(index: Int, elements: ArrayList<T>): Boolean {
    if (index < 0 || index > size) throw IndexOutOfBoundsException("Index: " + index + ", Size: " + size)
    val tail = ArrayList<T>(); while (size > index) tail.add(removeAt(size - 1))
    for (x in elements) add(x)
    while (tail.size > 0) add(tail.removeAt(tail.size - 1))
    return elements.size > 0
}
fun <T, R, V> ArrayList<T>.kxa2_zip(other: ArrayList<R>, transform: (T, R) -> V): ArrayList<V> { val r = ArrayList<V>(); var i = 0; while (i < size && i < other.size) { r.add(transform(get(i), other.get(i))); i++ }; return r }
fun <T> ArrayList<T>.slice(indices: ArrayList<Int>): ArrayList<T> { val r = ArrayList<T>(); for (i in indices) r.add(get(i)); return r }
fun <T> ArrayList<T>.kxa3_binarySearch(element: T, fromIndex: Int, toIndex: Int): Int {
    if (fromIndex > toIndex) throw IllegalArgumentException("fromIndex (" + fromIndex + ") is greater than toIndex (" + toIndex + ").")
    if (fromIndex < 0) throw IndexOutOfBoundsException("fromIndex (" + fromIndex + ") is less than zero.")
    if (toIndex > size) throw IndexOutOfBoundsException("toIndex (" + toIndex + ") is greater than size (" + size + ").")
    var lo = fromIndex; var hi = toIndex - 1
    while (lo <= hi) { val mid = (lo + hi) / 2; val x = get(mid); if (x < element) lo = mid + 1 else if (x > element) hi = mid - 1 else return mid }
    return -(lo + 1)
}
fun <T> ArrayList<T>.kxa2_binarySearch(element: T, fromIndex: Int): Int = kxa3_binarySearch(element, fromIndex, size)
fun <T> ArrayList<T>.binarySearch(element: T): Int = kxa3_binarySearch(element, 0, size)
fun <T : Comparable<T>> ArrayList<T>.sortedArray(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.sort(); return r }
fun <T, K, V> ArrayList<T>.kxa2_groupBy(keySelector: (T) -> K, valueTransform: (T) -> V): HashMap<K, ArrayList<V>> {
    val m = HashMap<K, ArrayList<V>>()
    for (x in this) { val k = keySelector(x); if (!m.containsKey(k)) m.put(k, ArrayList<V>()); m.get(k).add(valueTransform(x)) }
    return m
}
fun <T, K, V> ArrayList<T>.kxa2_associateBy(keySelector: (T) -> K, valueTransform: (T) -> V): HashMap<K, V> { val m = HashMap<K, V>(); for (x in this) m.put(keySelector(x), valueTransform(x)); return m }
class Grouping<T, K>(val kxItems: ArrayList<T>, val kxKey: (T) -> K) {
    fun keyOf(element: T): K = kxKey(element)
    fun eachCount(): HashMap<K, Int> { val m = HashMap<K, Int>(); for (x in kxItems) { val k = kxKey(x); m.put(k, m.getOrDefault(k, 0) + 1) }; return m }
    fun <R> fold(initialValue: R, operation: (R, T) -> R): HashMap<K, R> { val m = HashMap<K, R>(); for (x in kxItems) { val k = kxKey(x); m.put(k, operation(if (m.containsKey(k)) m.get(k)!! else initialValue, x)) }; return m }
    fun reduce(operation: (K, T, T) -> T): HashMap<K, T> { val m = HashMap<K, T>(); for (x in kxItems) { val k = kxKey(x); m.put(k, if (m.containsKey(k)) operation(k, m.get(k)!!, x) else x) }; return m }
}
fun <T, K> ArrayList<T>.groupingBy(keySelector: (T) -> K): Grouping<T, K> = Grouping<T, K>(this, keySelector)
"""
private val MORE_COLLECTION_FUNS_USE = Regex("""\.(remove(First|Last)(OrNull)?|fill|set|add|addAll|zip|slice|binarySearch|sortedArray|groupBy|associateBy|groupingBy)\s*[({]""")

/** `mapOf(pair)`, `mapOf(*pairs)`: maps from pairs that are not written as `key to value`. */
private const val MAP_OF_PAIRS = """
fun <K, V> kxMapOf(pairs: ArrayList<Pair<K, V>>): HashMap<K, V> { val m = HashMap<K, V>(); for (p in pairs) m.put(p.first, p.second); return m }
"""

/** `sort` and `sortedArray` of primitive arrays. */
private val SORTED_ARRAYS = listOf("IntArray", "LongArray", "DoubleArray", "FloatArray", "ByteArray", "CharArray").joinToString("") {
    val list = "val t = ArrayList<${it.removeSuffix("Array")}>(); for (x in this) t.add(x)"
    "fun $it.sort() { $list; t.sort(); var i = 0; for (x in t) { this[i] = x; i++ } }\n" +
        "fun $it.sortDescending() { $list; t.sortDescending(); var i = 0; for (x in t) { this[i] = x; i++ } }\n" +
        "fun $it.sortedArray(): $it { val r = $it(size); var i = 0; while (i < size) { r[i] = this[i]; i++ }; r.sort(); return r }\n"
}

/** Searching and copying parts of primitive arrays. */
private val ARRAY_PARTS_USE = Regex("""\b(Int|Long|Double|Float|Byte|Char|Boolean|UInt|ULong|int|long|double|float|byte|char|boolean|uint|ulong)Array(Of)?\b""")
private val ARRAY_PARTS_NAMES = Regex("""\.(copyOfRange|copyOf|sliceArray|indexOf|lastIndexOf|contains)\(|\bin\b""")
private val ARRAY_PARTS = listOf("Int", "Long", "Double", "Float", "Byte", "Char", "Boolean", "UInt", "ULong").joinToString("") { e ->
    val a = "${e}Array"
    // Kotlin has no such search in floating-point arrays (`==` would not find NaN).
    val search = if (e == "Double" || e == "Float") "" else """
fun $a.indexOf(element: $e): Int { var i = 0; while (i < size) { if (this[i] == element) return i; i++ }; return -1 }
fun $a.lastIndexOf(element: $e): Int { var i = size - 1; while (i >= 0) { if (this[i] == element) return i; i-- }; return -1 }
fun $a.contains(element: $e): Boolean = indexOf(element) >= 0
"""
    """
fun $a.copyOfRange(fromIndex: Int, toIndex: Int): $a {
    if (toIndex > size) throw IndexOutOfBoundsException("toIndex: " + toIndex + ", size: " + size)
    if (fromIndex > toIndex) throw IllegalArgumentException("fromIndex: " + fromIndex + " > toIndex: " + toIndex)
    val r = $a(toIndex - fromIndex); var i = fromIndex; while (i < toIndex) { r[i - fromIndex] = this[i]; i++ }; return r
}
fun $a.kxa1_copyOf(newSize: Int): $a { if (newSize < 0) throw IllegalArgumentException("Invalid new array size: " + newSize + "."); val r = $a(newSize); var i = 0; while (i < size && i < newSize) { r[i] = this[i]; i++ }; return r }
""" + search
}
private val ARRAY_SLICES = listOf("Int", "Long", "Double", "Float", "Byte", "Char", "Boolean", "UInt", "ULong").joinToString("") {
    "fun ${it}Array.sliceArray(indices: IntRange): ${it}Array = if (indices.isEmpty()) ${it}Array(0) else copyOfRange(indices.first, indices.last + 1)\n"
}

/** `list + x` and `list - x`; the backend picks the `All` variant when `x` is a collection. */
private const val LIST_OPERATORS = """
fun <T> ArrayList<T>.kxListCopy(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); return r }
fun <T> ArrayList<T>.kxListPlus(element: T): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.add(element); return r }
fun <T> ArrayList<T>.kxListPlusAll(elements: ArrayList<T>): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); for (x in elements) r.add(x); return r }
fun <T> ArrayList<T>.kxListMinus(element: T): ArrayList<T> { val r = ArrayList<T>(); var found = false; for (x in this) if (!found && x == element) found = true else r.add(x); return r }
fun <T> ArrayList<T>.kxListMinusAll(elements: ArrayList<T>): ArrayList<T> { val r = ArrayList<T>(); for (x in this) if (elements.indexOf(x) < 0) r.add(x); return r }
"""
private val LIST_OPERATORS_USE = Regex("""([lL]ist|[aA]rray)|\.(map|filter|sorted|split|distinct|reversed|take|drop|chunked|keys|values)""")

/** Set algebra. `kxAll_` marks the overloads that take a collection, `kxSet_` those of lists that take a set. */
private const val SET_FUNS = """
fun <T> ArrayList<T>.union(other: ArrayList<T>): HashSet<T> { val s = HashSet<T>(); for (x in this) s.add(x); for (x in other) s.add(x); return s }
fun <T> ArrayList<T>.intersect(other: ArrayList<T>): HashSet<T> { val o = other.toSet(); val s = HashSet<T>(); for (x in this) if (o.contains(x)) s.add(x); return s }
fun <T> ArrayList<T>.subtract(other: ArrayList<T>): HashSet<T> { val o = other.toSet(); val s = HashSet<T>(); for (x in this) if (!o.contains(x)) s.add(x); return s }
fun <T> HashSet<T>?.orEmpty(): HashSet<T> = if (this == null) HashSet<T>() else this
operator fun <T> HashSet<T>.plus(element: T): HashSet<T> { val s = toList().toSet(); s.add(element); return s }
operator fun <T> HashSet<T>.minus(element: T): HashSet<T> { val s = toList().toSet(); s.remove(element); return s }
fun <T> HashSet<T>.kxAll_plus(elements: ArrayList<T>): HashSet<T> = toList().union(elements)
fun <T> HashSet<T>.kxAll_minus(elements: ArrayList<T>): HashSet<T> = toList().subtract(elements)
fun <T> HashSet<T>.containsAll(elements: ArrayList<T>): Boolean { for (x in elements) if (!contains(x)) return false; return true }
fun <T> HashSet<T>.removeAll(predicate: (T) -> Boolean): Boolean { val n = size; for (x in toList()) if (predicate(x)) remove(x); return size != n }
fun <T> HashSet<T>.retainAll(predicate: (T) -> Boolean): Boolean { val n = size; for (x in toList()) if (!predicate(x)) remove(x); return size != n }
fun <T> HashSet<T>.kxAll_removeAll(elements: ArrayList<T>): Boolean { val n = size; for (x in elements) remove(x); return size != n }
fun <T> HashSet<T>.kxAll_retainAll(elements: ArrayList<T>): Boolean { val o = elements.toSet(); val n = size; for (x in toList()) if (!o.contains(x)) remove(x); return size != n }
fun <T> ArrayList<T>.kxSet_removeAll(elements: HashSet<T>): Boolean { val n = size; val r = ArrayList<T>(); for (x in this) if (!elements.contains(x)) r.add(x); if (r.size == n) return false; clear(); for (x in r) add(x); return true }
fun <T> ArrayList<T>.kxSet_retainAll(elements: HashSet<T>): Boolean { val n = size; val r = ArrayList<T>(); for (x in this) if (elements.contains(x)) r.add(x); if (r.size == n) return false; clear(); for (x in r) add(x); return true }
"""

/**
 * `ArrayDeque`: the elements of [kxFront] in reverse order, then those of `kxBack`. When one side runs empty it takes
 * half of the other, so adding and removing at both ends is O(1) amortized, and a removed element is released at once.
 */
private const val ARRAY_DEQUE = """
class ArrayDeque<T>() {
    val kxFront = ArrayList<T>()
    val kxBack = ArrayList<T>()
    val size: Int get() = kxFront.size + kxBack.size
    val lastIndex: Int get() = size - 1
    fun kxCheck(index: Int) { if (index < 0 || index >= size) throw IndexOutOfBoundsException("index: " + index + ", size: " + size) }
    fun kxNotEmpty() { if (size == 0) throw NoSuchElementException("ArrayDeque is empty.") }
    fun kxMove(from: ArrayList<T>, to: ArrayList<T>) {
        val move = (from.size + 1) / 2; val top = ArrayList<T>()
        while (from.size > move) top.add(from.removeAt(from.size - 1))
        while (from.size > 0) to.add(from.removeAt(from.size - 1))
        while (top.size > 0) from.add(top.removeAt(top.size - 1))
    }
    fun isEmpty(): Boolean = size == 0
    fun isNotEmpty(): Boolean = size > 0
    operator fun get(index: Int): T { kxCheck(index); val f = kxFront.size; return if (index < f) kxFront.get(f - 1 - index) else kxBack.get(index - f) }
    operator fun set(index: Int, element: T): T { kxCheck(index); val old = get(index); val f = kxFront.size; if (index < f) kxFront[f - 1 - index] = element else kxBack[index - f] = element; return old }
    fun addFirst(element: T) { kxFront.add(element) }
    fun addLast(element: T) { kxBack.add(element) }
    fun add(element: T): Boolean { kxBack.add(element); return true }
    fun addAll(elements: ArrayList<T>): Boolean { for (x in elements) kxBack.add(x); return elements.size > 0 }
    fun first(): T { kxNotEmpty(); return get(0) }
    fun last(): T { kxNotEmpty(); return get(size - 1) }
    fun firstOrNull(): T? = if (size == 0) null else get(0)
    fun lastOrNull(): T? = if (size == 0) null else get(size - 1)
    fun removeFirst(): T { kxNotEmpty(); if (kxFront.size == 0) kxMove(kxBack, kxFront); return kxFront.removeAt(kxFront.size - 1) }
    fun removeLast(): T { kxNotEmpty(); if (kxBack.size == 0) kxMove(kxFront, kxBack); return kxBack.removeAt(kxBack.size - 1) }
    fun removeFirstOrNull(): T? = if (size == 0) null else removeFirst()
    fun removeLastOrNull(): T? = if (size == 0) null else removeLast()
    fun removeAt(index: Int): T { kxCheck(index); val f = kxFront.size; return if (index < f) kxFront.removeAt(f - 1 - index) else kxBack.removeAt(index - f) }
    fun kxInsert(index: Int, element: T) { val n = size; if (index < 0 || index > n) kxCheck(index); add(element); var i = n; while (i > index) { set(i, get(i - 1)); i-- }; if (index < n) set(index, element) }
    fun kxRefill(elements: ArrayList<T>) { clear(); addAll(elements) }
    fun remove(element: T): Boolean { val i = indexOf(element); if (i < 0) return false; removeAt(i); return true }
    fun indexOf(element: T): Int { var i = 0; while (i < size) { if (get(i) == element) return i; i++ }; return -1 }
    operator fun contains(element: T): Boolean = indexOf(element) >= 0
    fun clear() { kxFront.clear(); kxBack.clear() }
    fun toList(): ArrayList<T> { val r = ArrayList<T>(); var i = 0; while (i < size) { r.add(get(i)); i++ }; return r }
    operator fun iterator() = toList().iterator()
    fun equals(o: ArrayDeque<T>): Boolean { if (o.size != size) return false; var i = 0; while (i < size) { if (get(i) != o.get(i)) return false; i++ }; return true }
    override fun hashCode(): Int = toList().hashCode()
    override fun toString(): String = "" + toList()
}
fun <T> kxDequeOf(elements: ArrayList<T>): ArrayDeque<T> { val d = ArrayDeque<T>(); d.addAll(elements); return d }
fun <T> ArrayDeque<T>.kxChange(to: ArrayList<T>): Boolean { if (to.size == size) return false; clear(); addAll(to); return true }
fun <T> ArrayDeque<T>.removeAll(predicate: (T) -> Boolean): Boolean { val r = ArrayList<T>(); for (x in toList()) if (!predicate(x)) r.add(x); return kxChange(r) }
fun <T> ArrayDeque<T>.retainAll(predicate: (T) -> Boolean): Boolean { val r = ArrayList<T>(); for (x in toList()) if (predicate(x)) r.add(x); return kxChange(r) }
fun <T> ArrayDeque<T>.kxAll_removeAll(elements: ArrayList<T>): Boolean { val r = ArrayList<T>(); for (x in toList()) if (elements.indexOf(x) < 0) r.add(x); return kxChange(r) }
fun <T> ArrayDeque<T>.kxAll_retainAll(elements: ArrayList<T>): Boolean { val r = ArrayList<T>(); for (x in toList()) if (elements.indexOf(x) >= 0) r.add(x); return kxChange(r) }
"""
private val DEQUE_USE = Regex("""\bArrayDeque\b""")

const val COLLECTION_FUNS = """
fun <T> ArrayList<T>.joinToString(separator: String = ", ", prefix: String = "", postfix: String = "", limit: Int = -1, truncated: String = "..."): String {
    val sb = StringBuilder(); sb.append(prefix)
    var i = 0
    for (x in this) { if (i > 0) sb.append(separator); if (limit >= 0 && i >= limit) { sb.append(truncated); break }; sb.append("" + x); i++ }
    sb.append(postfix); return sb.toString()
}
fun <T> ArrayList<T>.kxp_joinToString(separator: String = ", ", prefix: String = "", postfix: String = "", limit: Int = -1, truncated: String = "...", transform: (T) -> String): String {
    val sb = StringBuilder(); sb.append(prefix)
    var i = 0
    for (x in this) { if (i > 0) sb.append(separator); if (limit >= 0 && i >= limit) { sb.append(truncated); break }; sb.append(transform(x)); i++ }
    sb.append(postfix); return sb.toString()
}
fun <T> ArrayList<T>.any(): Boolean = size > 0
fun <T> ArrayList<T>.kxp_any(predicate: (T) -> Boolean): Boolean { for (x in this) if (predicate(x)) return true; return false }
fun <T> ArrayList<T>.all(predicate: (T) -> Boolean): Boolean { for (x in this) if (!predicate(x)) return false; return true }
fun <T> ArrayList<T>.none(): Boolean = size == 0
fun <T> ArrayList<T>.kxp_none(predicate: (T) -> Boolean): Boolean { for (x in this) if (predicate(x)) return false; return true }
fun <T> ArrayList<T>.kxp_first(predicate: (T) -> Boolean): T { for (x in this) if (predicate(x)) return x; throw NoSuchElementException("Collection contains no element matching the predicate.") }
fun <T> ArrayList<T>.kxp_last(predicate: (T) -> Boolean): T { var i = size - 1; while (i >= 0) { val x = get(i); if (predicate(x)) return x; i-- }; throw NoSuchElementException("List contains no element matching the predicate.") }
fun <T> ArrayList<T>.kxp_firstOrNull(predicate: (T) -> Boolean): T? { for (x in this) if (predicate(x)) return x; return null }
fun <T> ArrayList<T>.kxp_lastOrNull(predicate: (T) -> Boolean): T? { var i = size - 1; while (i >= 0) { val x = get(i); if (predicate(x)) return x; i-- }; return null }
fun <T> ArrayList<T>.find(predicate: (T) -> Boolean): T? { for (x in this) if (predicate(x)) return x; return null }
fun <T> ArrayList<T>.findLast(predicate: (T) -> Boolean): T? { var i = size - 1; while (i >= 0) { val x = get(i); if (predicate(x)) return x; i-- }; return null }
fun <T> ArrayList<T>.single(): T { if (size == 0) throw NoSuchElementException("List is empty."); if (size > 1) throw IllegalArgumentException("List has more than one element."); return get(0) }
fun <T> ArrayList<T>.singleOrNull(): T? = if (size == 1) get(0) else null
fun <T> ArrayList<T>.getOrNull(index: Int): T? = if (index >= 0 && index < size) get(index) else null
fun <T> ArrayList<T>.getOrElse(index: Int, defaultValue: (Int) -> T): T = if (index >= 0 && index < size) get(index) else defaultValue(index)
fun <T> ArrayList<T>.elementAtOrElse(index: Int, defaultValue: (Int) -> T): T = getOrElse(index, defaultValue)
fun <T, R> ArrayList<T>.fold(initial: R, operation: (R, T) -> R): R { var acc = initial; for (x in this) acc = operation(acc, x); return acc }
fun <T> ArrayList<T>.reduce(operation: (T, T) -> T): T {
    if (size == 0) throw UnsupportedOperationException("Empty collection can't be reduced.")
    var acc = get(0); var i = 1
    while (i < size) { acc = operation(acc, get(i)); i++ }
    return acc
}
fun <T, R> ArrayList<T>.mapIndexed(transform: (Int, T) -> R): ArrayList<R> { val r = ArrayList<R>(); var i = 0; for (x in this) { r.add(transform(i, x)); i++ }; return r }
fun <T> ArrayList<T>.filterIndexed(predicate: (Int, T) -> Boolean): ArrayList<T> { val r = ArrayList<T>(); var i = 0; for (x in this) { if (predicate(i, x)) r.add(x); i++ }; return r }
fun <T> ArrayList<T>.filterNot(predicate: (T) -> Boolean): ArrayList<T> { val r = ArrayList<T>(); for (x in this) if (!predicate(x)) r.add(x); return r }
fun <T, R> ArrayList<T>.flatMap(transform: (T) -> ArrayList<R>): ArrayList<R> { val r = ArrayList<R>(); for (x in this) for (y in transform(x)) r.add(y); return r }
fun <T> ArrayList<ArrayList<T>>.flatten(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) for (y in x) r.add(y); return r }
fun <T> ArrayList<T>.onEach(action: (T) -> Unit): ArrayList<T> { for (x in this) action(x); return this }
fun <T> ArrayList<T>.take(n: Int): ArrayList<T> { if (n < 0) throw IllegalArgumentException("Requested element count " + n + " is less than zero."); val r = ArrayList<T>(); var i = 0; while (i < n && i < size) { r.add(get(i)); i++ }; return r }
fun <T> ArrayList<T>.drop(n: Int): ArrayList<T> { if (n < 0) throw IllegalArgumentException("Requested element count " + n + " is less than zero."); val r = ArrayList<T>(); var i = n; while (i < size) { r.add(get(i)); i++ }; return r }
fun <T> ArrayList<T>.takeLast(n: Int): ArrayList<T> { if (n < 0) throw IllegalArgumentException("Requested element count " + n + " is less than zero."); return drop(if (size > n) size - n else 0) }
fun <T> ArrayList<T>.dropLast(n: Int): ArrayList<T> { if (n < 0) throw IllegalArgumentException("Requested element count " + n + " is less than zero."); return take(if (size > n) size - n else 0) }
fun <T> ArrayList<T>.takeWhile(predicate: (T) -> Boolean): ArrayList<T> { val r = ArrayList<T>(); for (x in this) { if (!predicate(x)) break; r.add(x) }; return r }
fun <T> ArrayList<T>.dropWhile(predicate: (T) -> Boolean): ArrayList<T> { val r = ArrayList<T>(); var on = false; for (x in this) { if (!on && !predicate(x)) on = true; if (on) r.add(x) }; return r }
fun <T> ArrayList<T>.subList(fromIndex: Int, toIndex: Int): ArrayList<T> {
    if (fromIndex < 0) throw IndexOutOfBoundsException("fromIndex = " + fromIndex)
    if (toIndex > size) throw IndexOutOfBoundsException("toIndex = " + toIndex)
    if (fromIndex > toIndex) throw IllegalArgumentException("fromIndex(" + fromIndex + ") > toIndex(" + toIndex + ")")
    val r = ArrayList<T>(); var i = fromIndex
    while (i < toIndex) { r.add(get(i)); i++ }
    return r
}
fun <T> ArrayList<T>.chunked(size: Int): ArrayList<ArrayList<T>> = windowed(size, size, true)
fun <T> ArrayList<T>.windowed(size: Int, step: Int = 1, partialWindows: Boolean = false): ArrayList<ArrayList<T>> {
    if (size <= 0 || step <= 0) throw IllegalArgumentException(if (size != step) "Both size " + size + " and step " + step + " must be greater than zero." else "size " + size + " must be greater than zero.")
    val r = ArrayList<ArrayList<T>>(); val n = this.size; var i = 0
    while (i < n && (partialWindows || i + size <= n)) {
        val w = ArrayList<T>(); var j = i
        while (j < i + size && j < n) { w.add(this.get(j)); j++ }
        r.add(w); i += step
    }
    return r
}
fun <T> ArrayList<T>.partition(predicate: (T) -> Boolean): Pair<ArrayList<T>, ArrayList<T>> { val a = ArrayList<T>(); val b = ArrayList<T>(); for (x in this) if (predicate(x)) a.add(x) else b.add(x); return Pair(a, b) }
fun <T> ArrayList<T>.distinct(): ArrayList<T> { val r = ArrayList<T>(); val seen = HashMap<T, Boolean>(); for (x in this) if (!seen.containsKey(x)) { seen.put(x, true); r.add(x) }; return r }
fun <T, K> ArrayList<T>.distinctBy(selector: (T) -> K): ArrayList<T> { val r = ArrayList<T>(); val ks = ArrayList<K>(); for (x in this) { val k = selector(x); if (ks.indexOf(k) < 0) { ks.add(k); r.add(x) } }; return r }
fun <T, K> ArrayList<T>.groupBy(keySelector: (T) -> K): HashMap<K, ArrayList<T>> {
    val m = HashMap<K, ArrayList<T>>()
    for (x in this) { val k = keySelector(x); if (!m.containsKey(k)) m.put(k, ArrayList<T>()); m.get(k).add(x) }
    return m
}
fun <T, K> ArrayList<T>.associateBy(keySelector: (T) -> K): HashMap<K, T> { val m = HashMap<K, T>(); for (x in this) m.put(keySelector(x), x); return m }
fun <T, V> ArrayList<T>.associateWith(valueSelector: (T) -> V): HashMap<T, V> { val m = HashMap<T, V>(); for (x in this) m.put(x, valueSelector(x)); return m }
fun <T, K, V> ArrayList<T>.associate(transform: (T) -> Pair<K, V>): HashMap<K, V> { val m = HashMap<K, V>(); for (x in this) { val p = transform(x); m.put(p.first, p.second) }; return m }
fun <XA, XB> ArrayList<Pair<XA, XB>>.unzip(): Pair<ArrayList<XA>, ArrayList<XB>> { val a = ArrayList<XA>(); val b = ArrayList<XB>(); for (p in this) { a.add(p.first); b.add(p.second) }; return Pair(a, b) }
fun <K, V> ArrayList<Pair<K, V>>.toMap(): HashMap<K, V> { val m = HashMap<K, V>(); for (p in this) m.put(p.first, p.second); return m }
fun <T> ArrayList<T>.maxOrNull(): T? { if (size == 0) return null; var m = get(0); for (x in this) m = kxMax(m, x); return m }
fun <T> ArrayList<T>.minOrNull(): T? { if (size == 0) return null; var m = get(0); for (x in this) m = kxMin(m, x); return m }
fun <T> ArrayList<T>.max(): T { if (size == 0) throw NoSuchElementException(); var m = get(0); for (x in this) m = kxMax(m, x); return m }
fun <T> ArrayList<T>.min(): T { if (size == 0) throw NoSuchElementException(); var m = get(0); for (x in this) m = kxMin(m, x); return m }
fun <T, K> ArrayList<T>.maxBy(selector: (T) -> K): T { if (size == 0) throw NoSuchElementException(); var r = get(0); var m = selector(r); var i = 1; while (i < size) { val x = get(i); val k = selector(x); if (k > m) { m = k; r = x }; i++ }; return r }
fun <T, K> ArrayList<T>.minBy(selector: (T) -> K): T { if (size == 0) throw NoSuchElementException(); var r = get(0); var m = selector(r); var i = 1; while (i < size) { val x = get(i); val k = selector(x); if (k < m) { m = k; r = x }; i++ }; return r }
fun <T, K> ArrayList<T>.maxByOrNull(selector: (T) -> K): T? = if (size == 0) null else maxBy(selector)
fun <T, K> ArrayList<T>.minByOrNull(selector: (T) -> K): T? = if (size == 0) null else minBy(selector)
fun <T, K> ArrayList<T>.maxOf(selector: (T) -> K): K { if (size == 0) throw NoSuchElementException(); var m = selector(get(0)); var i = 1; while (i < size) { m = kxMax(m, selector(get(i))); i++ }; return m }
fun <T, K> ArrayList<T>.minOf(selector: (T) -> K): K { if (size == 0) throw NoSuchElementException(); var m = selector(get(0)); var i = 1; while (i < size) { m = kxMin(m, selector(get(i))); i++ }; return m }
fun <T, K> ArrayList<T>.maxOfOrNull(selector: (T) -> K): K? = if (size == 0) null else maxOf(selector)
fun <T, K> ArrayList<T>.minOfOrNull(selector: (T) -> K): K? = if (size == 0) null else minOf(selector)
fun <T> ArrayList<T>.removeAll(predicate: (T) -> Boolean): Boolean {
    var w = 0; var i = 0
    while (i < size) { val x = get(i); if (!predicate(x)) { this[w] = x; w++ }; i++ }
    val changed = w < size
    while (size > w) removeAt(size - 1)
    return changed
}
fun <T> ArrayList<T>.retainAll(predicate: (T) -> Boolean): Boolean = removeAll { !predicate(it) }
fun <T> ArrayList<T>.kxAll_removeAll(elements: ArrayList<T>): Boolean = removeAll { elements.indexOf(it) >= 0 }
fun <T> ArrayList<T>.kxAll_retainAll(elements: ArrayList<T>): Boolean = removeAll { elements.indexOf(it) < 0 }
fun <T> ArrayList<T>?.isNullOrEmpty(): Boolean = this == null || this.size == 0
fun <T> ArrayList<T>?.orEmpty(): ArrayList<T> = if (this == null) ArrayList<T>() else this
fun <T> ArrayList<T>.ifEmpty(defaultValue: () -> ArrayList<T>): ArrayList<T> = if (size == 0) defaultValue() else this
fun <T> ArrayList<T>.reverse() { var i = 0; var j = size - 1; while (i < j) { val x = get(i); this[i] = get(j); this[j] = x; i++; j-- } }
fun <T, R> ArrayList<T>.runningFold(initial: R, operation: (R, T) -> R): ArrayList<R> { val r = ArrayList<R>(); var acc = initial; r.add(acc); for (x in this) { acc = operation(acc, x); r.add(acc) }; return r }
fun <T, R> ArrayList<T>.scan(initial: R, operation: (R, T) -> R): ArrayList<R> = runningFold(initial, operation)
fun <T> ArrayList<T>.runningReduce(operation: (T, T) -> T): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(if (r.size == 0) x else operation(r.get(r.size - 1), x)); return r }
fun <T> ArrayList<T>.joinTo(buffer: StringBuilder, separator: String = ", ", prefix: String = "", postfix: String = "", limit: Int = -1, truncated: String = "..."): StringBuilder { buffer.append(joinToString(separator, prefix, postfix, limit, truncated)); return buffer }
fun <T> ArrayList<T>.kxp_joinTo(buffer: StringBuilder, separator: String = ", ", prefix: String = "", postfix: String = "", limit: Int = -1, truncated: String = "...", transform: (T) -> String): StringBuilder { buffer.append(kxp_joinToString(separator, prefix, postfix, limit, truncated, transform)); return buffer }
fun <T, R> ArrayList<T>.kxp_chunked(size: Int, transform: (ArrayList<T>) -> R): ArrayList<R> { val r = ArrayList<R>(); for (w in chunked(size)) r.add(transform(w)); return r }
fun <T, R> ArrayList<T>.kxp_windowed(size: Int, step: Int = 1, partialWindows: Boolean = false, transform: (ArrayList<T>) -> R): ArrayList<R> { val r = ArrayList<R>(); for (w in windowed(size, step, partialWindows)) r.add(transform(w)); return r }
fun <T, R> ArrayList<T>.foldRight(initial: R, operation: (T, R) -> R): R { var acc = initial; var i = size - 1; while (i >= 0) { acc = operation(get(i), acc); i-- }; return acc }
fun <T, R> ArrayList<T>.foldIndexed(initial: R, operation: (Int, R, T) -> R): R { var acc = initial; var i = 0; for (x in this) { acc = operation(i, acc, x); i++ }; return acc }
fun <T> ArrayList<T>.zipWithNext(): ArrayList<Pair<T, T>> { val r = ArrayList<Pair<T, T>>(); var i = 1; while (i < size) { r.add(Pair(get(i - 1), get(i))); i++ }; return r }
fun <T, R> ArrayList<T>.kxp_zipWithNext(transform: (T, T) -> R): ArrayList<R> { val r = ArrayList<R>(); var i = 1; while (i < size) { r.add(transform(get(i - 1), get(i))); i++ }; return r }
fun <T> ArrayList<T>.takeLastWhile(predicate: (T) -> Boolean): ArrayList<T> { var i = size; while (i > 0 && predicate(get(i - 1))) i--; return drop(i) }
fun <T> ArrayList<T>.dropLastWhile(predicate: (T) -> Boolean): ArrayList<T> { var i = size; while (i > 0 && predicate(get(i - 1))) i--; return take(i) }
fun <T> ArrayList<T>.average(): Double { if (size == 0) return 0.0 / 0.0; var s = 0.0; for (x in this) s += x.toDouble(); return s / size }
fun <T, R> ArrayList<T>.mapNotNull(transform: (T) -> R?): ArrayList<R> { val r = ArrayList<R>(); for (x in this) { val y = transform(x); if (y != null) r.add(y) }; return r }
fun <T> ArrayList<T?>.filterNotNull(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) if (x != null) r.add(x); return r }
fun String.filter(predicate: (Char) -> Boolean): String { val sb = StringBuilder(); for (c in this) if (predicate(c)) sb.append(c); return sb.toString() }
fun String.filterNot(predicate: (Char) -> Boolean): String { val sb = StringBuilder(); for (c in this) if (!predicate(c)) sb.append(c); return sb.toString() }
fun String.kxCount(n: Int): Int { if (n < 0) throw IllegalArgumentException("Requested character count " + n + " is less than zero."); return if (n < length) n else length }
fun String.take(n: Int): String = substring(0, kxCount(n))
fun String.drop(n: Int): String = substring(kxCount(n), length)
fun String.takeLast(n: Int): String = substring(length - kxCount(n), length)
fun String.dropLast(n: Int): String = substring(0, length - kxCount(n))
fun String.takeWhile(predicate: (Char) -> Boolean): String { var i = 0; while (i < length && predicate(this[i])) i++; return substring(0, i) }
fun String.dropWhile(predicate: (Char) -> Boolean): String { var i = 0; while (i < length && predicate(this[i])) i++; return substring(i, length) }
fun String.reversed(): String = kxReversed(this)
fun String.chunked(size: Int): ArrayList<String> { if (size <= 0) throw IllegalArgumentException("size " + size + " must be greater than zero."); val r = ArrayList<String>(); var i = 0; while (i < length) { r.add(substring(i, if (i + size < length) i + size else length)); i += size }; return r }
fun <K, V> HashMap<K, V>.filter(predicate: (MapEntry__<K, V>) -> Boolean): HashMap<K, V> { val m = HashMap<K, V>(); for ((k, v) in this) if (predicate(MapEntry__(k, v))) m.put(k, v); return m }
fun <K, V> HashMap<K, V>.filterNot(predicate: (MapEntry__<K, V>) -> Boolean): HashMap<K, V> { val m = HashMap<K, V>(); for ((k, v) in this) if (!predicate(MapEntry__(k, v))) m.put(k, v); return m }
fun <K, V> HashMap<K, V>.filterKeys(predicate: (K) -> Boolean): HashMap<K, V> { val m = HashMap<K, V>(); for ((k, v) in this) if (predicate(k)) m.put(k, v); return m }
fun <K, V> HashMap<K, V>.filterValues(predicate: (V) -> Boolean): HashMap<K, V> { val m = HashMap<K, V>(); for ((k, v) in this) if (predicate(v)) m.put(k, v); return m }
fun <K, V, R> HashMap<K, V>.mapValues(transform: (MapEntry__<K, V>) -> R): HashMap<K, R> { val m = HashMap<K, R>(); for ((k, v) in this) m.put(k, transform(MapEntry__(k, v))); return m }
fun <K, V, R> HashMap<K, V>.mapKeys(transform: (MapEntry__<K, V>) -> R): HashMap<R, V> { val m = HashMap<R, V>(); for ((k, v) in this) m.put(transform(MapEntry__(k, v)), v); return m }
"""
private val SET_COPIES = setOf("toSet", "toMutableSet", "toHashSet")
/** Functions of lists that the backend implements itself or that are in [LIST_EXT]: also reached through `toList()`. */
private val LIST_MEMBER_NAMES = setOf("map", "filter", "forEach", "forEachIndexed", "count", "sumOf", "sum", "indexOfFirst", "indexOfLast", "first", "last", "firstOrNull", "lastOrNull", "sorted", "sortedDescending", "sortedBy", "sortedByDescending", "sortedWith", "reversed", "withIndex")
val COLLECTION_FUN_NAMES: Set<String> = LIST_MEMBER_NAMES + "asFlow" + Regex("""fun <[^>]*> ArrayList<.*?>\??\.(?:kxp_|kxAll_)?(\w+)\(""").findAll(COLLECTION_FUNS).map { it.groupValues[1] }.toSet() +
    setOf("slice", "groupingBy", "union", "intersect", "subtract", "zip", "random", "randomOrNull", "shuffled", "indexOf", "lastIndexOf") + SET_COPIES + MORE_LIST_FUN_NAMES - LIST_CHANGES // A change of the copy would be lost.
private val COLLECTION_FUNS_USE = Regex("""\.(${(COLLECTION_FUN_NAMES - "forEach" - "indexOf" - "lastIndexOf" - SET_COPIES + listOf("removeAll", "retainAll", "reverse", "filterIsInstance", "filterKeys", "filterValues", "mapValues", "mapKeys")).joinToString("|")})\s*[({<]|\.entries\b""")

/** `Comparator`, `compareBy` and the list functions that take a comparator. `Comparator { a, b -> }` is a function here. */
const val COMPARATORS = """
interface Comparator<T> { fun compare(a: T, b: T): Int }
class KxComparator__<T>(val comparison: (T, T) -> Int) : Comparator<T> { override fun compare(a: T, b: T): Int = comparison(a, b) }
fun <T> Comparator(comparison: (T, T) -> Int): Comparator<T> = KxComparator__<T>(comparison)
fun <K> compareValues(a: K, b: K): Int { if (a == null) return if (b == null) 0 else -1; if (b == null) return 1; return a.compareTo(b) }
fun <T, K> compareValuesBy(a: T, b: T, selector: (T) -> K): Int = compareValues(selector(a), selector(b))
fun <T, K> compareBy(selector: (T) -> K): Comparator<T> = KxComparator__<T>({ a, b -> compareValues(selector(a), selector(b)) })
fun <T, K> compareByDescending(selector: (T) -> K): Comparator<T> = KxComparator__<T>({ a, b -> compareValues(selector(b), selector(a)) })
fun <T> naturalOrder(): Comparator<T> = KxComparator__<T>({ a, b -> a.compareTo(b) })
fun <T> reverseOrder(): Comparator<T> = KxComparator__<T>({ a, b -> b.compareTo(a) })
fun <T, K> Comparator<T>.thenBy(selector: (T) -> K): Comparator<T> { val c = this; return KxComparator__<T>({ a, b -> val x = c.compare(a, b); if (x != 0) x else compareValues(selector(a), selector(b)) }) }
fun <T, K> Comparator<T>.thenByDescending(selector: (T) -> K): Comparator<T> { val c = this; return KxComparator__<T>({ a, b -> val x = c.compare(a, b); if (x != 0) x else compareValues(selector(b), selector(a)) }) }
fun <T> Comparator<T>.then(comparator: Comparator<T>): Comparator<T> { val c = this; return KxComparator__<T>({ a, b -> val x = c.compare(a, b); if (x != 0) x else comparator.compare(a, b) }) }
fun <T> Comparator<T>.thenDescending(comparator: Comparator<T>): Comparator<T> { val c = this; return KxComparator__<T>({ a, b -> val x = c.compare(a, b); if (x != 0) x else comparator.compare(b, a) }) }
fun <T> Comparator<T>.thenComparator(comparison: (T, T) -> Int): Comparator<T> { val c = this; return KxComparator__<T>({ a, b -> val x = c.compare(a, b); if (x != 0) x else comparison(a, b) }) }
fun <T> Comparator<T>.reversed(): Comparator<T> { val c = this; return KxComparator__<T>({ a, b -> c.compare(b, a) }) }
// In-place stable merge sort.
fun <T> ArrayList<T>.kxMergeSortWith(tmp: ArrayList<T>, lo: Int, hi: Int, c: Comparator<T>) {
    if (hi - lo < 2) return
    val mid = (lo + hi) / 2
    kxMergeSortWith(tmp, lo, mid, c); kxMergeSortWith(tmp, mid, hi, c)
    var i = lo; var j = mid; var k = lo
    while (k < hi) {
        if (j >= hi || (i < mid && c.compare(get(i), get(j)) <= 0)) { tmp[k] = get(i); i++ } else { tmp[k] = get(j); j++ }
        k++
    }
    k = lo
    while (k < hi) { this[k] = tmp[k]; k++ }
}
fun <T> ArrayList<T>.sortWith(comparator: Comparator<T>) { val tmp = ArrayList<T>(); for (x in this) tmp.add(x); kxMergeSortWith(tmp, 0, size, comparator) }
fun <T> ArrayList<T>.sortedWith(comparator: Comparator<T>): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.sortWith(comparator); return r }
fun <T> ArrayList<T>.maxWith(comparator: Comparator<T>): T { if (size == 0) throw NoSuchElementException(); var m = get(0); var i = 1; while (i < size) { val x = get(i); if (comparator.compare(m, x) < 0) m = x; i++ }; return m }
fun <T> ArrayList<T>.minWith(comparator: Comparator<T>): T { if (size == 0) throw NoSuchElementException(); var m = get(0); var i = 1; while (i < size) { val x = get(i); if (comparator.compare(m, x) > 0) m = x; i++ }; return m }
"""
private const val COMPARATORS_NULLABLE = """
fun <T> ArrayList<T>.maxWithOrNull(comparator: Comparator<T>): T? = if (size == 0) null else maxWith(comparator)
fun <T> ArrayList<T>.minWithOrNull(comparator: Comparator<T>): T? = if (size == 0) null else minWith(comparator)
"""
private val COMPARATORS_USE = Regex("""\b(Comparator|compareBy\w*|compareValues\w*|thenBy\w*|sort(ed)?With|(max|min)With\w*|naturalOrder|reverseOrder)\b""")
/** List functions whose lambda argument is a comparator (SAM conversion). */
val COMPARATOR_FUN_NAMES = setOf("sortWith", "sortedWith", "maxWith", "minWith", "maxWithOrNull", "minWithOrNull")

/** `buildString { }`, `buildList { }`, `buildSet { }`, `buildMap { }`. */
private val BUILDERS = listOf(
    "buildString" to """
fun buildString(builderAction: StringBuilder.() -> Unit): String { val r = StringBuilder(); r.builderAction(); return r.toString() }
""", "buildList" to """
fun <E> buildList(builderAction: MutableList<E>.() -> Unit): List<E> { val r = ArrayList<E>(); r.builderAction(); return r }
""", "buildSet" to """
fun <E> buildSet(builderAction: MutableSet<E>.() -> Unit): Set<E> { val r = HashSet<E>(); r.builderAction(); return r }
""", "buildMap" to """
fun <K, V> buildMap(builderAction: MutableMap<K, V>.() -> Unit): Map<K, V> { val r = HashMap<K, V>(); r.builderAction(); return r }
""")

/** `indices` / `lastIndex` of lists, arrays and strings as extension properties. */
const val INDICES = """
val <T> ArrayList<T>.indices: IntRange get() = IntRange(0, size - 1)
val <T> ArrayList<T>.lastIndex: Int get() = size - 1
val <T> Array<T>.indices: IntRange get() = IntRange(0, size - 1)
val <T> ArrayDeque<T>.indices: IntRange get() = IntRange(0, size - 1)
val <T> Array<T>.lastIndex: Int get() = size - 1
val String.indices: IntRange get() = IntRange(0, length - 1)
val String.lastIndex: Int get() = length - 1
"""
/** The same for the primitive arrays that the program [src] names. */
private fun arrayIndices(src: String): String = listOf("Int", "Long", "Double", "Float", "Byte", "Char", "Boolean", "UInt", "ULong").filter { src.contains("${it}Array", ignoreCase = true) }
    .joinToString("") { "val ${it}Array.indices: IntRange get() = IntRange(0, size - 1)\nval ${it}Array.lastIndex: Int get() = size - 1\n" }
private val INDICES_USE = Regex("""\b(indices|lastIndex)\b""")

/** `Array(n) { init }`, `List(n) { }`, `MutableList(n) { }`: arrays of references are lists. */
const val LIST_INIT = """
fun <T> Array(size: Int, init: (Int) -> T): ArrayList<T> { val r = ArrayList<T>(); var i = 0; while (i < size) { r.add(init(i)); i++ }; return r }
fun <T> List(size: Int, init: (Int) -> T): ArrayList<T> { val r = ArrayList<T>(); var i = 0; while (i < size) { r.add(init(i)); i++ }; return r }
fun <T> MutableList(size: Int, init: (Int) -> T): ArrayList<T> { val r = ArrayList<T>(); var i = 0; while (i < size) { r.add(init(i)); i++ }; return r }
"""
private val LIST_INIT_USE = Regex("""\b(Array|List|MutableList)\s*(<[^>]*>)?\s*\(""")

/** `toTypedArray()` (a copy: `Array<T>` is a list here), `fold` over primitive arrays, `CharArray.concatToString()`, `String.toCharArray()`, `String.indexOfAny(CharArray)`. */
val ARRAY_MORE = """
fun <T> ArrayList<T>.toTypedArray(): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); return r }
fun CharArray.concatToString(): String { val sb = StringBuilder(); for (c in this) sb.append(c); return sb.toString() }
fun String.toCharArray(): CharArray { val r = CharArray(length); var i = 0; while (i < length) { r[i] = this[i]; i++ }; return r }
fun String.indexOfAny(chars: CharArray, startIndex: Int = 0): Int { var i = if (startIndex < 0) 0 else startIndex; while (i < length) { val c = this[i]; for (x in chars) if (c == x) return i; i++ }; return -1 }
""" + listOf("Int", "Long", "Byte", "Double", "Float", "Char", "Boolean", "UInt", "ULong").joinToString("\n") {
    "fun <R> ${it}Array.fold(initial: R, operation: (R, $it) -> R): R { var acc = initial; for (x in this) acc = operation(acc, x); return acc }"
} + "\n"
private val ARRAY_MORE_USE = Regex("""\.(toTypedArray|fold|toCharArray|concatToString|indexOfAny)\s*[(<]""")

/** `arrayOfNulls<T>(n)`: arrays of references are lists; elements start as null. */
const val ARRAY_OF_NULLS = """
fun <T> arrayOfNulls(size: Int): ArrayList<T?> { val r = ArrayList<T?>(); var i = 0; while (i < size) { r.add(null); i++ }; return r }
"""
private val ARRAY_OF_NULLS_USE = Regex("""\barrayOfNulls\b""")

/** Scope functions taking a function value (literal lambdas of `let`/`also`/`run` are lowered in the backend). */
const val SCOPE_FUNS = """
fun <T> T.apply(block: T.() -> Unit): T { block(this); return this }
fun <T> T.also(block: (T) -> Unit): T { block(this); return this }
fun <T, R> T.let(block: (T) -> R): R = block(this)
fun <T, R> T.run(block: T.() -> R): R = block(this)
fun <T, R> with(receiver: T, block: T.() -> R): R = block(receiver)
fun <T> T.takeIf(predicate: (T) -> Boolean): T? { if (predicate(this)) return this; return null }
fun <T> T.takeUnless(predicate: (T) -> Boolean): T? { if (predicate(this)) return null; return this }
"""
private val SCOPE_USE = Regex("""\.(apply|run)\s*[({]|\.(also|let|takeIf|takeUnless)\s*\(|\bwith\s*\(""")

/** `lazy { }`: computes the value on first use (single-threaded; `by lazy(LazyThreadSafetyMode.X) { }` drops the mode).
 * `by lazy { }` reads `.value` (see Parser.delegated). */
const val LAZY = """
class Lazy<T>(val initializer: () -> T) {
    private var done = false
    private var cached: ArrayList<T> = ArrayList<T>()
    val value: T get() { if (!done) { cached.add(initializer()); done = true }; return cached.get(0) }
    fun isInitialized(): Boolean = done
    override fun toString(): String = if (done) "" + cached.get(0) else "Lazy value not initialized yet."
}
fun <T> lazy(initializer: () -> T): Lazy<T> = Lazy(initializer)
fun <T> lazyOf(value: T): Lazy<T> = Lazy({ value })
"""
private val LAZY_USE = Regex("""\blazy(Of)?\b""")

/** `map.getValue(key)`, also behind properties delegated to a map. */
const val MAP_GET_VALUE = """
fun <K, V> HashMap<K, V>.getValue(key: K): V {
    if (!containsKey(key)) throw NoSuchElementException("Key " + key + " is missing in the map.")
    return get(key) as V
}
"""
private val MAP_GET_VALUE_USE = Regex("""\.getValue\(|\bby\b""")

/**
 * The map behind `HashMap<K, V>` when the runtime's map does not take the types: keys other than integers, Char and
 * String, or nullable primitive values (see NativeBackend.mapTy). The entries are kept in insertion order in [nodes]
 * (null: removed); `heads` and `nexts` are the chains of a bucket, as positions in [nodes] plus one (0: the end).
 */
const val OBJECT_MAP = """
class MapNode__<K, V>(val key: K, var value: V, val hash: Int) {
    operator fun component1(): K = key
    operator fun component2(): V = value
    override fun toString(): String = "" + key + "=" + value
}
class MapIterator__<K, V>(val nodes: ArrayList<MapNode__<K, V>?>) {
    var i = 0
    fun hasNext(): Boolean { while (i < nodes.size && nodes[i] == null) i++; return i < nodes.size }
    fun next(): MapNode__<K, V> { if (!hasNext()) throw NoSuchElementException(); i++; return nodes[i - 1]!! }
}
class HashMap__<K, V>() {
    var nodes = ArrayList<MapNode__<K, V>?>()
    var nexts = ArrayList<Int>()
    var heads = IntArray(8)
    var count = 0
    val size: Int get() = count
    val entries: ArrayList<MapNode__<K, V>> get() { val r = ArrayList<MapNode__<K, V>>(); for (n in nodes) if (n != null) r.add(n); return r }
    val keys: ArrayList<K> get() { val r = ArrayList<K>(); for (n in nodes) if (n != null) r.add(n.key); return r }
    val values: ArrayList<V> get() { val r = ArrayList<V>(); for (n in nodes) if (n != null) r.add(n.value); return r }
    fun find(key: K): Int {
        val h = key.hashCode()
        var i = heads[(h xor (h ushr 16)) and (heads.size - 1)]
        while (i != 0) {
            val n = nodes[i - 1]
            if (n != null && n.hash == h && (n.key == key || (n.key != n.key && key != key))) return i - 1
            i = nexts[i - 1]
        }
        return -1
    }
    fun link(n: MapNode__<K, V>) {
        val s = (n.hash xor (n.hash ushr 16)) and (heads.size - 1)
        nodes.add(n); nexts.add(heads[s]); heads[s] = nodes.size
    }
    fun rebuild(buckets: Int) {
        val old = nodes
        nodes = ArrayList<MapNode__<K, V>?>(); nexts = ArrayList<Int>(); heads = IntArray(buckets)
        for (n in old) if (n != null) link(n)
    }
    operator fun get(key: K): V? { val i = find(key); if (i < 0) return null; return nodes[i]!!.value }
    operator fun set(key: K, value: V) { put(key, value) }
    fun put(key: K, value: V): V? {
        val i = find(key)
        if (i >= 0) { val n = nodes[i]!!; val old = n.value; n.value = value; return old }
        if (nodes.size == heads.size) rebuild(if (count * 2 > heads.size) heads.size * 2 else heads.size)
        link(MapNode__<K, V>(key, value, key.hashCode())); count++
        return null
    }
    fun remove(key: K): V? {
        val i = find(key)
        if (i < 0) return null
        val old = nodes[i]!!.value
        nodes[i] = null; count--
        return old
    }
    fun getOrDefault(key: K, defaultValue: V): V { val i = find(key); if (i < 0) return defaultValue; return nodes[i]!!.value }
    fun getValue(key: K): V { val i = find(key); if (i < 0) throw NoSuchElementException("Key " + key + " is missing in the map."); return nodes[i]!!.value }
    fun containsKey(key: K): Boolean = find(key) >= 0
    operator fun contains(key: K): Boolean = find(key) >= 0
    fun isEmpty(): Boolean = count == 0
    fun isNotEmpty(): Boolean = count != 0
    fun clear() { count = 0; nodes = ArrayList<MapNode__<K, V>?>(); nexts = ArrayList<Int>(); heads = IntArray(8) }
    operator fun iterator(): MapIterator__<K, V> = MapIterator__<K, V>(nodes)
    override fun toString(): String {
        val sb = StringBuilder(); sb.append("{"); var first = true
        for (n in nodes) if (n != null) { if (!first) sb.append(", "); first = false; sb.append(n.toString()) }
        sb.append("}"); return sb.toString()
    }
    override fun hashCode(): Int { var h = 0; for (n in nodes) if (n != null) h += n.hash xor n.value.hashCode(); return h }
    fun equals(o: HashMap__<K, V>): Boolean {
        if (o.size != size) return false
        for (n in nodes) if (n != null) { val i = o.find(n.key); if (i < 0 || o.nodes[i]!!.value != n.value) return false }
        return true
    }
}
"""

/** Further functions of maps. */
const val MAP_FUNS = """
data class MapEntry__<K, V>(val key: K, val value: V) { override fun toString(): String = "" + key + "=" + value }
fun <K, V> HashMap<K, V>.toList(): ArrayList<Pair<K, V>> { val r = ArrayList<Pair<K, V>>(); for ((k, v) in this) r.add(Pair(k, v)); return r }
fun <K, V> HashMap<K, V>.kxEntries(): ArrayList<MapEntry__<K, V>> { val r = ArrayList<MapEntry__<K, V>>(); for ((k, v) in this) r.add(MapEntry__(k, v)); return r }
fun <K, V> emptyMap(): HashMap<K, V> = HashMap<K, V>()
fun <K, V> HashMap<K, V>?.orEmpty(): HashMap<K, V> = if (this == null) HashMap<K, V>() else this
fun <K, V> HashMap<K, V>?.isNullOrEmpty(): Boolean = this == null || this.size == 0
fun <K, V> HashMap<K, V>.contains(key: K): Boolean = containsKey(key)
fun <K, V> HashMap<K, V>.containsValue(value: V): Boolean { for ((k, v) in this) if (v == value) return true; return false }
fun <K, V> HashMap<K, V>.getOrElse(key: K, defaultValue: () -> V): V = get(key) ?: defaultValue()
fun <K, V> HashMap<K, V>.getOrPut(key: K, defaultValue: () -> V): V { if (get(key) != null) return get(key)!!; val v = defaultValue(); put(key, v); return v }
fun <K, V> HashMap<K, V>.putAll(from: HashMap<K, V>) { for ((k, v) in from) put(k, v) }
fun <K, V> HashMap<K, V>.plusMap(map: HashMap<K, V>): HashMap<K, V> { val m = HashMap<K, V>(); m.putAll(this); m.putAll(map); return m }
fun <K, V> HashMap<K, V>.plus(pair: Pair<K, V>): HashMap<K, V> { val m = HashMap<K, V>(); m.putAll(this); m.put(pair.first, pair.second); return m }
fun <K, V> HashMap<K, V>.minus(key: K): HashMap<K, V> { val m = HashMap<K, V>(); m.putAll(this); m.remove(key); return m }
fun <K, V> HashMap<K, V>.plusAssign(pair: Pair<K, V>) { put(pair.first, pair.second) }
fun <K, V> HashMap<K, V>.minusAssign(key: K) { remove(key) }
fun <K, V> HashMap<K, V>.kxAll_putAll(pairs: ArrayList<Pair<K, V>>) { for (p in pairs) put(p.first, p.second) }
fun <K, V> HashMap<K, V>.kxAll_plusAssign(pairs: ArrayList<Pair<K, V>>) { for (p in pairs) put(p.first, p.second) }
fun <K, V> HashMap<K, V>.kxAll_plus(pairs: ArrayList<Pair<K, V>>): HashMap<K, V> { val m = HashMap<K, V>(); m.putAll(this); for (p in pairs) m.put(p.first, p.second); return m }
fun <K, V> HashMap<K, V>.kxAll_minusAssign(keys: ArrayList<K>) { for (k in keys) remove(k) }
fun <K, V> HashMap<K, V>.kxAll_minus(keys: ArrayList<K>): HashMap<K, V> { val m = HashMap<K, V>(); m.putAll(this); for (k in keys) m.remove(k); return m }
fun <K, V> HashMap<K, V>.toMap(): HashMap<K, V> { val m = HashMap<K, V>(); m.putAll(this); return m }
fun <K, V> HashMap<K, V>.toMutableMap(): HashMap<K, V> { val m = HashMap<K, V>(); m.putAll(this); return m }
"""
private val MAP_FUNS_USE = Regex("""\bmapOf\b|\bbuildMap\b|\bemptyMap\b|\b\w+[mM]apOf\b|\b(Hash|LinkedHash|Mutable)?Map\s*[<(]|\bMap\.Entry\b|\bMutableEntry\b|\.(groupBy|associate\w*|to(Mutable)?Map|mapValues|mapKeys)\s*[({]""")

/** What a delegate sees of its property (only the name), the delegate interfaces and `Delegates`. */
const val PROPERTIES = """
class KProperty(val name: String) {
    override fun toString(): String = "property " + name + " (Kotlin reflection is not available)"
}
interface ReadOnlyProperty<T, V> { operator fun getValue(thisRef: T, property: KProperty): V }
interface ReadWriteProperty<T, V> {
    operator fun getValue(thisRef: T, property: KProperty): V
    operator fun setValue(thisRef: T, property: KProperty, value: V)
}
class KxNotNull<T> {
    private val slot = ArrayList<T>()
    operator fun getValue(thisRef: Any?, property: KProperty): T {
        if (slot.size == 0) throw IllegalStateException("Property " + property.name + " should be initialized before get.")
        return slot.get(0)
    }
    operator fun setValue(thisRef: Any?, property: KProperty, value: T) { if (slot.size > 0) slot.removeAt(0); slot.add(value) }
}
class KxObservable<T>(var current: T, val onChange: (KProperty, T, T) -> Unit) {
    operator fun getValue(thisRef: Any?, property: KProperty): T = current
    operator fun setValue(thisRef: Any?, property: KProperty, value: T) { val old = current; current = value; onChange(property, old, value) }
}
class KxVetoable<T>(var current: T, val onChange: (KProperty, T, T) -> Boolean) {
    operator fun getValue(thisRef: Any?, property: KProperty): T = current
    operator fun setValue(thisRef: Any?, property: KProperty, value: T) { if (onChange(property, current, value)) current = value }
}
object Delegates {
    fun <T> notNull(): KxNotNull<T> = KxNotNull<T>()
    fun <T> observable(initialValue: T, onChange: (KProperty, T, T) -> Unit): KxObservable<T> = KxObservable<T>(initialValue, onChange)
    fun <T> vetoable(initialValue: T, onChange: (KProperty, T, T) -> Boolean): KxVetoable<T> = KxVetoable<T>(initialValue, onChange)
}
"""
private val PROPERTIES_USE = Regex("""\bK(Mutable)?Property[01]?\b|\bRead(Only|Write)Property\b|\bDelegates\b""")

/** `Any()`: a plain object with identity equality (an empty class, typed as `Any`). */
const val ANY_OBJ = """
class KtAnyObject
fun Any(): Any = KtAnyObject()
"""
private val ANY_OBJ_USE = Regex("""\bAny\s*\(\s*\)""")

/** `maxOf` / `minOf` of two values (monomorphized per argument type). */
const val MIN_MAX = """
fun <T> maxOf(a: T, b: T): T = kxMax(a, b)
fun <T> minOf(a: T, b: T): T = kxMin(a, b)
"""
private val MIN_MAX_USE = Regex("""\b(maxOf|minOf)\s*\(""")

/** `emptyList()` / `emptyArray()` as an empty `ArrayList<T>` (`Array<T>` is a list here). */
const val EMPTY_LIST = """
fun <T> emptyList(): ArrayList<T> = ArrayList<T>()
fun <T> emptyArray(): ArrayList<T> = ArrayList<T>()
"""
private val EMPTY_LIST_USE = Regex("""\bempty(List|Array)\s*[<(]""")

/** Kotlin/Native memory model queries: ZKotlin has one memory model, reported as the new ("experimental") one. */
const val MEMORY_MODEL = """
enum class MemoryModel { STRICT, RELAXED, EXPERIMENTAL }
object Platform {
    val memoryModel: MemoryModel get() = MemoryModel.EXPERIMENTAL
}
fun isExperimentalMM(): Boolean = true
"""
private val MEMORY_MODEL_USE = Regex("""\bisExperimentalMM\b|\bPlatform\.memoryModel\b|\bMemoryModel\.""")

/** `X::class`: a minimal KClass (names only; no other reflection). */
const val KCLASS = """
data class KClass(val simpleName: String?, val qualifiedName: String?) {
    override fun toString(): String = "class " + (qualifiedName ?: simpleName ?: "")
}
"""
private val KCLASS_USE = Regex("""::\s*class\b""")


private val STRING_EXT = """
fun String.substring(startIndex: Int, endIndex: Int = this.length): String {
    if (startIndex < 0 || endIndex > length || startIndex > endIndex) throw IndexOutOfBoundsException("begin " + startIndex + ", end " + endIndex + ", length " + length)
    val sb = StringBuilder()
    var i = startIndex
    while (i < endIndex) { sb.append(kxStrChar(this, i)); i++ }
    return sb.toString()
}
fun kxReversed(s: String): String {
    val sb = StringBuilder(); var end = s.length
    while (end > 0) {
        var from = end - 1
        // The continuation bytes of a character of several bytes keep their order.
        while (from > 0 && s[from] >= '\uDC80' && s[from] < '\uDCC0') from--
        var i = from
        while (i < end) { sb.append(s[i]); i++ }
        end = from
    }
    return sb.toString()
}
var kt_parseOk = false
fun kt_parseLong(s: String, min: Long, max: Long): Long {
    kt_parseOk = false
    if (s.length == 0) return 0L
    var i = 0
    var neg = false
    if (s[0] == '-' || s[0] == '+') { neg = s[0] == '-'; i = 1; if (s.length == 1) return 0L }
    var v = 0L
    while (i < s.length) {
        val c = s[i]
        if (c < '0' || c > '9') return 0L
        val d = (c - '0').toLong()
        if (neg) { if (v < (min + d) / 10L) return 0L; v = v * 10L - d } else { if (v > (max - d) / 10L) return 0L; v = v * 10L + d }
        i++
    }
    kt_parseOk = true
    return v
}
fun String.toLong(): Long { val v = kt_parseLong(this, -9223372036854775807L - 1L, 9223372036854775807L); if (!kt_parseOk) throw NumberFormatException("For input string: \"" + this + "\""); return v }
fun String.toInt(): Int { val v = kt_parseLong(this, -2147483648L, 2147483647L); if (!kt_parseOk) throw NumberFormatException("For input string: \"" + this + "\""); return v.toInt() }
"""
private val STRING_NULLABLE = """
fun String.toLongOrNull(): Long? { val v = kt_parseLong(this, -9223372036854775807L - 1L, 9223372036854775807L); if (!kt_parseOk) return null; return v }
fun String.toIntOrNull(): Int? { val v = kt_parseLong(this, -2147483648L, 2147483647L); if (!kt_parseOk) return null; return v.toInt() }
"""
private val STRING_NULLABLE_USE = Regex("""\.to(Int|Long)OrNull\(""")
private val STRING_EXT_USE = Regex("""\.(substring|toInt|toLong|toIntOrNull|toLongOrNull)\(|\b(StringBuilder|buildString)\b""")

/** Common String functions (byte-wise over the UTF-8 representation; case mapping is ASCII only). */
const val STRING_MORE = """
fun String.isEmpty(): Boolean = kxStrBytes(this) == 0
fun String.isNotEmpty(): Boolean = kxStrBytes(this) != 0
fun String.kxMatchAt(s: String, at: Int): Boolean {
    val n = kxStrBytes(s)
    if (at < 0 || at + n > kxStrBytes(this)) return false
    var i = 0
    while (i < n) { if (kxStrByte(this, at + i) != kxStrByte(s, i)) return false; i++ }
    return true
}
fun String.indexOf(s: String, startIndex: Int = 0): Int {
    var i = if (startIndex < 0) 0 else startIndex
    val last = kxStrBytes(this) - kxStrBytes(s)
    while (i <= last) { if (kxMatchAt(s, i)) return i; i++ }
    return -1
}
fun String.lastIndexOf(s: String, startIndex: Int = this.length): Int {
    var i = kxStrBytes(this) - kxStrBytes(s)
    if (startIndex < i) i = startIndex
    while (i >= 0) { if (kxMatchAt(s, i)) return i; i-- }
    return -1
}
fun String.contains(s: String): Boolean = indexOf(s) >= 0
fun String.startsWith(s: String): Boolean = kxMatchAt(s, 0)
fun String.endsWith(s: String): Boolean = kxMatchAt(s, kxStrBytes(this) - kxStrBytes(s))
fun kxIsWs(c: Char): Boolean = c == ' ' || c == '\t' || c == '\n' || c == '\r'
fun String.trim(): String {
    var a = 0; var b = length
    while (a < b && kxIsWs(this[a])) a++
    while (b > a && kxIsWs(this[b - 1])) b--
    return substring(a, b)
}
fun String.isBlank(): Boolean = trim().length == 0
fun String.lowercase(): String { val sb = StringBuilder(); for (c in this) sb.append(if (c >= 'A' && c <= 'Z') c + 32 else c); return sb.toString() }
fun String.uppercase(): String { val sb = StringBuilder(); for (c in this) sb.append(if (c >= 'a' && c <= 'z') c - 32 else c); return sb.toString() }
fun String.replace(old: String, new: String): String {
    val sb = StringBuilder()
    var i = 0
    if (old.length == 0) { sb.append(new); while (i < length) { sb.append(this[i]); sb.append(new); i++ }; return sb.toString() }
    while (true) {
        val j = indexOf(old, i)
        if (j < 0) { sb.append(substring(i)); break }
        sb.append(substring(i, j)); sb.append(new); i = j + old.length
    }
    return sb.toString()
}
fun String.split(delim: String): List<String> {
    val r = ArrayList<String>()
    var i = 0
    if (delim.length == 0) { r.add(""); while (i < length) { r.add(substring(i, i + 1)); i++ }; r.add(""); return r }
    while (true) {
        val j = indexOf(delim, i)
        if (j < 0) { r.add(substring(i)); break }
        r.add(substring(i, j)); i = j + delim.length
    }
    return r
}
fun String.repeat(n: Int): String { val sb = StringBuilder(); var i = 0; while (i < n) { sb.append(this); i++ }; return sb.toString() }
fun String.lines(): List<String> = replace("\r\n", "\n").split("\n")
"""
private val STRING_MORE_USE = Regex("""\.(isEmpty|isNotEmpty|indexOf|lastIndexOf|contains|startsWith|endsWith|trim|isBlank|lowercase|uppercase|replace|split|repeat|lines)\(|"\s*!?in\b""")

/**
 * Text functions beyond [STRING_MORE], number parsing and `coerceIn` (case mapping and character classes are ASCII only).
 * `kxaN_name` is the overload of `name` that takes N arguments; the backend picks it by their count.
 */
const val TEXT_FUNS = """
fun String.padStart(length: Int, padChar: Char = ' '): String {
    if (length < 0) throw IllegalArgumentException("Desired length " + length + " is less than zero.")
    val sb = StringBuilder(); var i = this.length
    while (i < length) { sb.append(padChar); i++ }
    sb.append(this); return sb.toString()
}
fun String.padEnd(length: Int, padChar: Char = ' '): String {
    if (length < 0) throw IllegalArgumentException("Desired length " + length + " is less than zero.")
    val sb = StringBuilder(); sb.append(this); var i = this.length
    while (i < length) { sb.append(padChar); i++ }
    return sb.toString()
}
fun String.substringBefore(delimiter: String, missingDelimiterValue: String = this): String { val i = indexOf(delimiter); return if (i < 0) missingDelimiterValue else substring(0, i) }
fun String.substringAfter(delimiter: String, missingDelimiterValue: String = this): String { val i = indexOf(delimiter); return if (i < 0) missingDelimiterValue else substring(i + delimiter.length) }
fun String.substringBeforeLast(delimiter: String, missingDelimiterValue: String = this): String { val i = lastIndexOf(delimiter); return if (i < 0) missingDelimiterValue else substring(0, i) }
fun String.substringAfterLast(delimiter: String, missingDelimiterValue: String = this): String { val i = lastIndexOf(delimiter); return if (i < 0) missingDelimiterValue else substring(i + delimiter.length) }
fun String.removePrefix(prefix: String): String = if (startsWith(prefix)) substring(prefix.length) else this
fun String.removeSuffix(suffix: String): String = if (endsWith(suffix)) substring(0, length - suffix.length) else this
fun String.kxa1_removeSurrounding(delimiter: String): String = kxa2_removeSurrounding(delimiter, delimiter)
fun String.kxa2_removeSurrounding(prefix: String, suffix: String): String =
    if (length >= prefix.length + suffix.length && startsWith(prefix) && endsWith(suffix)) substring(prefix.length, length - suffix.length) else this
fun String.replaceFirst(oldValue: String, newValue: String): String { val i = indexOf(oldValue); return if (i < 0) this else substring(0, i) + newValue + substring(i + oldValue.length) }
fun <R> String.replaceFirstChar(transform: (Char) -> R): String = if (length == 0) this else "" + transform(this[0]) + substring(1)
fun String.trimStart(): String { var i = 0; while (i < length && kxIsWs(this[i])) i++; return substring(i) }
fun String.trimEnd(): String { var i = length; while (i > 0 && kxIsWs(this[i - 1])) i--; return substring(0, i) }
fun String.kxp_trimStart(predicate: (Char) -> Boolean): String { var i = 0; while (i < length && predicate(this[i])) i++; return substring(i) }
fun String.kxp_trimEnd(predicate: (Char) -> Boolean): String { var i = length; while (i > 0 && predicate(this[i - 1])) i--; return substring(0, i) }
fun String.kxp_trim(predicate: (Char) -> Boolean): String = kxp_trimStart(predicate).kxp_trimEnd(predicate)
fun String.kxTrim(chars: String, start: Boolean, end: Boolean): String {
    var a = 0; var b = length
    if (start) while (a < b && chars.contains(this[a].toString())) a++
    if (end) while (b > a && chars.contains(this[b - 1].toString())) b--
    return substring(a, b)
}
fun String.isNotBlank(): Boolean = !isBlank()
fun String?.isNullOrEmpty(): Boolean = this == null || this.length == 0
fun String?.isNullOrBlank(): Boolean = this == null || this.isBlank()
fun String?.orEmpty(): String = if (this == null) "" else this
fun String.ifEmpty(defaultValue: () -> String): String = if (length == 0) defaultValue() else this
fun String.ifBlank(defaultValue: () -> String): String = if (isBlank()) defaultValue() else this
fun String.kxa2_equals(other: String, ignoreCase: Boolean): Boolean = if (ignoreCase) lowercase() == other.lowercase() else this == other
fun String.kxa2_compareTo(other: String, ignoreCase: Boolean): Int = if (ignoreCase) lowercase().compareTo(other.lowercase()) else compareTo(other)
fun String.kxa2_contains(other: String, ignoreCase: Boolean): Boolean = if (ignoreCase) lowercase().contains(other.lowercase()) else contains(other)
fun String.kxa2_startsWith(prefix: String, ignoreCase: Boolean): Boolean = if (ignoreCase) lowercase().startsWith(prefix.lowercase()) else startsWith(prefix)
fun String.kxa2_endsWith(suffix: String, ignoreCase: Boolean): Boolean = if (ignoreCase) lowercase().endsWith(suffix.lowercase()) else endsWith(suffix)
fun String.kxSplit(delims: ArrayList<String>, limit: Int, ignoreCase: Boolean): List<String> {
    if (limit < 0) throw IllegalArgumentException("Limit must be non-negative, but was " + limit)
    val r = ArrayList<String>(); var from = 0; var i = 0; val text = if (ignoreCase) lowercase() else this
    while (i < length && (limit == 0 || r.size < limit - 1)) {
        var n = 0
        for (d in delims) if (n == 0 && d.length > 0 && text.kxMatchAt(if (ignoreCase) d.lowercase() else d, i)) n = d.length
        if (n > 0) { r.add(substring(from, i)); i += n; from = i } else i++
    }
    r.add(substring(from)); return r
}
fun Char.isDigit(): Boolean = this >= '0' && this <= '9'
fun Char.isUpperCase(): Boolean = this >= 'A' && this <= 'Z'
fun Char.isLowerCase(): Boolean = this >= 'a' && this <= 'z'
fun Char.isLetter(): Boolean = isUpperCase() || isLowerCase()
fun Char.isLetterOrDigit(): Boolean = isLetter() || isDigit()
fun Char.isWhitespace(): Boolean = this == ' ' || (this >= '\t' && this <= '\r') || (this.code >= 28 && this.code <= 31)
fun Char.uppercaseChar(): Char = if (isLowerCase()) this - 32 else this
fun Char.lowercaseChar(): Char = if (isUpperCase()) this + 32 else this
fun Char.titlecaseChar(): Char = uppercaseChar()
fun Char.uppercase(): String = "" + uppercaseChar()
fun Char.lowercase(): String = "" + lowercaseChar()
fun Char.titlecase(): String = "" + uppercaseChar()
fun Char.digitToInt(): Int { val d = kxDigit(this, 10); if (d < 0) throw IllegalArgumentException("Char " + this + " is not a decimal digit"); return d }
fun Char.kxa1_digitToInt(radix: Int): Int { val d = kxDigit(this, kxRadix(radix)); if (d < 0) throw IllegalArgumentException("Char " + this + " is not a digit in the given radix=" + radix); return d }
fun Int.digitToChar(): Char { if (this < 0 || this > 9) throw IllegalArgumentException("Int " + this + " is not a decimal digit"); return '0' + this }
fun kxDigit(c: Char, radix: Int): Int {
    val d = if (c >= '0' && c <= '9') c - '0' else if (c >= 'a' && c <= 'z') c - 'a' + 10 else if (c >= 'A' && c <= 'Z') c - 'A' + 10 else -1
    return if (d < radix) d else -1
}
fun kxRadix(radix: Int): Int { if (radix < 2 || radix > 36) throw IllegalArgumentException("radix " + radix + " was not in valid range 2..36"); return radix }
fun Long.kxa1_toString(radix: Int): String {
    val b = kxRadix(radix).toLong(); if (this == 0L) return "0"
    val sb = StringBuilder(); var v = this
    // The digits of the negative value: it holds the smallest Long too.
    if (v > 0L) v = -v
    while (v != 0L) { val d = -(v % b).toInt(); sb.append(if (d < 10) '0' + d else 'a' + (d - 10)); v = v / b }
    if (this < 0L) sb.append('-')
    val r = sb.toString(); val o = StringBuilder(); var i = r.length - 1
    while (i >= 0) { o.append(r[i]); i-- }
    return o.toString()
}
fun Int.kxa1_toString(radix: Int): String = toLong().kxa1_toString(radix)
fun UInt.kxa1_toString(radix: Int): String = toLong().kxa1_toString(radix)
fun ULong.kxa1_toString(radix: Int): String {
    val b = kxRadix(radix).toULong(); val high = this / b
    return (if (high == 0uL) "" else high.toLong().kxa1_toString(radix)) + (this % b).toLong().kxa1_toString(radix)
}
fun kxParseUnsigned(s: String, radix: Int, max: ULong): ULong {
    val b = kxRadix(radix).toULong(); kxParseOk = false
    var i = if (s.length > 1 && s[0] == '+') 1 else 0; var v = 0uL
    if (s.length == 0) return v
    while (i < s.length) {
        val d = kxDigit(s[i], radix)
        if (d < 0 || v > (max - d.toULong()) / b) return 0uL
        v = v * b + d.toULong(); i++
    }
    kxParseOk = true; return v
}
var kxParseOk = false
fun kxParseRadix(s: String, radix: Int, min: Long, max: Long): Long {
    val b = kxRadix(radix).toLong(); kxParseOk = false
    val neg = s.length > 0 && s[0] == '-'; var i = if (neg || (s.length > 0 && s[0] == '+')) 1 else 0
    if (i == s.length) return 0L
    // Accumulates the negative value: it holds the smallest Long too.
    val limit = if (neg) min else -max; var v = 0L
    while (i < s.length) {
        val d = kxDigit(s[i], radix)
        if (d < 0 || v < (limit + d.toLong()) / b) return 0L
        v = v * b - d.toLong(); i++
    }
    kxParseOk = true; return if (neg) v else -v
}
fun kxNoNumber(s: String, radix: Int): String = "Invalid number format: '" + s + "'" + (if (radix == 10) "" else " (radix " + radix + ")")
fun String.kxa1_toInt(radix: Int): Int { val v = kxParseRadix(this, radix, -2147483648L, 2147483647L); if (!kxParseOk) throw NumberFormatException(kxNoNumber(this, radix)); return v.toInt() }
fun String.kxa1_toLong(radix: Int): Long { val v = kxParseRadix(this, radix, -9223372036854775807L - 1L, 9223372036854775807L); if (!kxParseOk) throw NumberFormatException(kxNoNumber(this, radix)); return v }
fun <T> T.coerceAtLeast(minimumValue: T): T = if (this < minimumValue) minimumValue else this
fun <T> T.coerceAtMost(maximumValue: T): T = if (this > maximumValue) maximumValue else this
fun <T> T.coerceIn(minimumValue: T, maximumValue: T): T {
    if (minimumValue > maximumValue) throw IllegalArgumentException("Cannot coerce value to an empty range: maximum " + maximumValue + " is less than minimum " + minimumValue + ".")
    return if (this < minimumValue) minimumValue else if (this > maximumValue) maximumValue else this
}
/* Correctly rounded decimal to binary: the exact decimal value, up to 800 digits, is shifted into [2^(bits-1), 2^bits) and
   rounded once. Values of at most 15 digits with a small power of ten need one exact multiplication or division. */
class KxDec(val d: IntArray, var n: Int, var dp: Int) {
    var sticky = false
    fun trim() { while (n > 0 && d[n - 1] == 0) n--; if (n == 0) dp = 0 }
    fun shr(k: Int) {
        var acc = 0L; var r = 0; var w = 0; val mask = (1L shl k) - 1L
        while (acc shr k == 0L) { if (r < n) { acc = acc * 10L + d[r].toLong() } else { if (acc == 0L) { n = 0; return }; acc = acc * 10L }; r++ }
        dp -= r - 1
        while (true) {
            val q = (acc shr k).toInt(); acc = acc and mask
            if (w < d.size) { d[w] = q; w++ } else if (q > 0) sticky = true
            if (r < n) { acc = acc * 10L + d[r].toLong(); r++ } else { if (acc == 0L) break; acc = acc * 10L }
        }
        n = w; trim()
    }
    fun shl1(k: Int) {
        // The product has at most `extra` more digits: 2^k < 10^extra.
        val extra = k * 3 / 10 + 1; val o = IntArray(n + extra); var c = 0L; var i = n - 1
        while (i >= 0) { c += d[i].toLong() shl k; o[i + extra] = (c % 10L).toInt(); c = c / 10L; i-- }
        i = extra - 1
        while (i >= 0) { o[i] = (c % 10L).toInt(); c = c / 10L; i-- }
        var z = 0; while (z < o.size && o[z] == 0) z++
        dp += extra - z; n = 0; i = z
        while (i < o.size) { if (n < d.size) { d[n] = o[i]; n++ } else if (o[i] > 0) sticky = true; i++ }
        trim()
    }
    fun rounded(): Long {
        var v = 0L; var i = 0
        while (i < dp) { v = v * 10L + (if (i < n) d[i] else 0).toLong(); i++ }
        if (dp < 0 || dp >= n) return v
        val half = d[dp] == 5 && dp + 1 == n && !sticky
        return if (half) v + (v and 1L) else if (d[dp] >= 5) v + 1L else v
    }
}
fun kxParseFp(s: String, bits: Int, minExp: Int, maxExp: Int): Double {
    kxParseOk = false
    var i = 0; var end = s.length
    while (i < end && s[i] <= ' ') i++
    while (end > i && s[end - 1] <= ' ') end--
    val neg = i < end && s[i] == '-'; if (i < end && (s[i] == '-' || s[i] == '+')) i++
    val word = s.substring(i, end)
    if (word == "NaN") { kxParseOk = true; return 0.0 / 0.0 }
    if (word == "Infinity") { kxParseOk = true; return if (neg) -1.0 / 0.0 else 1.0 / 0.0 }
    val d = IntArray(800); var n = 0; var dp = 0; var seen = false; var dot = false; var sticky = false; var mant = 0L
    while (i < end) {
        val c = s[i]
        if (c == '.') { if (dot) return 0.0; dot = true } else {
            if (c < '0' || c > '9') break
            seen = true
            if (n > 0 || c != '0') {
                if (n < 800) { d[n] = c - '0'; n++; if (n <= 15) mant = mant * 10L + (c - '0').toLong() } else if (c != '0') sticky = true
                if (!dot) dp++
            } else if (dot) dp--
        }
        i++
    }
    if (!seen) return 0.0
    if (i < end && (s[i] == 'e' || s[i] == 'E')) {
        i++; val en = i < end && s[i] == '-'; if (i < end && (s[i] == '-' || s[i] == '+')) i++
        if (i == end || s[i] < '0' || s[i] > '9') return 0.0
        var e = 0
        while (i < end && s[i] >= '0' && s[i] <= '9') { if (e < 100000) e = e * 10 + (s[i] - '0'); i++ }
        dp += if (en) -e else e
    }
    if (i < end && (s[i] == 'f' || s[i] == 'F' || s[i] == 'd' || s[i] == 'D')) i++
    if (i != end) return 0.0
    kxParseOk = true
    val zero = if (neg) -0.0 else 0.0
    if (n == 0 || dp < -330) return zero
    if (dp > 310) return if (neg) -1.0 / 0.0 else 1.0 / 0.0
    val p10 = dp - n
    if (bits == 53 && n <= 15 && p10 >= -22 && p10 <= 22) {
        var p = 1.0; var k = if (p10 < 0) -p10 else p10
        while (k > 0) { p = p * 10.0; k-- }
        val v = if (p10 < 0) mant.toDouble() / p else mant.toDouble() * p
        return if (neg) -v else v
    }
    val x = KxDec(d, n, dp); x.sticky = sticky; x.trim()
    var exp = 0
    while (x.dp > 0) { val k = if (x.dp >= 9) 27 else x.dp * 3 + 1; x.shr(k); exp += k }
    while (x.dp < 0 || x.d[0] < 5) { val k = if (x.dp <= -9) 27 else if (x.dp < 0) -x.dp * 3 else 1; x.shl1(k); exp -= k }
    exp--
    if (exp < minExp) { var k = minExp - exp; exp = minExp; while (k > 27) { x.shr(27); k -= 27 }; x.shr(k) }
    if (exp > maxExp) return if (neg) -1.0 / 0.0 else 1.0 / 0.0
    var left = bits; while (left > 0) { val k = if (left > 27) 27 else left; if (x.n > 0) x.shl1(k); left -= k }
    var v = x.rounded().toDouble(); var e = exp - bits + 1
    while (e > 0) { v = v * 2.0; e-- }
    while (e < 0) { v = v / 2.0; e++ }
    if (bits == 24 && v > 3.4028234663852886E38) v = 1.0 / 0.0
    return if (neg) -v else v
}
fun String.toDouble(): Double { val v = kxParseFp(this, 53, -1022, 1023); if (!kxParseOk) throw NumberFormatException(if (isBlank()) "empty String" else "For input string: \"" + this + "\""); return v }
fun String.toFloat(): Float { val v = kxParseFp(this, 24, -126, 127); if (!kxParseOk) throw NumberFormatException(if (isBlank()) "empty String" else "For input string: \"" + this + "\""); return v.toFloat() }
"""
/** The overloads of [TEXT_FUNS] whose result is a nullable number (needs `Any`). */
const val TEXT_FUNS_NULLABLE = """
fun Char.digitToIntOrNull(): Int? { val d = kxDigit(this, 10); return if (d < 0) null else d }
fun String.toDoubleOrNull(): Double? { val v = kxParseFp(this, 53, -1022, 1023); if (!kxParseOk) return null; return v }
fun String.toFloatOrNull(): Float? { val v = kxParseFp(this, 24, -126, 127); if (!kxParseOk) return null; return v.toFloat() }
fun String.kxa1_toIntOrNull(radix: Int): Int? { val v = kxParseRadix(this, radix, -2147483648L, 2147483647L); if (!kxParseOk) return null; return v.toInt() }
fun String.kxa1_toLongOrNull(radix: Int): Long? { val v = kxParseRadix(this, radix, -9223372036854775807L - 1L, 9223372036854775807L); if (!kxParseOk) return null; return v }
"""
/** `coerceIn(range)`: with the ranges. */
const val COERCE_RANGE = """
fun Int.kxa1_coerceIn(range: IntRange): Int { if (range.isEmpty()) throw IllegalArgumentException("Cannot coerce value to an empty range: " + range + "."); return if (this < range.first) range.first else if (this > range.last) range.last else this }
fun Long.kxa1_coerceIn(range: LongRange): Long { if (range.isEmpty()) throw IllegalArgumentException("Cannot coerce value to an empty range: " + range + "."); return if (this < range.first) range.first else if (this > range.last) range.last else this }
"""
/** Names whose use alone does not need [TEXT_FUNS]: their one-argument forms are elsewhere. */
private val TEXT_BASE = setOf("equals", "compareTo", "contains", "startsWith", "endsWith", "split", "toInt", "toLong", "toIntOrNull", "toLongOrNull", "toString", "shr", "shl1", "trim", "rounded")
private val TEXT_NULLABLE_USE = Regex("""\.(to(Int|Long|Double|Float)|digitToInt)OrNull\(""")
private val TEXT_FUNS_USE = Regex("""\.(${Regex("""fun (?:<\w+> )?\w+\??\.(?:kx(?:a\d|p)_)?(\w+)\(""").findAll(TEXT_FUNS + TEXT_FUNS_NULLABLE).map { it.groupValues[1] }.toSet().filter { it !in TEXT_BASE }.joinToString("|")})\s*[({]|\.(toInt|toLong|toIntOrNull|toLongOrNull|toString|digitToInt)\(\s*[^)\s]|\bkxParseUnsigned\b|\.trim\s*(\(\s*[^)\s]|\{)|\bignoreCase\b|\.split\([^)\n]*,""")


/**
 * `String.format`: the conversions `d x X o f e E s S b c n %` with flags, width, precision and `%n$` positions, as in
 * `java.util.Formatter` with the root locale. Doubles are rounded half up from their shortest decimal form.
 */
const val STRING_FORMAT = """
fun kxFmtInsert(digits: String, point: Int, prec: Int): String {
    val sb = StringBuilder()
    if (point <= 0) sb.append('0')
    var i = 0
    while (i < point) { sb.append(if (i < digits.length) digits[i] else '0'); i++ }
    if (prec > 0) {
        sb.append('.')
        i = point
        val end = point + prec
        while (i < end) { sb.append(if (i >= 0 && i < digits.length) digits[i] else '0'); i++ }
    }
    return sb.toString()
}
fun kxFmtRound(digits: String, keep: Int): String {
    if (keep >= digits.length) return digits
    if (keep < 0) return ""
    val up = digits[keep] >= '5'
    if (!up) return digits.substring(0, keep)
    var i = keep - 1
    while (i >= 0 && digits[i] == '9') i--
    val sb = StringBuilder()
    if (i < 0) sb.append('1') else { sb.append(digits.substring(0, i)); sb.append(digits[i] + 1) }
    var z = if (i < 0) 0 else i + 1
    while (z < keep) { sb.append('0'); z++ }
    return sb.toString()
}
fun kxFmtDouble(v: Double, prec: Int, exp: Boolean): String {
    val s = v.toString()
    val digits = StringBuilder()
    var point = 0; var seen = false; var i = 0; var e = 0
    while (i < s.length && s[i] != 'E' && s[i] != 'e') {
        if (s[i] == '.') seen = true else { digits.append(s[i]); if (!seen) point++ }
        i++
    }
    if (i < s.length) e = s.substring(if (s[i + 1] == '+') i + 2 else i + 1).toInt()
    point += e
    var d = digits.toString()
    var lead = 0
    while (lead < d.length && d[lead] == '0') lead++
    d = d.substring(lead); point -= lead
    if (!exp) {
        val keep = point + prec
        val r = kxFmtRound(d, keep)
        if (keep >= 0 && r.length > (if (keep < d.length) keep else d.length)) point++
        return kxFmtInsert(r, point, prec)
    }
    if (d.length == 0) point = 1
    val r = kxFmtRound(d, prec + 1)
    if (r.length > prec + 1) point++
    val x = point - 1
    val a = if (x < 0) -x else x
    return kxFmtInsert(r, 1, prec) + (if (x < 0) "e-" else "e+") + (if (a < 10) "0" else "") + a
}
fun kxFmtRadix(v: Long, bits: Int, shift: Int): String {
    val sb = StringBuilder()
    var x = if (bits == 64) v else v and ((1L shl bits) - 1L)
    val mask = (1L shl shift) - 1L
    while (true) { sb.append("0123456789abcdef"[(x and mask).toInt()]); x = x ushr shift; if (x == 0L) break }
    val s = sb.toString()
    val r = StringBuilder()
    var i = s.length - 1
    while (i >= 0) { r.append(s[i]); i-- }
    return r.toString()
}
fun kxFmtGroup(s: String): String {
    var n = 0
    while (n < s.length && s[n] != '.') n++
    val sb = StringBuilder()
    var i = 0
    while (i < n) { if (i > 0 && (n - i) % 3 == 0) sb.append(','); sb.append(s[i]); i++ }
    sb.append(s.substring(n))
    return sb.toString()
}
fun kxFmtUpper(s: String): String { val sb = StringBuilder(); for (c in s) sb.append(if (c >= 'a' && c <= 'z') c - 32 else c); return sb.toString() }
/** A number: sign, grouping, zero padding between the sign and the digits. */
fun kxFmtSigned(neg: Boolean, body: String, flags: String, width: Int, finite: Boolean): String {
    var minus = false; var plus = false; var space = false; var zero = false; var group = false; var paren = false
    for (c in flags) { if (c == '-') minus = true; if (c == '+') plus = true; if (c == ' ') space = true; if (c == '0') zero = true; if (c == ',') group = true; if (c == '(') paren = true }
    val pre = if (neg) (if (paren) "(" else "-") else if (plus) "+" else if (space) " " else ""
    val post = if (neg && paren) ")" else ""
    val num = if (group && finite) kxFmtGroup(body) else body
    val sb = StringBuilder()
    sb.append(pre)
    if (zero && finite) { var n = pre.length + num.length + post.length; while (n < width) { sb.append('0'); n++ } }
    sb.append(num); sb.append(post)
    return sb.toString()
}
fun kxFmtMismatch(c: Char, x: Any): String = "" + c + " != " + (if (x is String) "java.lang.String" else if (x is Int) "java.lang.Integer" else if (x is Long) "java.lang.Long" else if (x is Double) "java.lang.Double" else if (x is Float) "java.lang.Float" else if (x is Boolean) "java.lang.Boolean" else if (x is Char) "java.lang.Character" else "" + x)
fun kxFmtOne(conv: Char, flags: String, width: Int, prec: Int, x: Any?): String {
    val c = if (conv >= 'A' && conv <= 'Z') conv + 32 else conv
    if (c == 'b') { val b = if (x == null) "false" else if (x is Boolean) "" + x else "true"; return if (prec >= 0 && prec < b.length) b.substring(0, prec) else b }
    if (c == 's') { val s = "" + x; return if (prec >= 0 && prec < s.length) s.substring(0, prec) else s }
    if (c != 'd' && c != 'x' && c != 'o' && c != 'f' && c != 'e' && c != 'c') throw IllegalArgumentException("Conversion = '" + conv + "'")
    if (x == null) return "null"
    if (c == 'c') {
        if (x is Char) return "" + x
        throw IllegalArgumentException(kxFmtMismatch(conv, x))
    }
    if (c == 'f' || c == 'e') {
        val v = if (x is Double) x else if (x is Float) x.toDouble() else throw IllegalArgumentException(kxFmtMismatch(conv, x))
        if (v != v) return "NaN"
        val neg = v < 0.0 || (v == 0.0 && 1.0 / v < 0.0)
        val a = if (neg) -v else v
        if (a > 1.7976931348623157E308) return kxFmtSigned(neg, "Infinity", flags, width, false)
        return kxFmtSigned(neg, kxFmtDouble(a, if (prec < 0) 6 else prec, c == 'e'), flags, width, true)
    }
    val bits = if (x is Int) 32 else if (x is Byte) 8 else 64
    val v = if (x is Int) x.toLong() else if (x is Long) x else if (x is Byte) x.toLong() else throw IllegalArgumentException(kxFmtMismatch(conv, x))
    if (c == 'd') { val s = "" + v; return kxFmtSigned(v < 0L, if (v < 0L) s.substring(1) else s, flags, width, true) }
    return kxFmtSigned(false, kxFmtRadix(v, bits, if (c == 'x') 4 else 3), flags, width, true)
}
fun String.format(vararg args: Any?): String {
    val sb = StringBuilder()
    var i = 0; var next = 0
    while (i < length) {
        if (this[i] != '%') { sb.append(this[i]); i++; continue }
        val start = i
        i++
        var num = 0; var j = i
        while (j < length && this[j] >= '0' && this[j] <= '9') { num = num * 10 + (this[j] - '0'); j++ }
        var pos = 0
        if (j > i && j < length && this[j] == '\u0024') { pos = num; i = j + 1 }
        val fs = i
        while (i < length && (this[i] == '-' || this[i] == '+' || this[i] == ' ' || this[i] == '0' || this[i] == ',' || this[i] == '(' || this[i] == '#')) i++
        val flags = this.substring(fs, i)
        var width = 0
        while (i < length && this[i] >= '0' && this[i] <= '9') { width = width * 10 + (this[i] - '0'); i++ }
        var prec = -1
        if (i < length && this[i] == '.') { i++; prec = 0; while (i < length && this[i] >= '0' && this[i] <= '9') { prec = prec * 10 + (this[i] - '0'); i++ } }
        if (i >= length) throw IllegalArgumentException("Conversion = '%'")
        val conv = this[i]
        i++
        if (conv == 'n') { sb.append('\n'); continue }
        var text = "%"
        if (conv != '%') {
            val at = if (pos > 0) pos - 1 else next
            if (pos == 0) next++
            if (at >= args.size) throw IllegalArgumentException("Format specifier '" + this.substring(start, i) + "'")
            text = kxFmtOne(conv, flags, width, prec, args[at])
        }
        if (conv >= 'A' && conv <= 'Z') text = kxFmtUpper(text)
        var left = false
        for (c in flags) if (c == '-') left = true
        var pad = width - text.length
        if (left) { sb.append(text); while (pad > 0) { sb.append(' '); pad-- } } else { while (pad > 0) { sb.append(' '); pad-- }; sb.append(text) }
    }
    return sb.toString()
}
"""
private val STRING_FORMAT_USE = Regex("""\.format\(""")

/** UTF-8 bytes of strings (strings are UTF-8 internally: a byte-wise copy; decoding goes through a C string). */
const val BYTES = """
fun String.encodeToByteArray(): ByteArray { val n = kxStrBytes(this); val b = ByteArray(n); var i = 0; while (i < n) { b[i] = kxStrByte(this, i); i++ }; return b }
fun ByteArray.decodeToString(startIndex: Int = 0, endIndex: Int = this.size): String {
    val t = ByteArray(endIndex - startIndex + 1)
    var i = startIndex
    while (i < endIndex) { t[i - startIndex] = this[i]; i++ }
    return t.usePinned { it.addressOf(0).toKString() }
}
"""
private val BYTES_USE = Regex("""\.(encodeToByteArray|decodeToString)\(""")

/**
 * `--memory=arc`: weak references and stable references, written with the compiler's `arc*` functions (NativeArc.kt).
 * `WeakReference` follows kotlin.native.ref; a `StableRef` is the C-side handle of an object (`zk_arc_handle *`).
 */
const val ARC_REFS = """
class WeakReference<T : Any>(referred: T) {
    private var cell: ArcWeak? = arcWeakOf(referred)
    fun get(): T? = arcWeakGet<T>(cell)
    val value: T? get() = get()
    fun clear() { cell = null }
}
class StableRef<T : Any>(val ptr: CPointer) {
    companion object {
        fun <T : Any> create(any: T): StableRef<T> = StableRef<T>(arcHandleOf(any))
    }
    fun asCPointer(): CPointer = ptr
    fun get(): T = arcHandleGet<T>(ptr)!!
    fun dispose() { arcHandleRelease(ptr) }
}
fun <T : Any> stableRefOf(x: T): StableRef<T> = StableRef<T>(arcHandleOf(x))
fun <T : Any> CPointer.asStableRef(): StableRef<T> = StableRef<T>(this)
"""
private val ARC_REFS_USE = Regex("""\bWeakReference\b|\bStableRef\b|\bstableRefOf\b|\basStableRef\b""")

/** The part of `kotlin.math` that is not lowered in the backend (NativeBackend.MATH_FUNS), for programs that name it. */
const val MATH = """
const val PI: Double = 3.141592653589793
const val E: Double = 2.718281828459045
val Double.absoluteValue: Double get() = abs(this)
val Float.absoluteValue: Float get() = abs(this)
val Int.absoluteValue: Int get() = abs(this)
val Long.absoluteValue: Long get() = abs(this)
val Double.sign: Double get() = if (this > 0.0) 1.0 else if (this < 0.0) 0.0 - 1.0 else this
val Float.sign: Float get() = if (this > 0.0f) 1.0f else if (this < 0.0f) 0.0f - 1.0f else this
val Int.sign: Int get() = if (this > 0) 1 else if (this < 0) 0 - 1 else 0
val Long.sign: Int get() = if (this > 0L) 1 else if (this < 0L) 0 - 1 else 0
fun <T> sign(x: T): T = x.sign
fun <T> log(x: T, base: T): T { val a = x.toDouble(); val b = base.toDouble(); return if (b <= 0.0 || b == 1.0) ln(x - x) / ln(x - x) else ln(x) / ln(base) }
fun hypot(x: Double, y: Double): Double {
    if (x.isInfinite() || y.isInfinite()) return Double.POSITIVE_INFINITY
    val a = max(abs(x), abs(y))
    // Scaled by a power of two (exact) where the squares would overflow or lose bits.
    val s = if (a > 1.0e150) 3.273390607896142E150 else if (a < 1.0e-140 && a > 0.0) 3.054936363499605E-151 else 1.0
    val u = x / s; val v = y / s
    return sqrt(u * u + v * v) * s
}
fun hypot(x: Float, y: Float): Float = hypot(x.toDouble(), y.toDouble()).toFloat()
// The algorithm of FreeBSD's `s_cbrt.c`: an estimate from the exponent, a polynomial, then one Newton step.
fun cbrt(x: Double): Double {
    if (x == 0.0 || x.isNaN() || x.isInfinite()) return x
    val small = abs(x) < 2.2250738585072014E-308
    val hx = ((if (small) x * 1.8014398509481984E16 else x).toRawBits() ushr 32).toInt() and 2147483647
    var t = Double.fromBits((hx / 3 + (if (small) 696219795 else 715094163)).toLong() shl 32)
    if (x < 0.0) t = -t
    val r = (t * t) * (t / x)
    t = t * ((1.87595182427177009643 + r * (-1.88497979543377169875 + r * 1.621429720105354466140)) + ((r * r) * r) * (-0.758397934778766047437 + r * 0.145996192886612446982))
    t = Double.fromBits((t.toRawBits() + 2147483648L) and -1073741824L)
    val q = x / (t * t)
    return t + t * ((q - t) / (t + t + q))
}
fun cbrt(x: Float): Float = cbrt(x.toDouble()).toFloat()
// Kahan's forms: the rounding error of `1 + x` cancels out.
fun ln1p(x: Double): Double { val u = 1.0 + x; return if (u == 1.0 || u.isInfinite()) x else ln(u) * x / (u - 1.0) }
fun ln1p(x: Float): Float = ln1p(x.toDouble()).toFloat()
fun expm1(x: Double): Double {
    val u = exp(x)
    return if (u == 1.0) x else if (u - 1.0 == -1.0) -1.0 else if (u.isInfinite()) u else (u - 1.0) * x / ln(u)
}
fun expm1(x: Float): Float = expm1(x.toDouble()).toFloat()
// As in Kotlin/JVM: Taylor series near zero, asymptotic forms for large values.
const val kxTaylor2: Double = 1.4901161193847656E-8
const val kxTaylorN: Double = 1.220703125E-4
fun asinh(x: Double): Double =
    if (x >= kxTaylorN) (if (x > 1.0 / kxTaylorN) (if (x > 1.0 / kxTaylor2) ln(x) + 0.6931471805599453 else ln(x * 2.0 + 1.0 / (x * 2.0))) else ln(x + sqrt(x * x + 1.0)))
    else if (x <= -kxTaylorN) -asinh(-x)
    else if (abs(x) >= kxTaylor2) x - x * x * x / 6.0 else x
fun asinh(x: Float): Float = asinh(x.toDouble()).toFloat()
fun acosh(x: Double): Double {
    if (x < 1.0) return Double.NaN
    if (x > 1.0 / kxTaylor2) return ln(x) + 0.6931471805599453
    if (x - 1.0 >= kxTaylorN) return ln(x + sqrt(x * x - 1.0))
    val y = sqrt(x - 1.0)
    return sqrt(2.0) * (if (y >= kxTaylor2) y - y * y * y / 12.0 else y)
}
fun acosh(x: Float): Float = acosh(x.toDouble()).toFloat()
fun atanh(x: Double): Double = if (abs(x) < kxTaylorN) (if (abs(x) > kxTaylor2) x + x * x * x / 3.0 else x) else ln((1.0 + x) / (1.0 - x)) / 2.0
fun atanh(x: Float): Float = atanh(x.toDouble()).toFloat()
fun Double.withSign(sign: Double): Double = Double.fromBits((toRawBits() and 9223372036854775807L) or (sign.toRawBits() and (-9223372036854775807L - 1L)))
fun Double.withSign(sign: Int): Double = withSign(sign.toDouble())
fun Double.nextUp(): Double = if (isNaN() || this == Double.POSITIVE_INFINITY) this else if (this == 0.0) Double.fromBits(1L) else Double.fromBits(toRawBits() + (if (this > 0.0) 1L else -1L))
fun Double.nextDown(): Double = -((-this).nextUp())
val Double.ulp: Double get() { val a = abs(this); return if (a.isNaN() || a.isInfinite()) a else if (a == 1.7976931348623157E308) a - a.nextDown() else a.nextUp() - a }
fun Double.roundToInt(): Int = kxRound(this).toInt()
fun Double.roundToLong(): Long = kxRound(this).toLong()
fun Float.roundToInt(): Int = kxRound(toDouble()).toInt()
fun Float.roundToLong(): Long = kxRound(toDouble()).toLong()
fun kxRound(x: Double): Double { if (x != x) throw IllegalArgumentException("Cannot round NaN value."); val f = floor(x); return if (x - f >= 0.5) f + 1.0 else f }
"""

/** Division with rounding to negative infinity, and the bits of integers. */
val NUMBER_FUNS = listOf("Int" to "0", "Long" to "0L").joinToString("") { (t, zero) ->
    val bits = if (t == "Int") 32 else 64; val one = if (t == "Int") "1" else "1L"
    """
fun $t.mod(other: $t): $t { val r = this % other; return if (r != $zero && (r xor other) < $zero) r + other else r }
fun $t.floorDiv(other: $t): $t { val q = this / other; return if ((this xor other) < $zero && q * other != this) q - $one else q }
fun $t.countOneBits(): Int { var x = this; var n = 0; while (x != $zero) { x = x and (x - $one); n++ }; return n }
fun $t.countLeadingZeroBits(): Int { var n = 0; while (n < $bits && ((this shl n) >= $zero)) n++; return n }
fun $t.countTrailingZeroBits(): Int { if (this == $zero) return $bits; var n = 0; while (((this ushr n) and $one) == $zero) n++; return n }
fun $t.takeHighestOneBit(): $t = if (this == $zero) $zero else $one shl (${bits - 1} - countLeadingZeroBits())
fun $t.takeLowestOneBit(): $t = this and ($zero - this)
fun $t.rotateLeft(bitCount: Int): $t = (this shl bitCount) or (this ushr (0 - bitCount))
fun $t.rotateRight(bitCount: Int): $t = (this ushr bitCount) or (this shl (0 - bitCount))
"""
} + """
fun Double.mod(other: Double): Double { val r = this % other; return if (r != 0.0 && (r < 0.0) != (other < 0.0)) r + other else r }
"""

/** `kotlin.random`: the same algorithms as Kotlin's, so a seed gives the same numbers. The default generator starts from the clock. */
private const val RANDOM = """
abstract class Random {
    abstract fun nextBits(bitCount: Int): Int
    open fun nextInt(): Int = nextBits(32)
    open fun nextInt(until: Int): Int = nextInt(0, until)
    open fun nextInt(from: Int, until: Int): Int {
        if (until <= from) throw IllegalArgumentException(kxNoRandom("" + from, "" + until))
        val n = until - from
        if (n > 0 || n == Int.MIN_VALUE) {
            if ((n and -n) == n) return from + nextBits(kxLog2(n))
            while (true) { val bits = nextInt() ushr 1; val v = bits % n; if (bits - v + (n - 1) >= 0) return from + v }
        }
        while (true) { val r = nextInt(); if (r >= from && r < until) return r }
    }
    open fun nextLong(): Long = (nextInt().toLong() shl 32) + nextInt()
    open fun nextLong(until: Long): Long = nextLong(0L, until)
    open fun nextLong(from: Long, until: Long): Long {
        if (until <= from) throw IllegalArgumentException(kxNoRandom("" + from, "" + until))
        val n = until - from
        if (n > 0L) {
            if ((n and -n) == n) {
                val low = n.toInt(); val high = (n ushr 32).toInt()
                if (low != 0) return from + (nextBits(kxLog2(low)).toLong() and 0xFFFFFFFFL)
                if (high == 1) return from + (nextInt().toLong() and 0xFFFFFFFFL)
                val top = nextBits(kxLog2(high)).toLong() shl 32
                return from + top + (nextInt().toLong() and 0xFFFFFFFFL)
            }
            while (true) { val bits = nextLong() ushr 1; val v = bits % n; if (bits - v + (n - 1L) >= 0L) return from + v }
        }
        while (true) { val r = nextLong(); if (r >= from && r < until) return r }
    }
    open fun nextBoolean(): Boolean = nextBits(1) != 0
    open fun nextDouble(): Double { val high = nextBits(26).toLong() shl 27; return (high + nextBits(27)).toDouble() / (1L shl 53).toDouble() }
    open fun nextDouble(until: Double): Double = nextDouble(0.0, until)
    open fun nextDouble(from: Double, until: Double): Double {
        if (!(until > from)) throw IllegalArgumentException(kxNoRandom("" + from, "" + until))
        val size = until - from
        var r = 0.0
        if (size.isInfinite() && from.isFinite() && until.isFinite()) { val half = nextDouble() * (until / 2 - from / 2); r = from + half + half }
        else r = from + nextDouble() * size
        return if (r >= until) Double.fromBits(until.toRawBits() + (if (until > 0.0) -1L else 1L)) else r
    }
    open fun nextFloat(): Float = nextBits(24).toFloat() / (1 shl 24).toFloat()
    open fun nextBytes(size: Int): ByteArray = nextBytes(ByteArray(size))
    open fun nextBytes(array: ByteArray): ByteArray = nextBytes(array, 0, array.size)
    open fun nextBytes(array: ByteArray, fromIndex: Int = 0, toIndex: Int = array.size): ByteArray {
        if (fromIndex < 0 || toIndex < 0 || fromIndex > array.size || toIndex > array.size) throw IllegalArgumentException("fromIndex (" + fromIndex + ") or toIndex (" + toIndex + ") are out of range: 0.." + array.size + ".")
        if (fromIndex > toIndex) throw IllegalArgumentException("fromIndex (" + fromIndex + ") must be not greater than toIndex (" + toIndex + ").")
        var i = fromIndex
        while (i + 4 <= toIndex) { val v = nextInt(); var k = 0; while (k < 4) { array[i + k] = (v ushr (8 * k)).toByte(); k++ }; i += 4 }
        val rest = nextBits((toIndex - i) * 8); val start = i
        while (i < toIndex) { array[i] = (rest ushr (8 * (i - start))).toByte(); i++ }
        return array
    }
    companion object Default : Random() {
        private val state = KxXorWow(System.nanoTime().toInt(), (System.nanoTime() ushr 32).toInt())
        override fun nextBits(bitCount: Int): Int = state.nextBits(bitCount)
        override fun nextInt(): Int = state.nextInt()
    }
}
class KxXorWow(seed1: Int, seed2: Int) : Random() {
    private var x = seed1; private var y = seed2; private var z = 0; private var w = 0; private var v = seed1.inv()
    private var addend = (seed1 shl 10) xor (seed2 ushr 4)
    init { var i = 0; while (i < 64) { nextInt(); i++ } }
    override fun nextInt(): Int {
        var t = x; t = t xor (t ushr 2); x = y; y = z; z = w
        val last = v; w = last
        t = (t xor (t shl 1)) xor last xor (last shl 4); v = t
        addend += 362437
        return t + addend
    }
    override fun nextBits(bitCount: Int): Int = (nextInt() ushr (32 - bitCount)) and (-bitCount shr 31)
}
fun kxLog2(x: Int): Int { var n = 31; while (((x ushr n) and 1) == 0) n--; return n }
fun kxNoRandom(from: String, until: String): String = "Random range is empty: [" + from + ", " + until + ")."
fun Random(seed: Int): Random = KxXorWow(seed, seed shr 31)
fun Random(seed: Long): Random = KxXorWow(seed.toInt(), (seed shr 32).toInt())
fun <T> ArrayList<T>.random(): T = kxa1_random(Random)
fun <T> ArrayList<T>.kxa1_random(random: Random): T { if (size == 0) throw NoSuchElementException("Collection is empty."); return get(random.nextInt(size)) }
fun <T> ArrayList<T>.randomOrNull(): T? = if (size == 0) null else kxa1_random(Random)
fun <T> ArrayList<T>.kxa1_randomOrNull(random: Random): T? = if (size == 0) null else kxa1_random(random)
fun Random.nextUInt(): UInt = nextInt().toUInt()
fun Random.nextULong(): ULong = nextLong().toULong()
fun <T> ArrayList<T>.shuffle() { kxa1_shuffle(Random) }
fun <T> ArrayList<T>.kxa1_shuffle(random: Random) { var i = size - 1; while (i > 0) { val j = random.nextInt(i + 1); val t = get(i); this[i] = get(j); this[j] = t; i-- } }
fun <T> ArrayList<T>.shuffled(): ArrayList<T> = kxa1_shuffled(Random)
fun <T> ArrayList<T>.kxa1_shuffled(random: Random): ArrayList<T> { val r = ArrayList<T>(); for (x in this) r.add(x); r.kxa1_shuffle(random); return r }
"""
/** Of the ranges: only with the range classes. */
private const val RANDOM_RANGES = """
fun Random.nextInt(range: IntRange): Int {
    if (range.isEmpty()) throw IllegalArgumentException("Cannot get random in empty range: " + range)
    if (range.last < Int.MAX_VALUE) return nextInt(range.first, range.last + 1)
    return if (range.first > Int.MIN_VALUE) nextInt(range.first - 1, range.last) + 1 else nextInt()
}
fun Random.nextLong(range: LongRange): Long {
    if (range.isEmpty()) throw IllegalArgumentException("Cannot get random in empty range: " + range)
    if (range.last < Long.MAX_VALUE) return nextLong(range.first, range.last + 1L)
    return if (range.first > Long.MIN_VALUE) nextLong(range.first - 1L, range.last) + 1L else nextLong()
}
fun IntRange.random(random: Random): Int { if (isEmpty()) throw NoSuchElementException("Cannot get random in empty range: " + this); return random.nextInt(this) }
fun IntRange.random(): Int = random(Random)
fun IntRange.randomOrNull(): Int? = if (isEmpty()) null else random(Random)
fun IntRange.randomOrNull(random: Random): Int? = if (isEmpty()) null else random(random)
fun LongRange.random(random: Random): Long { if (isEmpty()) throw NoSuchElementException("Cannot get random in empty range: " + this); return random.nextLong(this) }
fun LongRange.random(): Long = random(Random)
fun LongRange.randomOrNull(): Long? = if (isEmpty()) null else random(Random)
fun LongRange.randomOrNull(random: Random): Long? = if (isEmpty()) null else random(random)
fun CharRange.random(random: Random): Char { if (isEmpty()) throw NoSuchElementException("Cannot get random in empty range: " + this); return (random.nextInt(first.code, last.code + 1)).toChar() }
fun CharRange.random(): Char = random(Random)
fun CharRange.randomOrNull(): Char? = if (isEmpty()) null else random(Random)
fun CharRange.randomOrNull(random: Random): Char? = if (isEmpty()) null else random(random)
"""
private val RANDOM_ARRAYS = listOf("IntArray", "LongArray", "DoubleArray", "FloatArray", "ByteArray", "CharArray", "BooleanArray").joinToString("") {
    "fun $it.shuffle() { kxa1_shuffle(Random) }\n" +
        "fun $it.kxa1_shuffle(random: Random) { var i = size - 1; while (i > 0) { val j = random.nextInt(i + 1); val t = this[i]; this[i] = this[j]; this[j] = t; i-- } }\n"
}
private val RANDOM_USE = Regex("""\bkotlin\.random\b|\.(random|randomOrNull|shuffled?)\(""")
private val OWN_RANDOM = Regex("""\b(class|object|interface)\s+Random\b""")

/** Library parts that need no other part, by the text that uses them. */
/** The functions of `StringBuilder` that change its text; the read-only ones are those of `String`. */
private const val STRING_BUILDER_FUNS = """
fun <T> StringBuilder.insert(index: Int, value: T): StringBuilder {
    if (index < 0 || index > length) throw IndexOutOfBoundsException("offset " + index + ", length " + length)
    val rest = toString().substring(index); setLength(index); append(value); append(rest); return this
}
fun <T> StringBuilder.insertRange(index: Int, value: T, startIndex: Int, endIndex: Int): StringBuilder = insert(index, value.toString().substring(startIndex, endIndex))
fun <T> StringBuilder.appendRange(value: T, startIndex: Int, endIndex: Int): StringBuilder { append(value.toString().substring(startIndex, endIndex)); return this }
fun StringBuilder.replace(start: Int, end: Int, value: String): StringBuilder {
    if (start < 0 || start > length || start > end) throw IndexOutOfBoundsException("start " + start + ", end " + end + ", length " + length)
    val rest = if (end < length) toString().substring(end) else ""
    setLength(start); append(value); append(rest); return this
}
fun StringBuilder.setRange(startIndex: Int, endIndex: Int, value: String): StringBuilder = replace(startIndex, endIndex, value)
fun StringBuilder.delete(start: Int, end: Int): StringBuilder = replace(start, end, "")
fun StringBuilder.deleteRange(startIndex: Int, endIndex: Int): StringBuilder = replace(startIndex, endIndex, "")
fun StringBuilder.deleteAt(index: Int): StringBuilder {
    if (index < 0 || index >= length) throw IndexOutOfBoundsException("index " + index + ",length " + length)
    return replace(index, index + 1, "")
}
fun StringBuilder.deleteCharAt(index: Int): StringBuilder = deleteAt(index)
operator fun StringBuilder.set(index: Int, value: Char) {
    if (index < 0 || index >= length) throw IndexOutOfBoundsException("index " + index + ",length " + length)
    replace(index, index + 1, value.toString())
}
fun StringBuilder.setCharAt(index: Int, value: Char) { set(index, value) }
fun StringBuilder.reverse(): StringBuilder { val s = kxReversed(toString()); setLength(0); append(s); return this }
"""

/** Thrown by a `return` that leaves a lambda compiled to a class and caught by the function it returns from; no `catch` of the program sees it. */
private const val KX_NON_LOCAL = """
class KxNonLocal(message: String?) : Throwable(message, null)
"""

/** `E.valueOf(name)` for the entries [all] of the enum class [enum]. */
private const val ENUM_VALUE_OF = """
fun <T> kxEnumValueOf(all: ArrayList<T>, name: String, enum: String): T {
    for (e in all) if (e.name == name) return e
    throw IllegalArgumentException("No enum constant " + enum + "." + name)
}
"""

private val EXTRA_PARTS = listOf(
    Regex("""\benum\s+class\b[\s\S]*\bvalueOf\s*\(|\bvalueOf\s*\([\s\S]*\benum\s+class\b|\benumValueOf\b""") to ENUM_VALUE_OF,
    Regex("""\b(StringBuilder|buildString)\b""") to STRING_BUILDER_FUNS,
    MORE_COLLECTION_FUNS_USE to MORE_COLLECTION_FUNS,
    Regex("""\.(sort|sortDescending|sortedArray)\(\)""") to SORTED_ARRAYS,
    LIST_OPERATORS_USE to LIST_OPERATORS,
    SETS_USE to SET_FUNS,
    MAP_VIEW_CHANGES_USE to MAP_VIEW_CHANGES,
    Regex("""\.subList\(""") to SUB_LIST_CHANGES,
    DEQUE_USE to ARRAY_DEQUE,
    Regex("""\.runCatching\b""") to RUN_CATCHING_EXT,
    Regex("""\b(m|M|hashM|linkedM|mutableM)apOf\(\s*(\*|\w+\s*[,)]|Pair\()""") to MAP_OF_PAIRS,
    Regex("""\bkotlin\.math\b""") to MATH,
    Regex("""\bString\(""") to "fun String(chars: CharArray): String { val sb = StringBuilder(); for (c in chars) sb.append(c); return sb.toString() }\n",
    Regex("""\bChar\(""") to "fun Char(code: Int): Char = code.toChar()\n",
    SYNC_USE to KOTLINX_SYNC,
    CLOSEABLE_USE to CLOSEABLE,
    SEQUENCES_USE to SEQUENCES + SEQUENCE_SOURCES,
    SEQUENCE_BUILDER_USE to SEQUENCE_BUILDER,
    Regex("""\.(mod|floorDiv|count(One|LeadingZero|TrailingZero)Bits|take(Highest|Lowest)OneBit|rotate(Left|Right))\(""") to NUMBER_FUNS,
)

private val IMPLICIT_RECEIVER = Regex("""\b(apply|run|with|build(String|List|Set|Map))\s*[({<]|\b(fun|val|var)\s+(<[^>]*>\s*)?\w+(<[^>\n]*>)?\??\.\w+""")
private val IMPLICIT_CALL = Regex("""(?<![.\w])(?<!fun )(\w+)\s*([({<])""")

private val MEMBER_REFERENCE = Regex("""[\w>)]\s*\??::\s*(\w+)""")
private val FREE_REFERENCE = Regex("""(?<![\w>)?])::\s*(\w+)""")

/**
 * Calls that may have an implicit receiver (`xs.apply { removeAll { it > 1 } }`) and references (`String::toDouble`,
 * `::maxOf`), written as the parts of the library are looked for.
 */
private fun implicitCalls(text: String): String =
    (if (IMPLICIT_RECEIVER.containsMatchIn(text)) IMPLICIT_CALL.findAll(text).map { "\n." + it.groupValues[1] + it.groupValues[2] }.toSet().joinToString("") else "") +
        MEMBER_REFERENCE.findAll(text).map { it.groupValues[1] }.filter { it != "class" }.toSet().joinToString("") { "\n.$it()" } +
        FREE_REFERENCE.findAll(text).map { it.groupValues[1] }.toSet().joinToString("") { "\n$it()" }

fun withPrelude(text: String, p: Program): Program {
    // The serialization library uses other parts of the library itself.
    val used = text + implicitCalls(text) + (if (SERIALIZATION_USE.containsMatchIn(text)) KOTLINX_SERIALIZATION else "")
    val more = moreFuns(used)
    val src = used + more
    val seq = SEQUENCES_USE.containsMatchIn(src)
    val arrayParts = ARRAY_PARTS_USE.containsMatchIn(src) && ARRAY_PARTS_NAMES.containsMatchIn(src)
    val random = RANDOM_USE.containsMatchIn(src) && !OWN_RANDOM.containsMatchIn(src)
    val extra = more + EXTRA_PARTS.filter { it.first.containsMatchIn(src) }.joinToString("") { it.second } +
        (if (seq && COMPARATORS_USE.containsMatchIn(src)) SEQUENCE_SORTED_WITH else "") +
        (if (arrayParts) ARRAY_PARTS else "") + (if (".sliceArray(" in src) ARRAY_SLICES else "")
    val builders = BUILDERS.filter { Regex("\\b${it.first}\\b").containsMatchIn(src) }.map { (name, text) ->
        // `buildList(capacity) { }`: the capacity is only checked.
        name to if (!Regex("""\b$name\s*(<[^()]*>)?\s*\(""").containsMatchIn(src)) text
            else text.replace("(builderAction", "(capacity: Int = 0, builderAction").replace("{ val r", "{ if (capacity < 0) throw IllegalArgumentException(\"capacity must be non-negative.\"); val r")
    }
    val idx = INDICES_USE.containsMatchIn(src); val ranges = seq || idx || ".sliceArray(" in src || RANGE_USE.containsMatchIn(src); val result = RESULT_USE.containsMatchIn(src) || COROUTINES_USE.containsMatchIn(src); val strx = seq || STRING_EXT_USE.containsMatchIn(src) || COLLECTION_FUNS_USE.containsMatchIn(src) || STRING_FORMAT_USE.containsMatchIn(src); val text = TEXT_FUNS_USE.containsMatchIn(src); val comps = COMPARATORS_USE.containsMatchIn(src); val nonLocal = compilationContext.forceNonLocal; val exc = seq || nonLocal || result || SUPPRESSED_USE.containsMatchIn(src) || COROUTINES_USE.containsMatchIn(src) || SERIALIZATION_USE.containsMatchIn(src) || EXC_USE.containsMatchIn(src); val zip = ZIP_USE.containsMatchIn(src); val sets = seq || SETS_USE.containsMatchIn(src); val maps = sets || COLLECTION_FUNS_USE.containsMatchIn(src) || MAP_FUNS_USE.containsMatchIn(src); val pairs = seq || zip || maps || COLLECTION_FUNS_USE.containsMatchIn(src) || PAIR_USE.containsMatchIn(src)
    val cmp = COMPARABLE_USE.containsMatchIn(src); val arrx = sets || DEQUE_USE.containsMatchIn(src) || COLLECTION_FUNS_USE.containsMatchIn(src) || ARRAY_EXT_USE.containsMatchIn(src); val lists = builders.isNotEmpty() || arrx || LIST_USE.containsMatchIn(src); val linit = LIST_INIT_USE.containsMatchIn(src); val scope = COROUTINES_USE.containsMatchIn(src) || SCOPE_USE.containsMatchIn(src); val aon = ARRAY_OF_NULLS_USE.containsMatchIn(src); val amore = ARRAY_MORE_USE.containsMatchIn(src); val lz = LAZY_USE.containsMatchIn(src); val anyObj = ANY_OBJ_USE.containsMatchIn(src); val mm = MIN_MAX_USE.containsMatchIn(src); val el = EMPTY_LIST_USE.containsMatchIn(src); val mmod = MEMORY_MODEL_USE.containsMatchIn(src); val kcls = KCLASS_USE.containsMatchIn(src)
    val coro = COROUTINES_USE.containsMatchIn(src); val ser = SERIALIZATION_USE.containsMatchIn(src); val bytes = BYTES_USE.containsMatchIn(src); val strm = seq || STRING_MORE_USE.containsMatchIn(src); val fmt = STRING_FORMAT_USE.containsMatchIn(src); val colls = seq || COLLECTION_FUNS_USE.containsMatchIn(src); val mgv = MAP_GET_VALUE_USE.containsMatchIn(src); val props = PROPERTIES_USE.containsMatchIn(src)
    val arcRefs = ARC_REFS_USE.containsMatchIn(src)
    if (extra.isEmpty() && !text && !comps && builders.isEmpty() && !arcRefs && !colls && !mgv && !maps && !props && !fmt && !strm && !bytes && !strx && !coro && !ser && !sets && !arrx && !kcls && !ranges && !exc && !pairs && !cmp && !lists && !linit && !scope && !aon && !amore && !lz && !anyObj && !mm && !el && !mmod) return p
    val source = (if (REGEX_LIBRARY in src) REGEX_LIBRARY else "") + (if (random) RANDOM + (if (ranges) RANDOM_RANGES else "") + (if (".shuffle(" in src) RANDOM_ARRAYS else "") else "") + (if (ranges) closedRanges(src, usesAny(src), INT_PROGRESSION + LONG_PROGRESSION + CHAR_PROGRESSION + (if (UNSIGNED_USE.containsMatchIn(src)) UNSIGNED_PROGRESSION else "")) else "") + (if (exc) exceptionClasses(src) else "") + (if (nonLocal) KX_NON_LOCAL else "") + (if (result) RESULT else "") + (if (pairs) PAIRS else "") + (if (zip) ZIP_EXT else "") + (if (sets) SETS else "") + (if (cmp) COMPARABLE else "") + (if (lists) LIST_EXT else "") + (if (arrx) ARRAY_EXT else "") + (if (lists && ranges) RANGE_LIST_EXT + (if (UNSIGNED_USE.containsMatchIn(src)) UNSIGNED_RANGE_LIST_EXT else "") else "") + (if (idx) INDICES + arrayIndices(src) else "") + (if (linit) LIST_INIT else "") + (if (comps) COMPARATORS else "") + (if (comps && "WithOrNull" in src) COMPARATORS_NULLABLE else "") + builders.joinToString("") { it.second } + (if (scope) SCOPE_FUNS else "") + (if (aon) ARRAY_OF_NULLS else "") + (if (amore) ARRAY_MORE else "") + (if (lz) LAZY else "") + (if (anyObj) ANY_OBJ else "") + (if (mm) MIN_MAX else "") + (if (el) EMPTY_LIST else "") + (if (mmod) MEMORY_MODEL else "") + (if (kcls) KCLASS else "") + (if (strx || strm || text) STRING_EXT else "") + (if (strm || text) STRING_MORE else "") + (if (text) TEXT_FUNS else "") + (if (text && TEXT_NULLABLE_USE.containsMatchIn(src)) TEXT_FUNS_NULLABLE else "") + (if (text && ranges) (if (usesClosedRange(src)) "" else COERCE_RANGE) + COERCE_CLOSED_RANGE else "") + (if (fmt) STRING_FORMAT else "") + (if (mgv) MAP_GET_VALUE else "") + (if (maps) OBJECT_MAP + MAP_FUNS else "") + (if (colls) COLLECTION_FUNS else "") + (if (props) PROPERTIES else "") + (if (strx && STRING_NULLABLE_USE.containsMatchIn(src)) STRING_NULLABLE else "") + (if (coro) KOTLINX_COROUTINES + (if (FLOW_USE.containsMatchIn(src)) KOTLINX_FLOW + (if (".toSet()" in src) KOTLINX_FLOW_SET else "") else "") else "") + (if (ser) KOTLINX_SERIALIZATION else "") + (if (bytes) BYTES else "") + (if (arcRefs) ARC_REFS else "") + extra
    val removing = seq && REMOVING_ITERATORS_USE.containsMatchIn(src)
    val changed = source.let { if (removing) withRemovingIterators(it) else it }.let { if (maps && ".setValue(" in src) withSettableEntries(it) else it }
    val lib = Parser(Lexer(if (seq) withIterators(changed) else changed).lex()).program(library = true)
    compilationContext.libClasses.addAll(lib.classes.map { it.name })
    compilationContext.libFuns.addAll(lib.funs.map { it.name })
    val taken = p.funs.map { it.name }.toSet() + p.classes.map { it.name }
    val libClasses = lib.classes.filter { it.name !in taken }.map { if (it.name == "Result") resultFor(p, it) else it }
    val classes = ArrayList(withLibraryDefaults(withLibraryProperties(p.classes, lib.ifaces), lib) + libClasses)
    // `override val message` of an exception: the parser saw only the classes of the program.
    if (p.classes.any { c -> libClasses.any { it.name == c.superClass } }) separateOverriddenProperties(classes) { emptyList() }
    return Program(p.funs + lib.funs.filter { it.name !in taken }, classes,
        p.ifaces + lib.ifaces.filter { i -> p.ifaces.none { it.name == i.name } }, p.globals + lib.globals.filter { g -> p.globals.none { it.name == g.name } }, p.companions + lib.companions)
}

/**
 * A property that implements one of a library interface (`override val descriptor` of a `KSerializer`) needs the getter
 * that calls through the interface use. The parser adds the getters for interfaces of the program itself.
 */
private fun withLibraryProperties(classes: List<ClassD>, ifaces: List<InterfaceD>): List<ClassD> {
    val getters = ifaces.associate { d -> d.name to d.methods.filter { it.name.startsWith("\$prop\$") && it.params.isEmpty() && it.body == null && it.exprBody == null } }.filterValues { it.isNotEmpty() }
    if (getters.isEmpty()) return classes
    return classes.map { c ->
        val add = c.supers.flatMap { s ->
            val d = ifaces.firstOrNull { it.name == s }; val args = c.superTypeArgs[s].orEmpty()
            getters[s].orEmpty().filter { g -> c.methods.none { it.name == g.name } }.mapNotNull { g ->
                val field = c.fields.firstOrNull { it.name == g.name.removePrefix("\$prop\$") } ?: return@mapNotNull null
                FunD(g.name, emptyList(), g.ret?.let { Subst(d!!.typeParams.zip(args).toMap()).ty(it) }, null, NameE(field.name, line = c.line), c.line)
            }
        }
        if (add.isEmpty()) c else ClassD(c.name, c.fields, c.supers, c.methods + add, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }
}

/** The default methods of library interfaces for the classes of the program. The parser copies those of the program's own interfaces. */
private fun withLibraryDefaults(classes: List<ClassD>, lib: Program): List<ClassD> {
    if (lib.defaults.isEmpty()) return classes
    val byName = classes.associateBy { it.name }
    val ifaces = lib.ifaces.associateBy { it.name }
    return classes.map { c ->
        val superclasses = generateSequence(byName[c.superClass]) { byName[it.superClass] }.toList()
        val add = ArrayList<FunD>()
        // A superclass that implements the interface already has its defaults.
        for (s in c.supers) if (superclasses.none { s in it.supers }) for (m in lib.defaults[s].orEmpty()) {
            val own = (listOf(c) + superclasses).flatMap { it.methods }.filter { it.sourceName == m.sourceName }
            if (own.any { it.name != m.name }) throw CompileError("overloads of ${m.sourceName} of $s in ${c.name} are not supported")
            if (own.isEmpty() && add.none { it.name == m.name }) add.add(Subst(ifaces.getValue(s).typeParams.zip(c.superTypeArgs[s].orEmpty()).toMap()).fn(m))
        }
        if (add.isEmpty()) c else ClassD(c.name, c.fields, c.supers, c.methods + add, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    }
}

/**
 * The library's [result] class for the program [p]. The functions of `Result` are extensions in Kotlin, so the program's
 * own extension of the same name for `Result` or for any type (`fun <T, R> T.map(...)`) is called instead of them.
 */
private fun resultFor(p: Program, result: ClassD): ClassD {
    val own = p.funs.filter { f -> f.name.startsWith("ext$") && f.params[0].type.name.let { it == "Result" || it in f.typeParams } }.map { it.name.substringAfterLast('$') }.toSet()
    if (result.methods.none { it.name in own }) return result
    return ClassD(result.name, result.fields, result.supers, result.methods.filter { it.name !in own }, result.line, result.ctorParams, result.inits,
        result.superArgs, result.typeParams, result.enumEntries, result.isValue, result.superTypeArgs)
}

/** Primitive types that are boxed (into `AnyBox<T>` classes) when used as `Any`. */
val ANY_BOXED = listOf("Int", "Long", "Double", "Float", "Boolean", "Char", "String", "UInt", "ULong", "Byte")
/** Maps, lists of lists and other values without a box of their own as `Any`. */
private const val ANY_BOX_OF = """
class AnyBoxOf<T>(val v: T) {
    override fun toString(): String = "" + v
    override fun equals(other: Any?): Boolean = other is AnyBoxOf<T> && v == other.v
    override fun hashCode(): Int = v.hashCode()
}
"""
/** Primitive arrays as `Any` (boxed; equality is identity, as in Kotlin). */
val ANY_BOXED_ARRAYS = listOf("IntArray", "LongArray", "DoubleArray", "FloatArray", "BooleanArray", "CharArray", "UIntArray", "ULongArray", "ByteArray")
// Nullable primitives (`Int?`) and safe calls (`a?.x` may yield one) are boxed like `Any`.
// A nullable type parameter (`T?`, short names) may be instantiated with a primitive, which is boxed too.
// Channels and the flows built on them need it for `ChannelResult<T>.getOrNull()`.
private val ANY_USE = Regex("""\bAny\b|\b(Int|Long|Double|Float|Boolean|Char|UInt|ULong|Byte|Short|UByte|UShort)\?|\?\.|\b[A-Z]\?|\bResult\b|\brunCatching\b|\bNumber\b|\.to(Int|Long|Double|Float)OrNull\(|\.digitToIntOrNull\(|\bkotlin\.coroutines\b|\bContinuation\b|\bkotlinx\.coroutines\.(channels|flow)\b|\bChannel<|\bflow(Of)?\s*[<{(]|\.format\(|OrNull\b|\.find(Last)?\b|\bK(Mutable)?Property|\bRead(Only|Write)Property\b|\bDelegates\b""")

// Data classes behind an interface or a superclass: `==`, `hashCode` and `toString` dispatch on the dynamic type.
private val DATA_DECL = Regex("""\bdata\s+(class|object)\b""")
private val SUPER_DECL = Regex("""\binterface\s+\w|\b(sealed|abstract|open)\s+class\b""")

/** Does the program [src] need `Any`? */
fun usesAny(src: String): Boolean = compilationContext.forceAny || ANY_USE.containsMatchIn(src) || SERIALIZATION_USE.containsMatchIn(src) || DATA_DECL.containsMatchIn(src) && SUPER_DECL.containsMatchIn(src)

/**
 * `Any`: a built-in interface with no methods that every class implements. Primitives and strings are boxed into
 * `AnyBox<T>` classes. `anyToString__` / `anyEquals__` dispatch over the concrete (non-generic) classes.
 */
fun withAny(src: String, p: Program): Program {
    if (!usesAny(src)) return p
    // Lists (and `Array<T>`, also a list here) as `Any`: a box per primitive/String element type, and one for lists of
// objects with the element type erased (as on the JVM).
    val boxes = (ANY_BOXED + ANY_BOXED_ARRAYS).joinToString("\n") { "class AnyBox$it(val v: $it)" } + "\nclass AnyBoxList(val v: ArrayList<Any>)\n" +
        ANY_BOXED.joinToString("\n") { "class AnyBoxList$it(val v: ArrayList<$it>)" } + ANY_BOX_OF
    val lib0 = Parser(Lexer(boxes).lex()).program(library = true)
    val all = p.classes + lib0.classes
    val byName = all.associateBy { it.name }
    fun depth(c: ClassD): Int = c.superClass?.let { s -> byName[s]?.let { 1 + depth(it) } } ?: 0
    fun has(c: ClassD, m: String): Boolean = c.methods.any { it.name == m && it.params.size == (if (m == "equals") 1 else 0) } || (c.superClass?.let { byName[it] }?.let { has(it, m) } ?: false)
    for (c in p.classes) if (c.methods.any { it.name == "\$equals" }) {
        val sup = c.superClass?.let { byName[it] }
        if (sup != null && listOf("toString", "equals", "hashCode").any { has(sup, it) })
            throw CompileError("line ${c.line}: data class ${c.name} with a superclass overriding toString/equals/hashCode is not supported")
    }
    val concrete = p.classes.filter { it.typeParams.isEmpty() }.sortedByDescending { depth(it) }
    val sb = StringBuilder()
    sb.append("fun anyToString__(x: Any?): String {\n    if (x == null) return \"null\"\n")
    // `Unit` is its own object here (NativeBackend.unitObject), except on .NET.
    val unit = !compilationContext.clrObjects && "Unit" !in byName
    if (unit) sb.append("    if (x is Unit) return \"kotlin.Unit\"\n")
    for (b in ANY_BOXED) sb.append("    if (x is AnyBox$b) return \"\${x.v}\"\n")
    for (c in concrete) when {
        c.enumEntries != null -> sb.append("    if (x is `${c.name}`) return x.name\n")
        c.isValue -> sb.append("    if (x is `${c.name}`) return \"\${x}\"\n")
        c.methods.any { it.name == "\$equals" } -> sb.append("    if (x is `${c.name}`) return x.toString()\n")
        has(c, "toString") -> sb.append("    if (x is `${c.name}`) return x.toString()\n")
        else -> sb.append("    if (x is `${c.name}`) return \"${c.name.substringAfterLast('$')}\"\n")
    }
    for (b in listOf("") + ANY_BOXED) sb.append("    if (x is AnyBoxList$b) return \"\${x.v}\"\n")
    sb.append("    return \"Any\"\n}\n")
    sb.append("fun anyEquals__(a: Any?, b: Any?): Boolean {\n    if (a == null) return b == null\n    if (b == null) return false\n")
    if (unit) sb.append("    if (a is Unit) return b is Unit\n")
    for (b in ANY_BOXED) sb.append(if (b == "Double" || b == "Float") "    if (a is AnyBox$b) return b is AnyBox$b && a.v.compareTo(b.v) == 0\n" else "    if (a is AnyBox$b) return b is AnyBox$b && a.v == b.v\n")
    for (c in concrete) when {
        has(c, "equals") -> sb.append("    if (a is `${c.name}`) return a.equals(b)\n")
        c.isValue || c.methods.any { it.name == "\$equals" } -> sb.append("    if (a is `${c.name}`) return b is `${c.name}` && a == b\n")
    }
    for (b in ANY_BOXED_ARRAYS) sb.append("    if (a is AnyBox$b) return b is AnyBox$b && a.v === b.v\n")
    for (b in listOf("") + ANY_BOXED) sb.append("    if (a is AnyBoxList$b) return b is AnyBoxList$b && a.v == b.v\n")
    sb.append("    return false\n}\n")
    sb.append("fun anyHashCode__(x: Any?): Int {\n    if (x == null) return 0\n")
    for (b in ANY_BOXED) if (b != "UInt" && b != "ULong" && b != "Byte") sb.append("    if (x is AnyBox$b) return x.v.hashCode()\n")
    for (c in concrete) if (has(c, "hashCode") || c.isValue || c.methods.any { it.name == "\$equals" }) sb.append("    if (x is `${c.name}`) return x.hashCode()\n")
    for (b in listOf("") + ANY_BOXED) sb.append("    if (x is AnyBoxList$b) return x.v.hashCode()\n")
    sb.append("    return 0\n}\n")
    // `Number` is `Any`; its conversions dispatch over the boxed numeric types.
    if (Regex("""\bNumber\b""").containsMatchIn(src)) for ((f, t) in listOf("Int" to "Int", "Long" to "Long", "Double" to "Double", "Float" to "Float", "Byte" to "Byte", "Short" to "Short")) {
        sb.append("fun numTo${f}__(x: Any): $t {\n")
        for (b in listOf("Int", "Long", "Double", "Float", "Byte")) sb.append("    if (x is AnyBox$b) return x.v.to$f()\n")
        sb.append("    throw ClassCastException(\"not a Number\")\n}\n")
    }
    val lib = Parser(Lexer("interface Any\n" + sb).lex()).program(library = true)
    compilationContext.libClasses.addAll(lib0.classes.map { it.name })
    compilationContext.libFuns.addAll(lib.funs.map { it.name })
    fun withAnySuper(c: ClassD) = if ("Any" in c.supers) c else
        ClassD(c.name, c.fields, c.supers + "Any", c.methods, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    return Program(p.funs + lib.funs, all.map { withAnySuper(it) }, p.ifaces + lib.ifaces, p.globals, p.companions)
}
