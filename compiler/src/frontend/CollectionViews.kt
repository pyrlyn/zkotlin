package zkotlin

/**
 * `keys`, `values` and `entries` of a map and `subList` of a list are copies here, not views. What programs mostly do
 * with a view is to change it at once (`m.keys.remove(k)`, `xs.subList(0, 2).clear()`): these calls are compiled to the
 * functions below, which change the collection itself (see NativeBackend.viewCall).
 */
val MAP_VIEW_CHANGES_USE = Regex("""\.(keys|values|entries)\s*\.(remove|removeAll|retainAll|clear)\b""")

const val MAP_VIEW_CHANGES = """
fun <K, V> HashMap<K, V>.kxKeysRemove(key: K): Boolean { if (!containsKey(key)) return false; remove(key); return true }
fun <K, V> HashMap<K, V>.kxKeysRemoveAll(predicate: (K) -> Boolean): Boolean { val n = size; for (k in keys) if (predicate(k)) remove(k); return size < n }
fun <K, V> HashMap<K, V>.kxKeysRetainAll(predicate: (K) -> Boolean): Boolean = kxKeysRemoveAll { !predicate(it) }
fun <K, V> HashMap<K, V>.kxKeysRemoveThese(xs: ArrayList<K>): Boolean { val n = size; for (k in xs) remove(k); return size < n }
fun <K, V> HashMap<K, V>.kxKeysRetainThese(xs: ArrayList<K>): Boolean { val s = HashMap<K, Boolean>(); for (x in xs) s.put(x, true); return kxKeysRemoveAll { !s.containsKey(it) } }
fun <K, V> HashMap<K, V>.kxValuesRemove(value: V): Boolean { for (e in kxEntries()) if (e.value == value) { remove(e.key); return true }; return false }
fun <K, V> HashMap<K, V>.kxValuesRemoveAll(predicate: (V) -> Boolean): Boolean { val n = size; for (e in kxEntries()) if (predicate(e.value)) remove(e.key); return size < n }
fun <K, V> HashMap<K, V>.kxValuesRetainAll(predicate: (V) -> Boolean): Boolean = kxValuesRemoveAll { !predicate(it) }
fun <K, V> HashMap<K, V>.kxValuesRemoveThese(xs: ArrayList<V>): Boolean { val s = HashMap<V, Boolean>(); for (x in xs) s.put(x, true); return kxValuesRemoveAll { s.containsKey(it) } }
fun <K, V> HashMap<K, V>.kxValuesRetainThese(xs: ArrayList<V>): Boolean { val s = HashMap<V, Boolean>(); for (x in xs) s.put(x, true); return kxValuesRemoveAll { !s.containsKey(it) } }
fun <K, V> HashMap<K, V>.kxEntriesRemove(entry: MapEntry__<K, V>): Boolean { for (e in kxEntries()) if (e == entry) { remove(e.key); return true }; return false }
fun <K, V> HashMap<K, V>.kxEntriesRemoveAll(predicate: (MapEntry__<K, V>) -> Boolean): Boolean { val n = size; for (e in kxEntries()) if (predicate(e)) remove(e.key); return size < n }
fun <K, V> HashMap<K, V>.kxEntriesRetainAll(predicate: (MapEntry__<K, V>) -> Boolean): Boolean = kxEntriesRemoveAll { !predicate(it) }
"""

/** `xs.subList(from, to)` changed by [LIST_CHANGES]: the changed part is put back. */
const val SUB_LIST_CHANGES = """
fun <T, R> ArrayList<T>.kxChangePart(from: Int, to: Int, change: (ArrayList<T>) -> R): R {
    val part = subList(from, to); val r = change(part)
    val rest = subList(to, size); while (size > from) removeAt(size - 1)
    for (x in part) add(x); for (x in rest) add(x)
    return r
}
"""

