package zkotlin

/**
 * Less common functions of the standard library, one to a line: a program gets only those whose names it mentions (see
 * [moreFuns]). What they need from the other parts of the library is found in their text like in the program's own.
 */
private const val MORE_FUNS = """
fun <T> ArrayList<T>.reduceOrNull(operation: (T, T) -> T): T? = if (size == 0) null else reduce(operation)
fun <T> ArrayList<T>.reduceIndexed(operation: (Int, T, T) -> T): T { if (size == 0) throw UnsupportedOperationException("Empty collection can't be reduced."); var acc = get(0); var i = 1; while (i < size) { acc = operation(i, acc, get(i)); i++ }; return acc }
fun <T> ArrayList<T>.reduceRight(operation: (T, T) -> T): T { if (size == 0) throw UnsupportedOperationException("Empty list can't be reduced."); var i = size - 1; var acc = get(i); while (i > 0) { i--; acc = operation(get(i), acc) }; return acc }
fun <T, R> ArrayList<T>.foldRightIndexed(initial: R, operation: (Int, T, R) -> R): R { var acc = initial; var i = size - 1; while (i >= 0) { acc = operation(i, get(i), acc); i-- }; return acc }
fun <T> ArrayList<T>.elementAt(index: Int): T { if (index < 0 || index >= size) throw IndexOutOfBoundsException("Index " + index + " out of bounds for length " + size); return get(index) }
fun <T> ArrayList<T>.elementAtOrNull(index: Int): T? = if (index >= 0 && index < size) get(index) else null
fun <T> ArrayList<T>.kxp_single(predicate: (T) -> Boolean): T { var found = -1; var i = 0; for (x in this) { if (predicate(x)) { if (found >= 0) throw IllegalArgumentException("Collection contains more than one matching element."); found = i }; i++ }; if (found < 0) throw NoSuchElementException("Collection contains no element matching the predicate."); return get(found) }
fun <T> ArrayList<T>.kxp_singleOrNull(predicate: (T) -> Boolean): T? { var found = -1; var i = 0; for (x in this) { if (predicate(x)) { if (found >= 0) return null; found = i }; i++ }; return if (found < 0) null else get(found) }
fun <T> ArrayList<T>.asReversed(): ArrayList<T> = reversed()
fun <T> ArrayList<T>.containsAll(elements: ArrayList<T>): Boolean { for (x in elements) if (indexOf(x) < 0) return false; return true }
fun <T, R> ArrayList<T>.mapIndexedNotNull(transform: (Int, T) -> R?): ArrayList<R> { val r = ArrayList<R>(); var i = 0; for (x in this) { val y = transform(i, x); if (y != null) r.add(y); i++ }; return r }
fun <T, R> ArrayList<T>.flatMapIndexed(transform: (Int, T) -> ArrayList<R>): ArrayList<R> { val r = ArrayList<R>(); var i = 0; for (x in this) { for (y in transform(i, x)) r.add(y); i++ }; return r }
fun <T, R> ArrayList<T>.firstNotNullOfOrNull(transform: (T) -> R?): R? { for (x in this) { val y = transform(x); if (y != null) return y }; return null }
fun <T, R> ArrayList<T>.firstNotNullOf(transform: (T) -> R?): R { for (x in this) { val y = transform(x); if (y != null) return y }; throw NoSuchElementException("No element of the collection was transformed to a non-null value.") }
fun <T, XC> ArrayList<T>.toCollection(destination: XC): XC { for (x in this) destination.add(x); return destination }
fun <T, R, XC> ArrayList<T>.mapTo(destination: XC, transform: (T) -> R): XC { for (x in this) destination.add(transform(x)); return destination }
fun <T, R, XC> ArrayList<T>.mapIndexedTo(destination: XC, transform: (Int, T) -> R): XC { var i = 0; for (x in this) { destination.add(transform(i, x)); i++ }; return destination }
fun <T, R, XC> ArrayList<T>.mapNotNullTo(destination: XC, transform: (T) -> R?): XC { for (x in this) { val y = transform(x); if (y != null) destination.add(y) }; return destination }
fun <T, R, XC> ArrayList<T>.flatMapTo(destination: XC, transform: (T) -> ArrayList<R>): XC { for (x in this) for (y in transform(x)) destination.add(y); return destination }
fun <T, XC> ArrayList<T>.filterTo(destination: XC, predicate: (T) -> Boolean): XC { for (x in this) if (predicate(x)) destination.add(x); return destination }
fun <T, XC> ArrayList<T>.filterNotTo(destination: XC, predicate: (T) -> Boolean): XC { for (x in this) if (!predicate(x)) destination.add(x); return destination }
fun <T, K, V> ArrayList<T>.associateTo(destination: HashMap<K, V>, transform: (T) -> Pair<K, V>): HashMap<K, V> { for (x in this) { val p = transform(x); destination.put(p.first, p.second) }; return destination }
fun <T, K> ArrayList<T>.associateByTo(destination: HashMap<K, T>, keySelector: (T) -> K): HashMap<K, T> { for (x in this) destination.put(keySelector(x), x); return destination }
fun <T, V> ArrayList<T>.associateWithTo(destination: HashMap<T, V>, valueSelector: (T) -> V): HashMap<T, V> { for (x in this) destination.put(x, valueSelector(x)); return destination }
fun <T, K> ArrayList<T>.groupByTo(destination: HashMap<K, ArrayList<T>>, keySelector: (T) -> K): HashMap<K, ArrayList<T>> { for (x in this) { val k = keySelector(x); if (!destination.containsKey(k)) destination.put(k, ArrayList<T>()); destination.getValue(k).add(x) }; return destination }
fun <T> ArrayList<T>.contentDeepToString(): String { val sb = StringBuilder(); sb.append("["); var i = 0; for (x in this) { if (i > 0) sb.append(", "); sb.append(x.kxDeepText()); i++ }; sb.append("]"); return sb.toString() }
fun <T> ArrayList<T>.contentDeepEquals(other: ArrayList<T>): Boolean { if (size != other.size) return false; var i = 0; while (i < size) { if (!get(i).kxDeepEquals(other.get(i))) return false; i++ }; return true }
fun <T> ArrayList<T>.contentDeepHashCode(): Int { var h = 1; for (x in this) h = 31 * h + x.kxDeepHash(); return h }
fun <T> ArrayList<T>.asList(): ArrayList<T> = this
fun <T> ArrayList<T>.contentHashCode(): Int = hashCode()
fun <T> ArrayList<T>.replaceAll(operator: (T) -> T) { var i = 0; while (i < size) { this[i] = operator(get(i)); i++ } }
fun <K, V> HashMap<K, V>.putIfAbsent(key: K, value: V): V? { val old = get(key); if (old == null) put(key, value); return old }
fun <K, V> HashMap<K, V>.ifEmpty(defaultValue: () -> HashMap<K, V>): HashMap<K, V> = if (size == 0) defaultValue() else this
fun <K, V> MapEntry__<K, V>.toPair(): Pair<K, V> = Pair(key, value)
fun <K, V> HashMap<K, V>.toSortedMap(): HashMap<K, V> { val m = HashMap<K, V>(); for (k in this.keys.sorted()) m.put(k, this.getValue(k)); return m }
fun <T> listOfNotNull(vararg elements: T?): ArrayList<T> { val r = ArrayList<T>(); for (x in elements) if (x != null) r.add(x); return r }
fun String?.toBoolean(): Boolean = this != null && this.equals("true", ignoreCase = true)
fun String.toBooleanStrict(): Boolean = if (this == "true") true else if (this == "false") false else throw IllegalArgumentException("The string doesn't represent a boolean value: " + this)
fun String.toBooleanStrictOrNull(): Boolean? = if (this == "true") true else if (this == "false") false else null
fun String.replaceRange(startIndex: Int, endIndex: Int, replacement: String): String = kxReplaceRange(startIndex, endIndex, replacement)
fun String.kxReplaceRange(startIndex: Int, endIndex: Int, replacement: String): String { if (endIndex < startIndex) throw IndexOutOfBoundsException("End index (" + endIndex + ") is less than start index (" + startIndex + ")."); return substring(0, startIndex) + replacement + substring(endIndex, length) }
fun String.removeRange(startIndex: Int, endIndex: Int): String = kxReplaceRange(startIndex, endIndex, "")
fun String.commonPrefixWith(other: String): String { var i = 0; while (i < length && i < other.length && this[i] == other[i]) i++; return substring(0, i) }
fun String.commonSuffixWith(other: String): String { var i = 0; while (i < length && i < other.length && this[length - 1 - i] == other[other.length - 1 - i]) i++; return substring(length - i, length) }
fun String.toShort(): Short { val n = this.toInt(); if (n < -32768 || n > 32767) throw NumberFormatException("Value out of range. Value:\"" + this + "\" Radix:10"); return n.toShort() }
fun String.toByte(): Byte { val n = this.toInt(); if (n < -128 || n > 127) throw NumberFormatException("Value out of range. Value:\"" + this + "\" Radix:10"); return n.toByte() }
fun String.toUByte(radix: Int = 10): UByte { val v = kxParseUnsigned(this, radix, 255uL); if (!kxParseOk) throw NumberFormatException(kxNoNumber(this, 10)); return v.toUByte() }
fun String.toUByteOrNull(radix: Int = 10): UByte? { val v = kxParseUnsigned(this, radix, 255uL); if (!kxParseOk) return null; return v.toUByte() }
fun String.toUShort(radix: Int = 10): UShort { val v = kxParseUnsigned(this, radix, 65535uL); if (!kxParseOk) throw NumberFormatException(kxNoNumber(this, 10)); return v.toUShort() }
fun String.toUShortOrNull(radix: Int = 10): UShort? { val v = kxParseUnsigned(this, radix, 65535uL); if (!kxParseOk) return null; return v.toUShort() }
fun String.toUInt(radix: Int = 10): UInt { val v = kxParseUnsigned(this, radix, 4294967295uL); if (!kxParseOk) throw NumberFormatException(kxNoNumber(this, 10)); return v.toUInt() }
fun String.toUIntOrNull(radix: Int = 10): UInt? { val v = kxParseUnsigned(this, radix, 4294967295uL); if (!kxParseOk) return null; return v.toUInt() }
fun String.toULong(radix: Int = 10): ULong { val v = kxParseUnsigned(this, radix, 18446744073709551615uL); if (!kxParseOk) throw NumberFormatException(kxNoNumber(this, 10)); return v.toULong() }
fun String.toULongOrNull(radix: Int = 10): ULong? { val v = kxParseUnsigned(this, radix, 18446744073709551615uL); if (!kxParseOk) return null; return v.toULong() }
fun String.toShortOrNull(): Short? { val n = this.toIntOrNull(); return if (n == null || n < -32768 || n > 32767) null else n.toShort() }
fun String.toByteOrNull(): Byte? { val n = this.toIntOrNull(); return if (n == null || n < -128 || n > 127) null else n.toByte() }
fun String.partition(predicate: (Char) -> Boolean): Pair<String, String> { val a = StringBuilder(); val b = StringBuilder(); for (c in this) if (predicate(c)) a.append(c) else b.append(c); return Pair(a.toString(), b.toString()) }
fun String.kxIndentWidth(): Int = length - this.trimStart().length
fun String.kxCutLines(cut: (String) -> String): String { val all = lines(); val r = ArrayList<String>(); var i = 0; for (x in all) { if (!((i == 0 || i == all.size - 1) && x.isBlank())) r.add(cut(x)); i++ }; return r.joinToString("\n") }
fun String.replaceIndent(newIndent: String = ""): String { var least = -1; for (x in lines()) if (!x.isBlank()) { val w = x.kxIndentWidth(); if (least < 0 || w < least) least = w }; val n = if (least < 0) 0 else least; return kxCutLines { newIndent + (if (it.length > n) it.substring(n) else "") } }
fun String.trimIndent(): String = replaceIndent("")
fun String.trimMargin(marginPrefix: String = "|"): String { if (marginPrefix.isBlank()) throw IllegalArgumentException("marginPrefix must be non-blank string."); return kxCutLines { val rest = it.trimStart(); if (rest.startsWith(marginPrefix)) rest.substring(marginPrefix.length) else it } }
fun String.prependIndent(indent: String = "    "): String { val r = ArrayList<String>(); for (x in lines()) r.add(if (!x.isBlank()) indent + x else if (x.length < indent.length) indent else x); return r.joinToString("\n") }
fun String.toByteArray(): ByteArray = this.encodeToByteArray()
fun String.kxFrom_startsWith(prefix: String, startIndex: Int, ignoreCase: Boolean = false): Boolean = if (startIndex < 0 || startIndex > length) false else if (ignoreCase) this.substring(startIndex).lowercase().startsWith(prefix.lowercase()) else kxMatchAt(prefix, startIndex)
fun String.filterIndexed(predicate: (Int, Char) -> Boolean): String { val sb = StringBuilder(); var i = 0; for (c in this) { if (predicate(i, c)) sb.append(c); i++ }; return sb.toString() }
fun String.filterTo(destination: StringBuilder, predicate: (Char) -> Boolean): StringBuilder { for (c in this) if (predicate(c)) destination.append(c); return destination }
fun String.takeLastWhile(predicate: (Char) -> Boolean): String { var i = length; while (i > 0 && predicate(this[i - 1])) i--; return substring(i, length) }
fun String.dropLastWhile(predicate: (Char) -> Boolean): String { var i = length; while (i > 0 && predicate(this[i - 1])) i--; return substring(0, i) }
fun String.slice(indices: ArrayList<Int>): String { val sb = StringBuilder(); for (i in indices) sb.append(this[i]); return sb.toString() }
fun String.onEach(action: (Char) -> Unit): String { for (c in this) action(c); return this }
fun String.onEachIndexed(action: (Int, Char) -> Unit): String { var i = 0; for (c in this) { action(i, c); i++ }; return this }
fun String.subSequence(startIndex: Int, endIndex: Int): String = substring(startIndex, endIndex)
fun String.windowed(size: Int, step: Int = 1, partialWindows: Boolean = false): ArrayList<String> { if (size <= 0 || step <= 0) throw IllegalArgumentException("size " + size + " and step " + step + " must be greater than zero."); val r = ArrayList<String>(); var i = 0; while (i < length) { if (i + size <= length) r.add(substring(i, i + size)) else if (partialWindows) r.add(substring(i, length)); i += step }; return r }
fun <R> String.kxp_windowed(size: Int, step: Int = 1, partialWindows: Boolean = false, transform: (String) -> R): ArrayList<R> { val r = ArrayList<R>(); for (w in this.windowed(size, step, partialWindows)) r.add(transform(w)); return r }
fun <R> String.kxp_chunked(size: Int, transform: (String) -> R): ArrayList<R> { val r = ArrayList<R>(); for (w in this.chunked(size)) r.add(transform(w)); return r }
fun String.windowedSequence(size: Int, step: Int = 1, partialWindows: Boolean = false): Sequence<String> = this.windowed(size, step, partialWindows).asSequence()
fun String.chunkedSequence(size: Int): Sequence<String> = this.chunked(size).asSequence()
fun <T> ArrayList<T>.onEachIndexed(action: (Int, T) -> Unit): ArrayList<T> { var i = 0; for (x in this) { action(i, x); i++ }; return this }
fun <T> ArrayList<T>.asIterable(): ArrayList<T> = this
fun String.kxRange_substring(range: IntRange): String = substring(range.first, range.last + 1)
fun String.kxRange_slice(range: IntRange): String = if (range.isEmpty()) "" else substring(range.first, range.last + 1)
fun String.kxRange_removeRange(range: IntRange): String = kxReplaceRange(range.first, range.last + 1, "")
fun String.kxRange_replaceRange(range: IntRange, replacement: String): String = kxReplaceRange(range.first, range.last + 1, replacement)
"""

