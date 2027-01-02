// Lists, maps, arrays and function values of one kind of box, or of several, for parameters with a star in them.
class Box<T>(val v: T) { fun show() = "b$v" }
interface Src<out T> { fun next(): T }
class One(val x: Int) : Src<Int> { override fun next() = x }
fun total(l: List<Box<*>>): String { var s = ""; for (b in l) s += b.v; return s + l.size }
fun maps(m: Map<String, Box<*>>): String = m.values.joinToString { it.v.toString() } + m.size
fun srcs(l: Collection<Src<*>>): String = l.joinToString { it.next().toString() }
fun arr(a: Array<Box<*>>): Int { a[0] = Box("new"); return a.size }
fun pairs(l: List<Pair<*, *>>): String = l.joinToString { "${it.first}=${it.second}" }
fun it1(l: Iterable<Box<*>>): String = l.map { it.v }.toString()
fun st(l: Set<Box<*>>): Int = l.size
fun mut(l: MutableList<Box<*>>) { l.add(Box("m")); l.add(Box(2)) }
fun f0(f: () -> Box<*>): String = "" + f().v
fun f1(f: (Int) -> List<Box<*>>): String = f(1).joinToString { "${it.v}" }
fun <T> gen(l: List<Box<*>>, x: T): String = "$x${l[0].v}"
class Keep(val l: List<Box<*>>) { fun all() = l.map { it.v } }
fun ret(): List<Box<*>> { val l = listOf(Box(1), Box(2)); return l }
fun main() {
    val ints = listOf(Box(1), Box(2)); println(total(ints)); println(total(listOf(Box("a")))); println(total(emptyList())); println(ints[0].v + 1)
    val m = mapOf("a" to Box(1)); println(maps(m)); println(maps(mapOf("x" to Box(1), "y" to Box("s"))))
    val ss = listOf(One(3)); println(srcs(ss)); val s2: List<Src<Int>> = ss; println(srcs(s2))
    val a = arrayOf<Box<*>>(Box(1)); println(arr(a)); println(a[0].v)
    println(pairs(listOf(1 to 2, 3 to 4))); println(pairs(listOf(1 to "x", "y" to 4))); val ps = listOf("q" to 1); println(pairs(ps))
    println(it1(ints)); println(it1(setOf(Box("z")))); println(st(setOf(Box(1)))); val ml = mutableListOf<Box<*>>(); mut(ml); println(total(ml))
    val fi = { Box(5) }; println(f0(fi)); println(f0 { Box("k") }); println(f1 { listOf(Box(it)) }); println(f1 { ints })
    println(gen(ints, 'c')); println(Keep(ints).all()); println(ret().size); println(Keep(ret()).all())
    println(total(ints.filter { it.v > 1 })); println(total(ints + ints)); println(total(List(2) { Box(it) }))
}
