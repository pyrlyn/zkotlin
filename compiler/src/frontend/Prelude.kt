package newkotlin

/**
 * Library code written in KotlinX compiler itself, merged into a program that uses it: ranges and progressions as values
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
        val r = ArrayList<Long>()
        for (x in this) r.add(x)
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
        val r = ArrayList<Char>()
        for (x in this) r.add(x)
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

/** Standard exception classes (`message`, plus `cause` on Throwable); a missing message argument is passed as null. */
private val EXCEPTION_CLASSES = """
open class Throwable(val message: String?, val cause: Throwable? = null)
open class Exception(message: String?) : Throwable(message, null)
open class Error(message: String?) : Throwable(message, null)
open class RuntimeException(message: String?) : Exception(message)
open class IllegalStateException(message: String?) : RuntimeException(message)
open class IllegalArgumentException(message: String?) : RuntimeException(message)
open class UnsupportedOperationException(message: String?) : RuntimeException(message)
open class ArithmeticException(message: String?) : RuntimeException(message)
open class IndexOutOfBoundsException(message: String?) : RuntimeException(message)
open class ArrayIndexOutOfBoundsException(message: String?) : IndexOutOfBoundsException(message)
open class NoSuchElementException(message: String?) : RuntimeException(message)
open class UninitializedPropertyAccessException(message: String?) : RuntimeException(message)
open class NullPointerException(message: String?) : RuntimeException(message)
open class ClassCastException(message: String?) : RuntimeException(message)
open class NumberFormatException(message: String?) : IllegalArgumentException(message)
open class ConcurrentModificationException(message: String?) : RuntimeException(message)
open class AssertionError(message: String?) : Error(message)
open class NotImplementedError(message: String?) : Error(message)
"""

/** Exception class names declared by the prelude (constructors may omit the message). */
val PRELUDE_EXCEPTIONS = setOf("Throwable", "Exception", "Error", "RuntimeException", "IllegalStateException", "IllegalArgumentException", "UnsupportedOperationException", "ArithmeticException", "IndexOutOfBoundsException", "ArrayIndexOutOfBoundsException", "NoSuchElementException", "NullPointerException", "ClassCastException", "NumberFormatException", "ConcurrentModificationException", "AssertionError", "NotImplementedError")

/** Progression class name -> element kind suffix of its `kt_*` functions (I, L, C). */
val PROGRESSIONS = mapOf("UIntProgression" to "U", "UIntRange" to "U", "ULongProgression" to "UL", "ULongRange" to "UL", "IntProgression" to "I", "IntRange" to "I", "LongProgression" to "L", "LongRange" to "L",
    "CharProgression" to "C", "CharRange" to "C")

private val UNSIGNED_USE = Regex("""\bU(Int|Long)\b|\d[uU]""")
private val RANGE_USE = Regex("""\.\.|\brangeTo\b|\buntil\b|\bdownTo\b|\bstep\b|Range\b|Progression\b""")

// A class extending a standard exception (`class E : Throwable("m")`) needs the prelude classes too.
private val EXC_USE = Regex("""\btry\b|\bassertFails|:\s*(Throwable|Exception|Error|[A-Z]\w*(Exception|Error))\s*\(""")

/**
 * Merges the prelude into [p] when the source may use it. Exception classes are included for programs with
 * `try` (or `assertFailsWith`); their presence switches the backend to catchable exceptions.
 */
/** `Result<T>`: a success value or a failure exception (a class, not an inline value class). */
const val RESULT = """
class Result<T>(val value__: T?, val exc__: Throwable?) {
    val isSuccess: Boolean get() = exc__ == null
    val isFailure: Boolean get() = exc__ != null
    fun getOrNull(): T? = if (exc__ == null) value__ else null
    fun exceptionOrNull(): Throwable? = exc__
    fun getOrThrow(): T { val e = exc__; if (e != null) throw e; return value__ as T }
    fun getOrDefault(defaultValue: T): T = if (exc__ == null) value__ as T else defaultValue
    fun <R> fold(onSuccess: (T) -> R, onFailure: (Throwable) -> R): R { val e = exc__; return if (e == null) onSuccess(value__ as T) else onFailure(e) }
    override fun toString(): String = if (exc__ == null) "Success(" + value__ + ")" else "Failure(" + exc__ + ")"
    override fun equals(other: Any?): Boolean = other is Result<*> && other.toString() == toString()
    override fun hashCode(): Int = toString().hashCode()
    companion object {
        fun <T> success(value: T): Result<T> = Result<T>(value, null)
        fun <T> failure(exception: Throwable): Result<T> = Result<T>(null, exception)
    }
}
fun <T> runCatching(block: () -> T): Result<T> {
    try { return Result<T>(block(), null) } catch (e: Throwable) { return Result<T>(null, e) }
}
"""
private val RESULT_USE = Regex("""\bResult\b|\brunCatching\b""")