private val PRIMITIVES = listOf("Int", "Long", "Byte", "Double", "Float", "Char", "Boolean", "UInt", "ULong")

/** Needed by the `contentDeep` functions, by name: the same of an element, which may be an array itself. The first that fits is called, so the general one stands last. */
private val DEEP_ELEMENTS: Map<String, String> = mapOf(
    "contentDeepToString" to PRIMITIVES.joinToString("") { "fun ${it}Array.kxDeepText(): String = contentToString()\n" } +
        "fun <T> ArrayList<T>.kxDeepText(): String = contentDeepToString()\nfun <T> T.kxDeepText(): String = \"\" + this\n",
    "contentDeepEquals" to PRIMITIVES.joinToString("") { "fun ${it}Array.kxDeepEquals(other: ${it}Array): Boolean = contentEquals(other)\n" } +
        "fun <T> ArrayList<T>.kxDeepEquals(other: ArrayList<T>): Boolean = contentDeepEquals(other)\nfun <T> T.kxDeepEquals(other: T): Boolean = this == other\n",
    "contentDeepHashCode" to PRIMITIVES.joinToString("") { "fun ${it}Array.kxDeepHash(): Int = this.toList().hashCode()\n" } +
        "fun <T> ArrayList<T>.kxDeepHash(): Int = contentDeepHashCode()\nfun <T> T.kxDeepHash(): Int = hashCode()\n")

