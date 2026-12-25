// A cache, an event bus, a report and a tree of Comparable: `x < v` is also compiled for Tree<Nothing>
// LRU cache, event bus, small state machine
class Lru1<K, V>(private val cap: Int) { private val map = LinkedHashMap<K, V>(); var hits = 0; private set
  operator fun get(k: K): V? { val v = map.remove(k) ?: return null; map[k] = v; hits++; return v }
  operator fun set(k: K, v: V) { map.remove(k); if (map.size >= cap) map.remove(map.keys.first()); map[k] = v }
  val keys: List<K> get() = map.keys.toList() }
class Bus1 { private val hs = mutableMapOf<String, MutableList<(Any?) -> Unit>>(); fun on(t: String, h: (Any?) -> Unit): () -> Unit { hs.getOrPut(t) { mutableListOf() } += h; return { hs[t]?.remove(h) } }
  fun emit(t: String, p: Any? = null) { hs[t]?.toList()?.forEach { it(p) } } }
enum class St1(val terminal: Boolean = false) { Idle { override fun next(e: Char) = if (e == 's') Run else this }, Run { override fun next(e: Char) = when (e) { 'p' -> Idle; 'x' -> Done; else -> this } }, Done(true) { override fun next(e: Char): St1 = this }; abstract fun next(e: Char): St1 }
fun main1() {
  val c = Lru1<String, Int>(2); c["a"] = 1; c["b"] = 2; println(c["a"]); c["c"] = 3; println(c["b"]); println(c.keys); println(c.hits)
  val b = Bus1(); val log = StringBuilder(); val off = b.on("x") { log.append("1:$it ") }; b.on("x") { p -> if (p is Int) log.append("2:${p * 2} ") }; b.emit("x", 5); off(); b.emit("x", "s"); b.emit("y"); println(log.trim())
  println("aspsxq".fold(St1.Idle as St1) { s, ch -> s.next(ch) }); println("aspsxq".runningFold(St1.Idle) { s: St1, ch -> s.next(ch) }); println(St1.values().filter { it.terminal })
}
// CSV report with grouping and formatting
data class Row2(val date: String, val cat: String, val amount: Double, val tags: Set<String> = emptySet())
class ParseError2(line: Int, cause: Throwable) : Exception("line $line: ${cause.message}", cause)
fun parse2(text: String): List<Row2> = text.trimIndent().lines().drop(1).mapIndexed { i, l -> try { val (d, c, a, t) = l.split(","); Row2(d, c.trim(), a.toDouble(), t.split("|").filter { it.isNotBlank() }.toSet()) } catch (e: NumberFormatException) { throw ParseError2(i + 2, e) } }
fun Double.money(): String { val s = kotlin.math.abs(this); val w = s.toLong(); val f = ((s - w) * 100 + 0.5).toInt(); return (if (this < 0) "-" else "") + w.toString().reversed().chunked(3).joinToString(",").reversed() + "." + f.toString().padStart(2, '0') }
fun main2() {
  val rows = parse2("""
    date,cat,amount,tags
    2024-01-03, food,12.5,a|b
    2024-01-15, rent,1200,c
    2024-02-01, food,-3.25,
    2024-02-11, fun,1234567.891,b|a|b
  """)
  val by = rows.groupBy { it.cat }.mapValues { (_, r) -> r.sumOf { it.amount } }.entries.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
  for ((k, v) in by) println("${k.padEnd(6)}|${v.money().padStart(14)}")
  println(rows.flatMap { it.tags }.groupingBy { it }.eachCount()); println(rows.map { it.date.substringBeforeLast('-') }.distinct()); println(rows.partition { it.amount > 100 }.let { (a, b) -> a.size to b.size })
  println(rows.maxByOrNull { it.amount }?.copy(tags = setOf("z"))); try { parse2("h\n1,2,x,3") } catch (e: ParseError2) { println(e.message); println(e.cause is NumberFormatException) }
  println(rows.zipWithNext { a, b -> b.amount - a.amount }.map { it.money() }); println(rows.associate { it.date to it.tags.size }.filterValues { it > 0 }.keys)
}
// matrix, generic tree, operators
class Matrix3(val r: Int, val c: Int, init: (Int, Int) -> Int = { _, _ -> 0 }) { private val d = Array(r) { i -> IntArray(c) { j -> init(i, j) } }
  operator fun get(i: Int, j: Int) = d[i][j]; operator fun set(i: Int, j: Int, v: Int) { d[i][j] = v }
  operator fun times(o: Matrix3): Matrix3 { require(c == o.r) { "$c != ${o.r}" }; return Matrix3(r, o.c) { i, j -> (0 until c).sumOf { k -> this[i, k] * o[k, j] } } }
  infix fun pow(n: Int): Matrix3 = when { n == 0 -> Matrix3(r, r) { i, j -> if (i == j) 1 else 0 }; n % 2 == 1 -> this * (this pow n - 1); else -> (this * this) pow n / 2 }
  override fun equals(other: Any?) = other is Matrix3 && r == other.r && c == other.c && d.contentDeepEquals(other.d); override fun hashCode() = d.contentDeepHashCode(); override fun toString() = d.joinToString("\n") { it.joinToString(" ") } }
sealed class Tree3<out T : Comparable<@UnsafeVariance T>> { object Leaf : Tree3<Nothing>(); class Node<T : Comparable<T>>(val l: Tree3<T>, val v: T, val r: Tree3<T>) : Tree3<T>() }
fun <T : Comparable<T>> Tree3<T>.add(x: T): Tree3<T> = when (this) { is Tree3.Leaf -> Tree3.Node(Tree3.Leaf, x, Tree3.Leaf); is Tree3.Node -> if (x < v) Tree3.Node(l.add(x), v, r) else if (x > v) Tree3.Node(l, v, r.add(x)) else this }
fun <T : Comparable<T>> Tree3<T>.walk(f: (T) -> Unit) { if (this is Tree3.Node) { l.walk(f); f(v); r.walk(f) } }
fun main3() { val f = Matrix3(2, 2) { i, j -> if (i + j < 2) 1 else 0 }; println(f pow 10); println(f * f == (f pow 2)); println((f pow 3).hashCode() == (f * f * f).hashCode()); try { f * Matrix3(3, 1) } catch (e: IllegalArgumentException) { println(e.message) }
  f[1, 1] += 5; println(f[1, 1]); var t: Tree3<String> = Tree3.Leaf; for (w in "the quick brown fox jumps over the lazy dog".split(' ')) t = t.add(w); val o = mutableListOf<String>(); t.walk { o += it }; println(o); t.walk { print(it) }; println() }

fun main() { main1(); main2(); main3() }
