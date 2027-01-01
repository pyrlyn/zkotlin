// Star projections as receivers, in varargs, objects, visitors and the functions of collections.
class Box<T>(val v: T) { fun self() = this; inner class In { fun o() = v } }
abstract class Key<K : Comparable<K>>(val k: K) { abstract val show: String; operator fun component1() = k; operator fun invoke(n: Int): String = "$n$k" }
class IK(k: Int) : Key<Int>(k) { override val show get() = "i$k" }
class SK(k: String) : Key<String>(k) { override val show get() = "s$k" }
object Reg { val keys = mutableListOf<Key<*>>(); fun reg(k: Key<*>) { keys.add(k) }; val first: Key<*> get() = keys.first() }
interface Vis<R> { fun visit(n: N<*>): R }
class N<T>(val v: T, val l: List<N<*>> = emptyList()) { fun <R> accept(x: Vis<R>): R = x.visit(this) }
class Cnt : Vis<Int> { override fun visit(n: N<*>): Int = 1 + n.l.sumOf { it.v.toString().length } }
fun <T> id(x: T): T = x
fun vis(vararg k: Key<*>): String = k.joinToString("") { it.show }
fun Box<*>.ext(): String = "e$v"
val Box<*>.len: Int get() = v.toString().length
fun main() {
    Reg.reg(IK(3)); Reg.reg(SK("x")); println(Reg.keys.map { it.show }); println(Reg.first.show); println(Reg.keys.map { it(2) })
    for (k in Reg.keys) { val (a) = k; println(a) }
    println(vis(IK(1), SK("b"))); println(N(1, listOf(N("ab"), N(2.5))).accept(Cnt()))
    val bs: List<Box<*>> = listOf(Box(1), Box("yy")); for (b in bs) println("${b.ext()} ${b.len}")
    println(id(bs[1]).v); println(bs.first().v); println(bs.firstOrNull { it.v is String }?.v); println(bs.associateBy { it.len }.keys)
    val b0 = bs[0]; if (b0.v is Int) println("int"); when (val q = b0.v) { is Int -> println(q + 1); else -> println("no") }
    var acc: Box<*> = bs[0]; for (b in bs) acc = b; println(acc.v)
    println(bs.sortedBy { it.len }.map { it.v }); println(bs.groupBy { it.v is String }.mapValues { (_, v) -> v.size })
    val f: () -> Box<*> = { bs[1] }; println(f().v); val r = runCatching { bs[0] }; println(r.getOrNull()?.v)
    println(bs.indexOf(bs[1])); println(bs[1] in bs); val h = bs[0].hashCode(); println(h == bs[0].hashCode())
}