private fun arrayOf(t: String): String = t.lowercase() + "ArrayOf"

/** The functions of the arrays of [t], a primitive type. */
private fun arrayFuns(t: String): String = """
fun ${t}Array.fill(element: $t) { var i = 0; while (i < size) { this[i] = element; i++ } }
fun ${t}Array.isEmpty(): Boolean = size == 0
fun ${t}Array.isNotEmpty(): Boolean = size > 0
operator fun ${t}Array.plus(element: $t): ${t}Array { val n = size; val a = this; return ${t}Array(n + 1) { if (it < n) a[it] else element } }
fun ${t}Array.kxAll_plus(elements: ${t}Array): ${t}Array { val n = size; val a = this; return ${t}Array(n + elements.size) { if (it < n) a[it] else elements[it - n] } }
"""

private fun declaredName(line: String): String = line.replace(Regex("kx(Range|From|p|All)_"), "").substringBefore('(').takeLastWhile { it.isLetterOrDigit() || it == '_' }

private val MORE_FUNS_BY_NAME: Map<String, List<String>> = MORE_FUNS.lines().filter { it.isNotEmpty() }.groupBy { declaredName(it) }

/** Functions of lists that other collections reach through a copy of their elements (see [COLLECTION_FUN_NAMES]). */
val MORE_LIST_FUN_NAMES: Set<String> = MORE_FUNS.lines().filter { "ArrayList<T>." in it }.map { declaredName(it) }.toSet() - "replaceAll" + PRIMITIVES.map { "to${it}Array" }