val LIST_CHANGES = setOf("add", "addAll", "clear", "fill", "remove", "removeAll", "removeAt", "removeFirst", "removeFirstOrNull", "removeLast", "removeLastOrNull",
    "retainAll", "reverse", "set", "shuffle", "sort", "sortBy", "sortByDescending", "sortDescending", "sortWith")

/** Iterators that can remove the element they gave last; other programs do not carry the function in every iterator. */
val REMOVING_ITERATORS_USE = Regex("""\bMutableIterator\b|\.iterator\(\)[\s\S]*\.remove\(\)""")

private const val REMOVING_ITERATORS = """
class KxRemovingIter<T>(val a: ArrayList<T>, val drop: (T) -> Unit) : Iterator<T> {
    var i = 0
    var ready = false
    override fun hasNext(): Boolean = i < a.size
    override fun next(): T { if (i >= a.size) throw NoSuchElementException(null); val x = a.get(i); i++; ready = true; return x }
    override fun remove() { if (!ready) throw IllegalStateException(null); ready = false; drop(a.get(i - 1)) }
}
class KxValuesIter<K, V>(val s: Iterator<MapEntry__<K, V>>) : Iterator<V> {
    override fun hasNext(): Boolean = s.hasNext()
    override fun next(): V = s.next().value
    override fun remove() { s.remove() }
}
fun <T> HashSet<T>.iterator(): Iterator<T> { val s = this; return KxRemovingIter<T>(toList(), { s.remove(it) }) }
fun <K, V> HashMap<K, V>.kxEntriesIterator(): Iterator<MapEntry__<K, V>> { val m = this; return KxRemovingIter<MapEntry__<K, V>>(kxEntries(), { m.remove(it.key) }) }
fun <K, V> HashMap<K, V>.kxKeysIterator(): Iterator<K> { val m = this; return KxRemovingIter<K>(keys, { m.remove(it) }) }
fun <K, V> HashMap<K, V>.kxValuesIterator(): Iterator<V> = KxValuesIter<K, V>(kxEntriesIterator())
"""

private fun String.with(old: String, new: String): String {
    check(old in this) { "internal: the library has no '$old'" }
    return replace(old, new)
}

/** The library [source], with sequences, whose iterators can remove elements. */
fun withRemovingIterators(source: String): String = source
    .with("operator fun hasNext(): Boolean }\n", "operator fun hasNext(): Boolean; fun remove() { throw UnsupportedOperationException(\"Operation is not supported for read-only collection\") } }\n")
    .with("class KxListIter<T>(val a: ArrayList<T>) : Iterator<T> {\n    var i = 0\n", "class KxListIter<T>(val a: ArrayList<T>) : Iterator<T> {\n    var i = 0\n    var ready = false\n" +
        "    override fun remove() { if (!ready) throw IllegalStateException(null); ready = false; i--; a.removeAt(i) }\n")
    .with("throw NoSuchElementException(null); val x = a.get(i); i++; return x }\n}\nclass KxListSeq", "throw NoSuchElementException(null); val x = a.get(i); i++; ready = true; return x }\n}\nclass KxListSeq")
    .with("KxListIter<MapEntry__<K, V>>(kxEntries())", "kxEntriesIterator()") + REMOVING_ITERATORS

/** The library [source], with maps, whose entries know their map: `entry.setValue(v)`. */
fun withSettableEntries(source: String): String = source
    .with("data class MapEntry__<K, V>(val key: K, val value: V) {", "data class MapEntry__<K, V>(val key: K, var value: V) { var kxMap: HashMap<K, V>? = null; " +
        "fun setValue(newValue: V): V { val old = value; value = newValue; val m = kxMap; if (m != null) m.put(key, newValue); return old }")
    .with("for ((k, v) in this) r.add(MapEntry__(k, v)); return r }", "for ((k, v) in this) { val e = MapEntry__(k, v); e.kxMap = this; r.add(e) }; return r }")
