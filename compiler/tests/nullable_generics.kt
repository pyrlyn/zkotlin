// Nullable primitives in function types, generic classes and generic functions keep their nullability.
class Box<T>(val v: T) { fun get(): T = v; override fun toString() = "Box($v)" }
class Cache<K, V>(val load: (K) -> V?) { fun find(k: K): V? = load(k); fun has(k: K): Boolean = load(k) != null }
data class Two<A, B>(val a: A, val b: B)
fun find(s: String): Int? = if (s == "x") null else s.length
fun apply1(f: (String) -> Int?): String { val y = f("x"); val z = f("abc"); return "$y $z" }
fun <T, R> each(xs: List<T>, f: (T) -> R): List<R> { val r = ArrayList<R>(); for (x in xs) r.add(f(x)); return r }
fun <R> orElse(f: () -> R?, d: R): R { val v = f(); return if (v == null) d else v }
fun <T> id(x: T): T = x
fun opt(n: Int?, f: (Int?) -> String) = f(n)
fun main() {
    println(apply1 { find(it) }); println(apply1(::find)); println(apply1 { null }); println(apply1 { if (it == "x") null else 7 })
    val f: (String) -> Int? = { find(it) }; println(f("x")); println(f("ab") ?: -1); println(f("x") ?: -1); val r = f("abcd"); if (r != null) println(r + 1)
    println(each(listOf("x", "yy")) { find(it) }); println(each(listOf(1, 2)) { if (it > 1) it * 1.5 else null })
    println(orElse({ find("x") }, 5)); println(orElse({ find("abc") }, 5))
    val b = Box<Int?>(null); println(b); println(b.get() == null); println(Box<Int?>(3)); println(Box(find("x")).v)
    val c = Cache<String, Int> { find(it) }; println("${c.find("x")} ${c.find("abc")} ${c.has("x")} ${c.has("y")}")
    println(id(find("x"))); println(id<Long?>(4L)); println(Two(find("x"), find("y"))); println(Two(find("x"), 1) == Two<Int?, Int>(null, 1))
    println(opt(null) { if (it == null) "none" else "n$it" }); println(opt(4) { "n$it" })
    val g: (Int) -> Boolean? = { if (it == 0) null else it > 0 }; println("${g(0)} ${g(1)} ${g(-1)}")
    val h: () -> Char? = { null }; println(h()); val d: (Double?) -> Double = { it ?: 0.5 }; println(d(null) + d(2.0))
    println(listOf("1", "x", "3").map { it.toIntOrNull() }); println(listOf(1, null, 3).filterNotNull().sum())
    val hs = listOf<(Int) -> Int?>({ it }, { null }); println(hs.map { it(1) })
}