/** `Pair`, `Triple` and `to`. */
const val PAIRS = """
data class Pair<A, B>(val first: A, val second: B) {
    override fun toString(): String = "(" + first + ", " + second + ")"
}
data class Triple<A, B, C>(val first: A, val second: B, val third: C) {
    override fun toString(): String = "(" + first + ", " + second + ", " + third + ")"
}
infix fun <A, B> A.to(that: B): Pair<A, B> = Pair(this, that)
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
fun <T> ArrayList<T>.asSequence(): ArrayList<T> = this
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
fun DoubleArray.contentEquals(o: DoubleArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun FloatArray.contentEquals(o: FloatArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun CharArray.contentEquals(o: CharArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun BooleanArray.contentEquals(o: BooleanArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun UIntArray.contentEquals(o: UIntArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun ULongArray.contentEquals(o: ULongArray): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (this[i] != o[i]) return false; i++ }; return true }
fun <T> ArrayList<T>.contentEquals(o: ArrayList<T>): Boolean { if (size != o.size) return false; var i = 0; while (i < size) { if (get(i) != o.get(i)) return false; i++ }; return true }
"""
private val ARRAY_EXT_USE = Regex("""\.(reversedArray|copyOf|contentToString|toList|reversed|iterator|contentEquals)\(|[(,=]\s*\*\s*\w|\bvararg\b[^)]*=|\bStringBuilder\b""")
/** Sets: an insertion-ordered `HashSet<T>` class over a list (Kotlin's default sets keep insertion order too). */
const val SETS = """
class HashSet<T>() {
    val items = ArrayList<T>()
    val size: Int get() = items.size
    fun add(x: T): Boolean { if (items.contains(x)) return false; items.add(x); return true }
    fun addAll(xs: ArrayList<T>): Boolean { var ch = false; for (x in xs) if (add(x)) ch = true; return ch }
    fun remove(x: T): Boolean = items.remove(x)
    fun contains(x: T): Boolean = items.contains(x)
    fun isEmpty(): Boolean = items.size == 0
    fun isNotEmpty(): Boolean = items.size != 0
    fun clear() { items.clear() }
    fun toList(): ArrayList<T> { val r = ArrayList<T>(); for (x in items) r.add(x); return r }
    fun first(): T = items.first()
    fun equals(o: HashSet<T>): Boolean { if (o.size != size) return false; for (x in items) if (!o.contains(x)) return false; return true }
    operator fun iterator() = items.iterator()
    override fun toString(): String = "${'$'}items"
}
fun <T> setOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> mutableSetOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> hashSetOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> linkedSetOf(vararg xs: T): HashSet<T> { val s = HashSet<T>(); for (x in xs) s.add(x); return s }
fun <T> ArrayList<T>.toSet(): HashSet<T> { val s = HashSet<T>(); for (x in this) s.add(x); return s }
fun <T> ArrayList<T>.toMutableSet(): HashSet<T> { val s = HashSet<T>(); for (x in this) s.add(x); return s }
"""
private val SETS_USE = Regex("""\b(Set|MutableSet|HashSet|LinkedHashSet|setOf|mutableSetOf|hashSetOf|linkedSetOf|toSet|toMutableSet)\b""")
/** `zip` of two lists into pairs (needs the pair prelude). */
const val ZIP_EXT = """
fun <T, R> ArrayList<T>.zip(o: ArrayList<R>): ArrayList<Pair<T, R>> { val r = ArrayList<Pair<T, R>>(); val n = if (size < o.size) size else o.size; var i = 0; while (i < n) { r.add(Pair(get(i), o.get(i))); i++ }; return r }
"""
private val ZIP_USE = Regex("""\.zip\(""")
/** `withIndex()` of progressions (needs both the range and the list prelude). */
const val RANGE_LIST_EXT = """
fun IntProgression.asSequence(): List<Int> = toList()
fun IntProgression.withIndex(): ArrayList<IndexedValue<Int>> { val r = ArrayList<IndexedValue<Int>>(); var i = 0; for (x in this) { r.add(IndexedValue(i, x)); i++ }; return r }
"""
private val LIST_USE = Regex("""\.(indexOf|lastIndexOf|contains|remove|isEmpty|isNotEmpty|clear|first|last|firstOrNull|lastOrNull|withIndex|asSequence|forEachIndexed|indexOfFirst|indexOfLast|addAll|sort|sortDescending|sortBy|sortByDescending|sorted|sortedDescending|sortedBy|sortedByDescending)\(|-=|\bin\b""")

/** `indices` / `lastIndex` of lists, arrays and strings as extension properties. */
const val INDICES = """
val <T> ArrayList<T>.indices: IntRange get() = IntRange(0, size - 1)
val <T> ArrayList<T>.lastIndex: Int get() = size - 1
val <T> Array<T>.indices: IntRange get() = IntRange(0, size - 1)
val <T> Array<T>.lastIndex: Int get() = size - 1
val IntArray.indices: IntRange get() = IntRange(0, size - 1)
val IntArray.lastIndex: Int get() = size - 1
val String.indices: IntRange get() = IntRange(0, length - 1)
val String.lastIndex: Int get() = length - 1
"""
private val INDICES_USE = Regex("""\.(indices|lastIndex)\b""")