/** Those that take a whole sequence, whose elements are put into a list first. */
val SEQUENCE_ENDS: Set<String> = MORE_LIST_FUN_NAMES - setOf("asReversed", "asIterable", "onEachIndexed", "mapIndexedNotNull", "flatMapIndexed", "elementAt", "elementAtOrNull", "firstNotNullOf", "firstNotNullOfOrNull", "contentDeepToString", "contentDeepEquals", "contentDeepHashCode", "contentHashCode", "asList", "single", "singleOrNull")

/** The functions that the program [text] mentions, with those that they call themselves. */
fun moreFuns(text: String): String {
    val words = Regex("""\w+""").findAll(text).map { it.value }.toSet()
    val sb = StringBuilder()
    val done = HashSet<String>()
    fun add(name: String) {
        if (!done.add(name)) return
        for (line in MORE_FUNS_BY_NAME[name].orEmpty()) {
            sb.append(line).append('\n')
            for (w in Regex("""\w+""").findAll(line)) if (w.value in MORE_FUNS_BY_NAME) add(w.value)
        }
    }
    for (name in MORE_FUNS_BY_NAME.keys) if (name in words) add(name)
    for ((name, elements) in DEEP_ELEMENTS) if (name in words) sb.append(elements)
    for (t in PRIMITIVES) {
        // A program may have a class `UIntArray` of its own.
        if (("${t}Array" in words || arrayOf(t) in words) && !Regex("\\bclass\\s+${t}Array\\b").containsMatchIn(text)) {
            sb.append(arrayFuns(t))
            for (f in listOf("asList", "toTypedArray")) if (f in words) sb.append("fun ${t}Array.$f(): ArrayList<$t> = this.toList()\n")
            if ("reverse" in words) sb.append("fun ${t}Array.reverse() { var i = 0; var j = size - 1; while (i < j) { val x = this[i]; this[i] = this[j]; this[j] = x; i++; j-- } }\n")
            if ("contentHashCode" in words) sb.append("fun ${t}Array.contentHashCode(): Int = this.toList().hashCode()\n")
        }
        if ("to${t}Array" in words) sb.append("fun ArrayList<$t>.to${t}Array(): ${t}Array { val a = this; val n = size; return ${t}Array(n) { a[it] } }\n")
    }
    return sb.toString()
}