/** `Array(n) { init }`, `List(n) { }`, `MutableList(n) { }`: arrays of references are lists. */
const val LIST_INIT = """
fun <T> Array(size: Int, init: (Int) -> T): ArrayList<T> { val r = ArrayList<T>(); var i = 0; while (i < size) { r.add(init(i)); i++ }; return r }
fun <T> List(size: Int, init: (Int) -> T): ArrayList<T> { val r = ArrayList<T>(); var i = 0; while (i < size) { r.add(init(i)); i++ }; return r }
fun <T> MutableList(size: Int, init: (Int) -> T): ArrayList<T> { val r = ArrayList<T>(); var i = 0; while (i < size) { r.add(init(i)); i++ }; return r }
"""
private val LIST_INIT_USE = Regex("""\b(Array|List|MutableList)\s*(<[^>]*>)?\s*\(""")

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
"""
private val SCOPE_USE = Regex("""\.(apply)\s*[({]|\.(also|let|run)\s*\(|\bwith\s*\(""")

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

/** `Any()`: a plain object with identity equality (an empty class, typed as `Any`). */
const val ANY_OBJ = """
class KtAnyObject
fun Any(): Any = KtAnyObject()
"""
private val ANY_OBJ_USE = Regex("""\bAny\s*\(\s*\)""")

/** `maxOf` / `minOf` of two values (monomorphized per argument type). */
const val MIN_MAX = """
fun <T> maxOf(a: T, b: T): T = if (a >= b) a else b
fun <T> minOf(a: T, b: T): T = if (a <= b) a else b
"""
private val MIN_MAX_USE = Regex("""\b(maxOf|minOf)\s*\(""")

/** `emptyList<T>()` as an empty `ArrayList<T>`. */
const val EMPTY_LIST = """
fun <T> emptyList(): ArrayList<T> = ArrayList<T>()
"""
private val EMPTY_LIST_USE = Regex("""\bemptyList\s*<""")

/** Kotlin/Native memory model queries: KotlinX has one memory model, reported as the new ("experimental") one. */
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
    while (i < endIndex) { sb.append(this[i]); i++ }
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
private val STRING_EXT_USE = Regex("""\.(substring|toInt|toLong|toIntOrNull|toLongOrNull)\(""")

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
fun String.lastIndexOf(s: String): Int {
    var i = kxStrBytes(this) - kxStrBytes(s)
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
    if (old.length == 0) return this
    val sb = StringBuilder()
    var i = 0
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
    while (true) {
        val j = indexOf(delim, i)
        if (j < 0 || delim.length == 0) { r.add(substring(i)); break }
        r.add(substring(i, j)); i = j + delim.length
    }
    return r
}
fun String.repeat(n: Int): String { val sb = StringBuilder(); var i = 0; while (i < n) { sb.append(this); i++ }; return sb.toString() }
fun String.lines(): List<String> = replace("\r\n", "\n").split("\n")
"""
private val STRING_MORE_USE = Regex("""\.(isEmpty|isNotEmpty|indexOf|lastIndexOf|contains|startsWith|endsWith|trim|isBlank|lowercase|uppercase|replace|split|repeat|lines)\(""")

/** Hash and equality of object map keys (instantiated per key class by NativeBackend.objKeyFns). */
const val MAP_KEYS = """
fun <K> kxKeyHash(k: K): Int = k.hashCode()
fun <K> kxKeyEq(a: K, b: K): Boolean = a == b
"""
private val MAP_KEYS_USE = Regex("""Map\b|[mM]apOf\b|\bgroupBy\b|\bassociate""")

/** Delegated properties: the `KProperty` passed to getValue/setValue, and delegation to a map (`val x by map`). */
const val KPROPERTY = """
class KProperty(val name: String)
operator fun <V> Map<String, V>.getValue(thisRef: Any?, property: KProperty): V {
    if (!containsKey(property.name)) throw NoSuchElementException("Key " + property.name + " is missing in the map.")
    return this[property.name] as V
}
operator fun <V> MutableMap<String, V>.setValue(thisRef: Any?, property: KProperty, value: V) { this[property.name] = value }
"""
private val KPROPERTY_USE = Regex("""\b(val|var)\s+[A-Za-z_][A-Za-z0-9_]*\s*(:[^=\n]*)?\bby\b""")

/** `Regex` (kotlin.text): parsed and matched in Kotlin by a backtracking matcher. */
const val REGEX = """
// Regex: a backtracking matcher over the pattern's parse tree (written in Kotlin, no C engine).
// Supported: literals, `.`, classes `[a-z_]`/`[^...]`, `\d \w \s \D \W \S \b \B`, escapes, anchors `^` and end-of-input, groups `( )`,
// `(?: )`, named groups `(?<n> )`, alternation `|`, quantifiers `* + ? {n} {n,} {n,m}` and their lazy forms,
// back-references `\1`, and RegexOption.IGNORE_CASE / MULTILINE.
class KxReNode(val kind: Int) {
    var c: Char = ' '
    var neg = false
    val los = ArrayList<Char>()
    val his = ArrayList<Char>()
    val alts = ArrayList<ArrayList<KxReNode>>()
    var group = -1
    var min = 1
    var max = 1
    var greedy = true
}
class KxReParser(val p: String) {
    var i = 0
    var ngroups = 0
    val names = ArrayList<String>()
    val nameIdx = ArrayList<Int>()
    fun fail(msg: String): IllegalArgumentException = IllegalArgumentException("Invalid regex \"" + p + "\": " + msg)
    fun alt(group: Int): KxReNode {
        val n = KxReNode(3)
        n.group = group
        n.alts.add(seq())
        while (i < p.length && p[i] == '|') { i++; n.alts.add(seq()) }
        return n
    }
    fun seq(): ArrayList<KxReNode> {
        val r = ArrayList<KxReNode>()
        while (i < p.length && p[i] != '|' && p[i] != ')') {
            val a = atom()
            r.add(quant(a))
        }
        return r
    }
    fun num(): Int { var v = 0; var any = false; while (i < p.length && p[i] >= '0' && p[i] <= '9') { v = v * 10 + (p[i] - '0'); i++; any = true }; if (!any) return -1; return v }
    fun quant(a: KxReNode): KxReNode {
        if (i >= p.length) return a
        val q = p[i]
        var mn = -1; var mx = -1
        if (q == '*') { mn = 0; mx = -1; i++ }
        else if (q == '+') { mn = 1; mx = -1; i++ }
        else if (q == '?') { mn = 0; mx = 1; i++ }
        else if (q == '{') {
            val save = i
            i++
            val lo = num()
            if (lo < 0) { i = save; return a }
            if (i < p.length && p[i] == '}') { mn = lo; mx = lo; i++ }
            else if (i < p.length && p[i] == ',') {
                i++
                val hi = num()
                if (i >= p.length || p[i] != '}') throw fail("bad quantifier")
                i++
                mn = lo; mx = hi
            } else throw fail("bad quantifier")
        } else return a
        val r = KxReNode(7)
        r.min = mn; r.max = mx
        val one = ArrayList<KxReNode>(); one.add(a)
        r.alts.add(one)
        if (i < p.length && p[i] == '?') { r.greedy = false; i++ }
        else if (i < p.length && p[i] == '+') { i++ }
        return r
    }
    fun addClass(n: KxReNode, e: Char): Boolean {
        if (e == 'd') { n.los.add('0'); n.his.add('9'); return true }
        if (e == 'w') { n.los.add('a'); n.his.add('z'); n.los.add('A'); n.his.add('Z'); n.los.add('0'); n.his.add('9'); n.los.add('_'); n.his.add('_'); return true }
        if (e == 's') { n.los.add(' '); n.his.add(' '); n.los.add('\t'); n.his.add('\r'); return true }
        return false
    }
    fun escChar(e: Char): Char {
        if (e == 'n') return '\n'
        if (e == 't') return '\t'
        if (e == 'r') return '\r'
        if (e == 'f') return 12.toChar()
        if (e == '0') return 0.toChar()
        return e
    }
    fun atom(): KxReNode {
        val ch = p[i]
        i++
        if (ch == '.') return KxReNode(1)
        if (ch == '^') return KxReNode(4)
        if (ch == '$') return KxReNode(5)
        if (ch == '(') {
            var g = -1
            if (i + 1 < p.length && p[i] == '?' && p[i + 1] == ':') i += 2
            else if (i + 1 < p.length && p[i] == '?' && p[i + 1] == '<') {
                i += 2
                val st = i
                while (i < p.length && p[i] != '>') i++
                ngroups++; g = ngroups
                names.add(p.substring(st, i)); nameIdx.add(g)
                i++
            } else { ngroups++; g = ngroups }
            val n = alt(g)
            if (i >= p.length || p[i] != ')') throw fail("missing )")
            i++
            return n
        }
        if (ch == '[') {
            val n = KxReNode(2)
            if (i < p.length && p[i] == '^') { n.neg = true; i++ }
            var first = true
            while (i < p.length && (p[i] != ']' || first)) {
                first = false
                var lo = p[i]; i++
                if (lo == '\\' && i < p.length) {
                    val e = p[i]; i++
                    if (addClass(n, e)) continue
                    lo = escChar(e)
                }
                var hi = lo
                if (i + 1 < p.length && p[i] == '-' && p[i + 1] != ']') {
                    i++
                    hi = p[i]; i++
                    if (hi == '\\' && i < p.length) { hi = escChar(p[i]); i++ }
                }
                n.los.add(lo); n.his.add(hi)
            }
            if (i >= p.length) throw fail("missing ]")
            i++
            return n
        }
        if (ch == '\\') {
            if (i >= p.length) throw fail("trailing backslash")
            val e = p[i]; i++
            if (e == 'b') return KxReNode(6)
            if (e == 'B') return KxReNode(8)
            if (e >= '1' && e <= '9') { val n = KxReNode(9); n.group = e - '0'; return n }
            val n = KxReNode(2)
            if (addClass(n, e)) return n
            if (e == 'D' || e == 'W' || e == 'S') { addClass(n, e + 32); n.neg = true; return n }
            val l = KxReNode(0); l.c = escChar(e); return l
        }
        if (ch == ')' || ch == '*' || ch == '+' || ch == '?') throw fail("unexpected " + ch)
        val l = KxReNode(0); l.c = ch
        return l
    }
}
class RegexOption(val code: Int) {
    companion object {
        val IGNORE_CASE = RegexOption(1)
        val MULTILINE = RegexOption(2)
    }
}
fun kxLower(c: Char): Char = if (c >= 'A' && c <= 'Z') c + 32 else c
fun kxIsWord(c: Char): Boolean = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_'
class KxReMatcher(val s: String, val ng: Int, val icase: Boolean, val multi: Boolean) {
    val caps = IntArray(2 * ng + 2)
    var steps = 0
    fun reset() { var i = 0; while (i < caps.size) { caps[i] = -1; i++ } }
    fun inSet(n: KxReNode, c0: Char): Boolean {
        var hit = false
        var k = 0
        while (k < n.los.size) {
            if (c0 >= n.los[k] && c0 <= n.his[k]) hit = true
            if (icase) {
                val lc = kxLower(c0)
                val uc = if (c0 >= 'a' && c0 <= 'z') c0 - 32 else c0
                if ((lc >= n.los[k] && lc <= n.his[k]) || (uc >= n.los[k] && uc <= n.his[k])) hit = true
            }
            k++
        }
        return hit != n.neg
    }
    fun seq(nodes: List<KxReNode>, k: Int, pos: Int, cont: (Int) -> Boolean): Boolean {
        if (k == nodes.size) return cont(pos)
        val n = nodes[k]
        val len = s.length
        val kd = n.kind
        if (kd == 0) {
            if (pos >= len) return false
            val ok = if (icase) kxLower(s[pos]) == kxLower(n.c) else s[pos] == n.c
            return ok && seq(nodes, k + 1, pos + 1, cont)
        }
        if (kd == 1) return pos < len && s[pos] != '\n' && seq(nodes, k + 1, pos + 1, cont)
        if (kd == 2) return pos < len && inSet(n, s[pos]) && seq(nodes, k + 1, pos + 1, cont)
        if (kd == 4) return (pos == 0 || (multi && s[pos - 1] == '\n')) && seq(nodes, k + 1, pos, cont)
        if (kd == 5) return (pos == len || (multi && s[pos] == '\n')) && seq(nodes, k + 1, pos, cont)
        if (kd == 6 || kd == 8) {
            val a = pos > 0 && kxIsWord(s[pos - 1])
            val b = pos < len && kxIsWord(s[pos])
            return ((a != b) == (kd == 6)) && seq(nodes, k + 1, pos, cont)
        }
        if (kd == 9) {
            val st = caps[2 * n.group]; val en = caps[2 * n.group + 1]
            if (st < 0) return seq(nodes, k + 1, pos, cont)
            val l = en - st
            if (pos + l > len) return false
            var j = 0
            while (j < l) { if (s[st + j] != s[pos + j]) return false; j++ }
            return seq(nodes, k + 1, pos + l, cont)
        }
        if (kd == 3) {
            val g = n.group
            for (a in n.alts) {
                val os = if (g >= 0) caps[2 * g] else 0
                val oe = if (g >= 0) caps[2 * g + 1] else 0
                val hit = seq(a, 0, pos) { e ->
                    val ps = if (g >= 0) caps[2 * g] else 0
                    val pe = if (g >= 0) caps[2 * g + 1] else 0
                    if (g >= 0) { caps[2 * g] = pos; caps[2 * g + 1] = e }
                    if (seq(nodes, k + 1, e, cont)) true else {
                        if (g >= 0) { caps[2 * g] = ps; caps[2 * g + 1] = pe }
                        false
                    }
                }
                if (hit) return true
                if (g >= 0) { caps[2 * g] = os; caps[2 * g + 1] = oe }
            }
            return false
        }
        return rep(n, 0, pos, nodes, k, cont)
    }
    fun rep(n: KxReNode, count: Int, pos: Int, nodes: List<KxReNode>, k: Int, cont: (Int) -> Boolean): Boolean {
        steps++
        if (steps > 10000000) throw IllegalStateException("Regex: too much backtracking")
        val canMore = n.max < 0 || count < n.max
        if (n.greedy) {
            if (canMore && seq(n.alts[0], 0, pos) { e -> e != pos && rep(n, count + 1, e, nodes, k, cont) }) return true
            return count >= n.min && seq(nodes, k + 1, pos, cont)
        }
        if (count >= n.min && seq(nodes, k + 1, pos, cont)) return true
        return canMore && seq(n.alts[0], 0, pos) { e -> e != pos && rep(n, count + 1, e, nodes, k, cont) }
    }
}
class MatchGroup(val value: String, val start: Int, val end: Int)
class Destructured(val groupValues: List<String>) {
    operator fun component1(): String = groupValues[1]
    operator fun component2(): String = groupValues[2]
    operator fun component3(): String = groupValues[3]
    operator fun component4(): String = groupValues[4]
    operator fun component5(): String = groupValues[5]
    fun toList(): List<String> { val r = ArrayList<String>(); var i = 1; while (i < groupValues.size) { r.add(groupValues[i]); i++ }; return r }
}
class MatchResult(val regex: Regex, val input: String, val starts: IntArray, val groupValues: List<String>) {
    val value: String get() = groupValues[0]
    val start: Int get() = starts[0]
    val endExclusive: Int get() = starts[1]
    val destructured: Destructured get() = Destructured(groupValues)
    fun group(name: String): String? {
        val g = regex.groupIndex(name)
        if (g < 0 || starts[2 * g] < 0) return null
        return groupValues[g]
    }
    fun groupStart(i: Int): Int = starts[2 * i]
    fun next(): MatchResult? {
        val e = starts[1]
        return regex.find(input, if (e == starts[0]) e + 1 else e)
    }
}
class Regex(val pattern: String, val option: RegexOption = RegexOption(0)) {
    val parser = KxReParser(pattern)
    val root: KxReNode = parser.alt(0)
    init { if (parser.i < pattern.length) throw parser.fail("unmatched )") }
    val ngroups: Int get() = parser.ngroups
    fun groupIndex(name: String): Int { var i = 0; while (i < parser.names.size) { if (parser.names[i] == name) return parser.nameIdx[i]; i++ }; return -1 }
    fun matcher(input: String): KxReMatcher = KxReMatcher(input, parser.ngroups, option.code == 1, option.code == 2)
    fun result(m: KxReMatcher, input: String): MatchResult {
        val gv = ArrayList<String>()
        var g = 0
        while (g <= parser.ngroups) {
            val a = m.caps[2 * g]; val b = m.caps[2 * g + 1]
            gv.add(if (a >= 0 && b >= 0) input.substring(a, b) else "")
            g++
        }
        val st = IntArray(m.caps.size)
        var i = 0
        while (i < st.size) { st[i] = m.caps[i]; i++ }
        return MatchResult(this, input, st, gv)
    }
    fun matchAt(m: KxReMatcher, pos: Int, whole: Boolean): Boolean {
        m.reset()
        val top = ArrayList<KxReNode>(); top.add(root)
        val len = m.s.length
        val ok = m.seq(top, 0, pos) { e -> if (whole && e != len) false else { m.caps[0] = pos; m.caps[1] = e; true } }
        return ok
    }
    fun find(input: String, startIndex: Int = 0): MatchResult? {
        val m = matcher(input)
        var p = startIndex
        while (p <= input.length) { if (matchAt(m, p, false)) return result(m, input); p++ }
        return null
    }
    fun findAll(input: String, startIndex: Int = 0): List<MatchResult> {
        val r = ArrayList<MatchResult>()
        var x = find(input, startIndex)
        while (x != null) { r.add(x); x = x.next() }
        return r
    }
    fun matchEntire(input: String): MatchResult? { val m = matcher(input); if (matchAt(m, 0, true)) return result(m, input); return null }
    fun matches(input: String): Boolean = matchAt(matcher(input), 0, true)
    fun containsMatchIn(input: String): Boolean = find(input, 0) != null
    fun expand(x: MatchResult, repl: String, sb: StringBuilder) {
        var i = 0
        while (i < repl.length) {
            val c = repl[i]
            if (c == '\\' && i + 1 < repl.length) { sb.append(repl[i + 1]); i += 2 }
            else if (c == '$' && i + 1 < repl.length && repl[i + 1] == '{') {
                val e = repl.indexOf("}", i)
                val g = groupIndex(repl.substring(i + 2, e))
                if (g < 0) throw IllegalArgumentException("No group with name " + repl.substring(i + 2, e))
                sb.append(x.groupValues[g]); i = e + 1
            } else if (c == '$' && i + 1 < repl.length && repl[i + 1] >= '0' && repl[i + 1] <= '9') {
                sb.append(x.groupValues[repl[i + 1] - '0']); i += 2
            } else { sb.append(c); i++ }
        }
    }
    fun replace(input: String, replacement: String): String = replaceN(input, replacement, -1)
    fun replaceFirst(input: String, replacement: String): String = replaceN(input, replacement, 1)
    fun replaceN(input: String, replacement: String, limit: Int): String {
        val sb = StringBuilder()
        var last = 0
        var n = 0
        var x = find(input, 0)
        while (x != null && (limit < 0 || n < limit)) {
            sb.append(input.substring(last, x.start)); expand(x, replacement, sb); last = x.endExclusive; n++
            x = x.next()
        }
        sb.append(input.substring(last))
        return sb.toString()
    }
    fun replaceWith(input: String, f: (MatchResult) -> String): String {
        val sb = StringBuilder()
        var last = 0
        var x = find(input, 0)
        while (x != null) { sb.append(input.substring(last, x.start)); sb.append(f(x)); last = x.endExclusive; x = x.next() }
        sb.append(input.substring(last))
        return sb.toString()
    }
    fun split(input: String, limit: Int = 0): List<String> {
        val r = ArrayList<String>()
        var last = 0
        var x = find(input, 0)
        while (x != null && (limit <= 0 || r.size < limit - 1)) {
            if (x.endExclusive > 0 || x.start > 0) { r.add(input.substring(last, x.start)); last = x.endExclusive }
            x = x.next()
        }
        r.add(input.substring(last))
        return r
    }
    override fun toString(): String = pattern
    companion object {
        fun escape(literal: String): String {
            val sb = StringBuilder()
            val meta = "\\^$.|?*+()[]{}"
            for (c in literal) {
                var k = 0; var hit = false
                while (k < meta.length) { if (meta[k] == c) hit = true; k++ }
                if (hit) sb.append('\\')
                sb.append(c)
            }
            return sb.toString()
        }
    }
}
fun String.toRegex(): Regex = Regex(this)
fun String.matches(regex: Regex): Boolean = regex.matches(this)
fun String.replace(regex: Regex, replacement: String): String = regex.replace(this, replacement)
fun String.split(regex: Regex): List<String> = regex.split(this, 0)
fun String.contains(regex: Regex): Boolean = regex.containsMatchIn(this)
"""
private val REGEX_USE = Regex("""\bRegex\b|\.toRegex\(""")

/** UTF-8 bytes of strings (strings are UTF-8 internally: a byte-wise copy; decoding goes through a C string). */
const val BYTES = """
fun String.encodeToByteArray(): ByteArray { val n = kxStrBytes(this); val b = ByteArray(n); var i = 0; while (i < n) { b[i] = kxStrByte(this, i); i++ }; return b }
fun ByteArray.decodeToString(startIndex: Int = 0, endIndex: Int = size): String {
    val t = ByteArray(endIndex - startIndex + 1)
    var i = startIndex
    while (i < endIndex) { t[i - startIndex] = this[i]; i++ }
    return t.usePinned { it.addressOf(0).toKString() }
}
"""
private val BYTES_USE = Regex("""\.(encodeToByteArray|decodeToString)\(""")

fun withPrelude(src: String, p: Program): Program {
    val idx = INDICES_USE.containsMatchIn(src); val ranges = idx || RANGE_USE.containsMatchIn(src); val result = RESULT_USE.containsMatchIn(src) || COROUTINES_USE.containsMatchIn(src); val strx = STRING_EXT_USE.containsMatchIn(src); val exc = REGEX_USE.containsMatchIn(src) || KPROPERTY_USE.containsMatchIn(src) || result || COROUTINES_USE.containsMatchIn(src) || SERIALIZATION_USE.containsMatchIn(src) || EXC_USE.containsMatchIn(src); val zip = ZIP_USE.containsMatchIn(src); val sets = SETS_USE.containsMatchIn(src); val pairs = zip || PAIR_USE.containsMatchIn(src)
    val cmp = COMPARABLE_USE.containsMatchIn(src); val arrx = sets || ARRAY_EXT_USE.containsMatchIn(src); val lists = arrx || LIST_USE.containsMatchIn(src); val linit = LIST_INIT_USE.containsMatchIn(src); val scope = COROUTINES_USE.containsMatchIn(src) || SCOPE_USE.containsMatchIn(src); val aon = ARRAY_OF_NULLS_USE.containsMatchIn(src); val lz = LAZY_USE.containsMatchIn(src); val anyObj = ANY_OBJ_USE.containsMatchIn(src); val mm = MIN_MAX_USE.containsMatchIn(src); val el = EMPTY_LIST_USE.containsMatchIn(src); val mmod = MEMORY_MODEL_USE.containsMatchIn(src); val kcls = KCLASS_USE.containsMatchIn(src)
    val coro = COROUTINES_USE.containsMatchIn(src); val ser = SERIALIZATION_USE.containsMatchIn(src); val bytes = BYTES_USE.containsMatchIn(src); val kp = KPROPERTY_USE.containsMatchIn(src); val mk = MAP_KEYS_USE.containsMatchIn(src); val rx = REGEX_USE.containsMatchIn(src); val strm = rx || STRING_MORE_USE.containsMatchIn(src)
    if (!kp && !mk && !strm && !bytes && !strx && !coro && !ser && !sets && !arrx && !kcls && !ranges && !exc && !pairs && !cmp && !lists && !linit && !scope && !aon && !lz && !anyObj && !mm && !el && !mmod) return p
    val text = (if (ranges) INT_PROGRESSION + LONG_PROGRESSION + CHAR_PROGRESSION + (if (UNSIGNED_USE.containsMatchIn(src)) UNSIGNED_PROGRESSION else "") else "") + (if (exc) EXCEPTION_CLASSES else "") + (if (result) RESULT else "") + (if (pairs) PAIRS else "") + (if (zip) ZIP_EXT else "") + (if (sets) SETS else "") + (if (cmp) COMPARABLE else "") + (if (lists) LIST_EXT else "") + (if (arrx) ARRAY_EXT else "") + (if (lists && ranges) RANGE_LIST_EXT else "") + (if (idx) INDICES else "") + (if (linit) LIST_INIT else "") + (if (scope) SCOPE_FUNS else "") + (if (aon) ARRAY_OF_NULLS else "") + (if (lz) LAZY else "") + (if (anyObj) ANY_OBJ else "") + (if (mm) MIN_MAX else "") + (if (el) EMPTY_LIST else "") + (if (mmod) MEMORY_MODEL else "") + (if (kcls) KCLASS else "") + (if (strx || strm) STRING_EXT else "") + (if (strm) STRING_MORE else "") + (if (strx && STRING_NULLABLE_USE.containsMatchIn(src)) STRING_NULLABLE else "") + (if (coro) KOTLINX_COROUTINES else "") + (if (ser) KOTLINX_SERIALIZATION else "") + (if (bytes) BYTES else "") + (if (rx) REGEX else "") + (if (kp) KPROPERTY else "") + (if (mk) MAP_KEYS else "")
    val lib = Parser(Lexer(text).lex()).program()
    val taken = p.funs.map { it.name }.toSet() + p.classes.map { it.name }
    return Program(p.funs + lib.funs.filter { it.name !in taken }, p.classes + lib.classes.filter { it.name !in taken },
        p.ifaces + lib.ifaces.filter { i -> p.ifaces.none { it.name == i.name } }, p.globals + lib.globals, p.companions + lib.companions)
}

/** Primitive types that are boxed (into `AnyBox<T>` classes) when used as `Any`. */
val ANY_BOXED = listOf("Int", "Long", "Double", "Float", "Boolean", "Char", "String", "UInt", "ULong", "Byte")
/** Primitive arrays as `Any` (boxed; equality is identity, as in Kotlin). */
val ANY_BOXED_ARRAYS = listOf("IntArray", "LongArray", "DoubleArray", "FloatArray", "BooleanArray", "CharArray", "UIntArray", "ULongArray", "ByteArray")
// Nullable primitives (`Int?`) and safe calls (`a?.x` may yield one) are boxed like `Any`.
// A nullable type parameter (`T?`, short names) may be instantiated with a primitive, which is boxed too.
private val ANY_USE = Regex("""\bAny\b|\b(Int|Long|Double|Float|Boolean|Char|UInt|ULong|Byte|Short|UByte|UShort)\?|\?\.|\b[A-Z]\?|\bResult\b|\brunCatching\b|\bNumber\b|\.to(Int|Long)OrNull\(|\bkotlin\.coroutines\b|\bContinuation\b|\bChannel\b|\bproduce\b|\bwithTimeoutOrNull\b""")

/**
 * `Any`: a built-in interface with no methods that every class implements. Primitives and strings are boxed into
 * `AnyBox<T>` classes. `anyToString__` / `anyEquals__` dispatch over the concrete (non-generic) classes.
 */
fun withAny(src: String, p: Program): Program {
    if (!ANY_USE.containsMatchIn(src)) return p
    // Lists (and `Array<T>`, also a list here) as `Any`: a box per primitive/String element type, and one for lists of
// objects with the element type erased (as on the JVM).
    val boxes = (ANY_BOXED + ANY_BOXED_ARRAYS).joinToString("\n") { "class AnyBox$it(val v: $it)" } + "\nclass AnyBoxList(val v: ArrayList<Any>)\n" +
        ANY_BOXED.joinToString("\n") { "class AnyBoxList$it(val v: ArrayList<$it>)" }
    val lib0 = Parser(Lexer(boxes).lex()).program()
    val all = p.classes + lib0.classes
    val byName = all.associateBy { it.name }
    fun depth(c: ClassD): Int = c.superClass?.let { s -> byName[s]?.let { 1 + depth(it) } } ?: 0
    fun has(c: ClassD, m: String): Boolean = c.methods.any { it.name == m && it.params.size <= 1 } || (c.superClass?.let { byName[it] }?.let { has(it, m) } ?: false)
    for (c in p.classes) if (c.methods.any { it.name == "\$equals" }) {
        val sup = c.superClass?.let { byName[it] }
        if (sup != null && listOf("toString", "equals", "hashCode").any { has(sup, it) })
            throw CompileError("line ${c.line}: data class ${c.name} with a superclass overriding toString/equals/hashCode is not supported")
    }
    val concrete = p.classes.filter { it.typeParams.isEmpty() }.sortedByDescending { depth(it) }
    val sb = StringBuilder()
    sb.append("fun anyToString__(x: Any?): String {\n    if (x == null) return \"null\"\n")
    for (b in ANY_BOXED) sb.append("    if (x is AnyBox$b) return \"\${x.v}\"\n")
    for (c in concrete) when {
        c.enumEntries != null -> sb.append("    if (x is `${c.name}`) return x.name\n")
        c.isValue -> sb.append("    if (x is `${c.name}`) return \"\${x}\"\n")
        c.methods.any { it.name == "\$equals" } -> sb.append("    if (x is `${c.name}`) return x.toString()\n")
        has(c, "toString") -> sb.append("    if (x is `${c.name}`) return x.toString()\n")
        else -> sb.append("    if (x is `${c.name}`) return \"${c.name.substringAfterLast('$')}\"\n")
    }
    sb.append("    return \"Any\"\n}\n")
    sb.append("fun anyEquals__(a: Any?, b: Any?): Boolean {\n    if (a == null) return b == null\n    if (b == null) return false\n")
    for (b in ANY_BOXED) sb.append(if (b == "Double" || b == "Float") "    if (a is AnyBox$b) return b is AnyBox$b && a.v.compareTo(b.v) == 0\n" else "    if (a is AnyBox$b) return b is AnyBox$b && a.v == b.v\n")
    for (c in concrete) when {
        has(c, "equals") -> sb.append("    if (a is `${c.name}`) return a.equals(b)\n")
        c.isValue || c.methods.any { it.name == "\$equals" } -> sb.append("    if (a is `${c.name}`) return b is `${c.name}` && a == b\n")
    }
    for (b in ANY_BOXED_ARRAYS) sb.append("    if (a is AnyBox$b) return b is AnyBox$b && a.v === b.v\n")
    for (b in listOf("") + ANY_BOXED) sb.append("    if (a is AnyBoxList$b) return b is AnyBoxList$b && a.v === b.v\n")
    sb.append("    return false\n}\n")
    sb.append("fun anyHashCode__(x: Any?): Int {\n    if (x == null) return 0\n")
    for (b in ANY_BOXED) if (b != "UInt" && b != "ULong" && b != "Byte") sb.append("    if (x is AnyBox$b) return x.v.hashCode()\n")
    for (c in concrete) if (has(c, "hashCode") || c.methods.any { it.name == "\$equals" }) sb.append("    if (x is `${c.name}`) return x.hashCode()\n")
    sb.append("    return 0\n}\n")
    // `Number` is `Any`; its conversions dispatch over the boxed numeric types.
    if (Regex("""\bNumber\b""").containsMatchIn(src)) for ((f, t) in listOf("Int" to "Int", "Long" to "Long", "Double" to "Double", "Float" to "Float", "Byte" to "Byte", "Short" to "Short")) {
        sb.append("fun numTo${f}__(x: Any): $t {\n")
        for (b in listOf("Int", "Long", "Double", "Float", "Byte")) sb.append("    if (x is AnyBox$b) return x.v.to$f()\n")
        sb.append("    throw ClassCastException(\"not a Number\")\n}\n")
    }
    val lib = Parser(Lexer("interface Any\n" + sb).lex()).program()
    fun withAnySuper(c: ClassD) = if ("Any" in c.supers) c else
        ClassD(c.name, c.fields, c.supers + "Any", c.methods, c.line, c.ctorParams, c.inits, c.superArgs, c.typeParams, c.enumEntries, c.isValue, c.superTypeArgs)
    return Program(p.funs + lib.funs, all.map { withAnySuper(it) }, p.ifaces + lib.ifaces, p.globals, p.companions)
}
