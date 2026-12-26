// An `is` or null check of a property narrows it, as that of a variable
// expression parser and evaluator
sealed interface Tok1 { data class Num(val v: Double) : Tok1; data class Op(val c: Char) : Tok1; data class Id(val s: String) : Tok1; data object LP : Tok1; data object RP : Tok1 }
class LexError1(val pos: Int, msg: String) : Exception("$msg at $pos")
fun lex1(s: String): List<Tok1> = buildList { var i = 0; while (i < s.length) { val c = s[i]; when { c.isWhitespace() -> i++; c.isDigit() || c == '.' -> { val st = i; while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++; add(Tok1.Num(s.substring(st, i).toDouble())) }; c.isLetter() -> { val st = i; while (i < s.length && s[i].isLetterOrDigit()) i++; add(Tok1.Id(s.substring(st until i))) }; c in "+-*/^" -> { add(Tok1.Op(c)); i++ }; c == '(' -> { add(Tok1.LP); i++ }; c == ')' -> { add(Tok1.RP); i++ }; else -> throw LexError1(i, "unexpected '$c'") } } }
sealed class Ex1 { abstract fun eval(env: Map<String, Double>): Double
  class N(val v: Double) : Ex1() { override fun eval(env: Map<String, Double>) = v; override fun toString() = if (v % 1.0 == 0.0) v.toLong().toString() else "$v" }
  class V(val n: String) : Ex1() { override fun eval(env: Map<String, Double>) = env[n] ?: throw NoSuchElementException("unbound $n"); override fun toString() = n }
  class B(val op: Char, val l: Ex1, val r: Ex1) : Ex1() { override fun eval(env: Map<String, Double>): Double { val a = l.eval(env); val b = r.eval(env); return when (op) { '+' -> a + b; '-' -> a - b; '*' -> a * b; '/' -> a / b; '^' -> { var x = 1.0; repeat(b.toInt()) { x *= a }; x }; else -> error("op $op") } }; override fun toString() = "($l $op $r)" }
  class U(val e: Ex1) : Ex1() { override fun eval(env: Map<String, Double>) = -e.eval(env); override fun toString() = "-$e" } }
class P1(private val ts: List<Tok1>) { private var i = 0; private val prec = mapOf('+' to 1, '-' to 1, '*' to 2, '/' to 2, '^' to 3)
  private fun peek() = ts.getOrNull(i)
  fun parse(min: Int = 0): Ex1 { var l = atom(); while (true) { val op = (peek() as? Tok1.Op)?.c ?: break; val p = prec.getValue(op); if (p < min) break; i++; l = Ex1.B(op, l, parse(if (op == '^') p else p + 1)) }; return l }
  private fun atom(): Ex1 = when (val t = peek().also { i++ }) { is Tok1.Num -> Ex1.N(t.v); is Tok1.Id -> Ex1.V(t.s); Tok1.LP -> parse().also { check(peek() == Tok1.RP) { "expected )" }; i++ }; is Tok1.Op -> if (t.c == '-') Ex1.U(atom()) else throw IllegalArgumentException("unexpected ${t.c}"); null -> throw IllegalArgumentException("end of input"); Tok1.RP -> throw IllegalArgumentException("unexpected )") } }
fun simp(e: Ex1): Ex1 = when { e is Ex1.B && e.op == '*' && (e.l as? Ex1.N)?.v == 1.0 -> simp(e.r); e is Ex1.B && e.op == '+' && e.r is Ex1.N && e.r.v == 0.0 -> simp(e.l); e is Ex1.B -> Ex1.B(e.op, simp(e.l), simp(e.r)); else -> e }
fun main1() { val env = mapOf("x" to 3.0, "y2" to 0.5)
  for (s in listOf("1 + 2 * 3", "2 ^ 3 ^ 2", "(1+2)*x - -y2", "1 * x + 0", "4 / 0", "z", "1 +", "2 $ 3", "(1", "10 - 4 - 3")) println(s.padEnd(16) + try { val e = P1(lex1(s)).parse(); "$e = ${e.eval(env)} [${simp(e)}]" } catch (e: LexError1) { "lex: ${e.message} (${e.pos})" } catch (e: IllegalArgumentException) { "arg: ${e.message}" } catch (e: RuntimeException) { "${e::class.simpleName}: ${e.message}" }) }
open class Ex2; class N2(val v: Double) : Ex2(); class C2(val r: Ex2)
fun main2() { val c = C2(N2(2.0)); if (c.r is N2) println(c.r.v); if (c.r is N2 && c.r.v == 2.0) println("a"); println(when { c.r is N2 && c.r.v > 1.0 -> c.r.v; else -> 0.0 }); val x = if (c.r is N2) c.r.v else 1.0; println(x); println(c.r is N2 && c.r.v == 2.0) }
open class Ex3; class N3(val v: Double) : Ex3(); class C3(val r: Ex3) : Ex3()
fun f3(e: Ex3): Double { if (e is C3 && e.r is N3) return e.r.v; return 0.0 }
fun main3() { println(f3(C3(N3(2.0)))) }
open class Ex4; class N4(val v: Double) : Ex4(); class C4(val r: Ex4) : Ex4()
fun f4(e: Ex4): Double { if (e is C4) { if (e.r is N4) return e.r.v }; return 0.0 }
fun g4(e: Ex4): Boolean = e is C4 && e.r is N4 && e.r.v == 2.0
fun main4() { println(f4(C4(N4(2.0)))); println(g4(C4(N4(2.0)))) }
open class Ex5; class N5(val v: Double) : Ex5(); class C5(val r: Ex5, val s: String?) : Ex5() { fun q() = if (r is N5) r.v else 0.0; fun z() = r is N5 && r.v == 2.0; fun l(): Int { if (s != null && s.length > 1) return s.length; return -1 } }
fun main5() { val c = C5(N5(2.0), "abc"); println(c.q()); println(c.z()); println(c.l()); if (c.s != null) println(c.s.length); val o: Any? = c; if (o is C5 && o.s != null) println(o.s.length); val a = listOf(c)[0]; if (a.r !is N5) return; println(a.r.v) }
open class Ex6; class N6(val v: Double) : Ex6(); class C6(val r: Ex6, val s: String?, var m: Ex6, val o: Any?, val i: Int?) : Ex6()
interface HasR6 { val r: Ex6 }; class H6(override val r: Ex6) : HasR6
fun a6(c: C6) = if (c.r is N6) run { c.r.v + 1 } else 0.0
fun b6(c: C6): List<Double> = if (c.r is N6) listOf(1.0, 2.0).map { it * c.r.v } else emptyList()
fun d6(c: C6): Int { val i = c.i; if (c.i != null) { return c.i + 1 }; return i ?: -1 }
fun e6(c: C6): String = when (c.o) { is String -> c.o.uppercase() + c.o.length; is Int -> "${c.o + 1}"; is N6 -> "N6${c.o.v}"; null -> "null"; else -> "?" }
fun f6(c: C6): String { if (c.o !is String) return "no"; val t = c.o; return t.reversed() + c.o.length }
fun g6(c: C6): String { val m = c.m; c.m = Ex6(); return if (m is N6) "m${m.v}" else "e" }
fun h6(c: C6, d: C6): Boolean = c.r is N6 && d.r is N6 && c.r.v < d.r.v
fun k6(x: C6): String { var res = ""; for (c in listOf(x, C6(Ex6(), null, x, x, null))) { if (c.r !is N6) continue; res += c.r.v }; return res }
fun l6(c: C6): Int = c.s?.length ?: 0
fun m6(c: C6): Int = if (c.s != null && c.s.isNotEmpty() && c.o is C6 && c.o.s != null) c.s.length + c.o.s.length else -1
fun n6(c: C6) { require(c.r is N6) { "bad" }; println(c.r.v); checkNotNull(c.i); println(c.i + 1) }
fun p6(c: C6): Int { while (c.i != null && c.i > 0) return c.i; return 0 }
fun q6(c: C6): Double { val x = if (c.r is N6 && c.i != null) c.r.v * c.i else if (c.r is N6) c.r.v else 0.0; return x }
fun main6() {
    val c = C6(N6(2.5), "abc", N6(1.0), "str", 4); val z = C6(Ex6(), null, Ex6(), c, null); val y = C6(N6(3.0), "q", Ex6(), 7, null)
    for (t in listOf(c, z, y)) { println("${a6(t)} ${b6(t)} ${d6(t)} ${e6(t)} ${f6(t)} ${h6(c, t)} ${l6(t)} ${m6(t)} ${p6(t)} ${q6(t)}") }
    println(e6(C6(Ex6(), "", c, N6(0.5), 1))); println(g6(c)); println(g6(c)); println(k6(c)); n6(c); try { n6(z) } catch (e: IllegalArgumentException) { println(e.message) }
    val w = C6(Ex6(), "s", c, c, null); println(m6(w)); val hh: HasR6 = H6(N6(1.0)); val r = hh.r; if (r is N6) println(r.v)
}
sealed class Json7 { object Null : Json7(); class Num(val n: Int) : Json7(); class Arr(val items: List<Json7>) : Json7(); class Obj(val m: Map<String, Json7>) : Json7() }
class Pair27<A, B>(val a: A, val b: B)
class Node7(val value: Any, val next: Node7?) { fun sum(): Int = (if (value is Int) value else 0) + (if (next != null) next.sum() else 0)
  fun text(): String = when (value) { is String -> value + value.length; else -> "$value" } + (next?.text() ?: ".")
  fun last(): Node7 = if (next == null) this else next.last() }
fun Node7.len(): Int = if (next == null) 1 else 1 + next.len()
fun depth7(p: Pair27<Json7, Json7>): String = when { p.a is Json7.Num && p.b is Json7.Num -> "${p.a.n + p.b.n}"; p.a is Json7.Arr -> "arr${p.a.items.size}"; p.b is Json7.Obj -> "obj${p.b.m.keys}"; else -> "-" }
data class Req7(val body: String?, val user: User7?); data class User7(val name: String, val age: Int?)
fun check7(r: Req7): String { if (r.user == null || r.user.age == null) return "anon"; if (r.body == null) return r.user.name; return "${r.user.name}/${r.user.age + 1}/${r.body.length}" }
fun check27(r: Req7): String = if (r.user?.age != null) "has" else "none"
abstract class S7 { abstract val x: Any; fun t() = x.let { if (it is Int) it + 1 else 0 } }; class S17(override val x: Any) : S7()
class V7 { var p: Any = 1; fun text(): String { val q = p; return if (q is Int) "i${q + 1}" else "o" }; private val lz: String? by lazy { "z" }; fun z() = lz?.length }
fun main7() {
    val n = Node7(1, Node7("ab", Node7(2.5, Node7(5, null)))); println(n.sum()); println(n.text()); println(n.last().value); println(n.len())
    println(depth7(Pair27(Json7.Num(1), Json7.Num(2)))); println(depth7(Pair27(Json7.Arr(listOf(Json7.Null)), Json7.Null))); println(depth7(Pair27(Json7.Null, Json7.Obj(mapOf("k" to Json7.Null))))); println(depth7(Pair27(Json7.Null, Json7.Null)))
    println(check7(Req7("b", User7("u", 3)))); println(check7(Req7(null, User7("u", 3)))); println(check7(Req7("b", User7("u", null)))); println(check7(Req7("b", null))); println(check27(Req7(null, User7("u", 1))))
    println(S17(4).t()); println(V7().text()); println(V7().z())
}
interface Shape8; class Sq8(val a: Int) : Shape8; open class Box8<T>(val v: T); class Two8<T : Any>(val l: T?, val r: T)
fun a8(b: Box8<Shape8>) = if (b.v is Sq8) b.v.a else 0
fun b8(b: Box8<Int?>) = if (b.v != null) b.v + 1 else -1
fun c8(b: Box8<Any>) = if (b.v is Int) b.v + 1 else if (b.v is String) b.v.length else -1
fun <T : Any> d8(t: Two8<T>): T = if (t.l != null) t.l else t.r
fun e8(b: Box8<Box8<Shape8>>) = when { b.v.v is Sq8 -> b.v.v.a * 2; else -> 0 }
class Holder8(private val s: Shape8, val n: Int?) { val area: Int get() = if (s is Sq8) s.a * s.a else 0; fun plus(o: Holder8): Int = if (n != null && o.n != null) n + o.n else -1
  val inner get() = Inner(); inner class Inner { fun twice() = if (n != null) n * 2 else 0 } ; init { if (n != null) println("init ${n + 1}") } }
object Cfg8 { val port: Int? = 80; val name: String? = null }
val top: Any = "top"
fun f8() = (if (Cfg8.port != null) Cfg8.port + 1 else 0) + (if (Cfg8.name != null) Cfg8.name.length else 0)
fun g8() = if (top is String) top.length else 0
fun h8(b: Box8<Shape8>): Int { val s = b.v as? Sq8 ?: return -1; b.v as Sq8; return s.a + b.v.a }
fun main8() { println(a8(Box8(Sq8(3)))); println(b8(Box8(4))); println(b8(Box8(null))); println(c8(Box8(5))); println(c8(Box8("abc"))); println(c8(Box8(2.0))); println(d8(Two8(null, 3))); println(d8(Two8("l", "r"))); println(e8(Box8(Box8(Sq8(4)))))
  val x = Holder8(Sq8(5), 2); println(x.area); println(x.plus(Holder8(Sq8(1), 3))); println(x.plus(Holder8(Sq8(1), null))); println(x.inner.twice()); println(f8()); println(g8()); println(h8(Box8(Sq8(9)))) }
open class A9(val i: Int?); class B9(val s: String?, i: Int?) : A9(i) { fun q() = "q$s" }
fun f9(a: A9): String { a as B9; return a.q() }
fun g9(a: A9): String { val b = a as B9; return a.q() + b.i }
fun h9(a: A9): Int { a.i!!; return a.i + 1 }
fun j9(a: B9): Int { val n = a.s!!.length; val x = a.i!!; return a.i + x + n + a.s.length }
fun k9(x: Any): Int { val n = x as Int; return x + n }
fun l9(x: Int?): Int { x!!; return x + 1 }
fun m9(x: String?): Int { val y = x!!; return x.length + y.length }
fun n9(x: Any): Int { x as String; return x.length }
fun o9(x: Any?): Int { x as String?; return x?.length ?: 0 }
fun main9() { val b = B9("ss", 4); println(f9(b)); println(g9(b)); println(h9(b)); println(j9(b)); println(k9(3)); println(l9(4)); println(m9("abc")); println(n9("four")); println(o9(null) + o9("ab"))
  try { f9(A9(1)) } catch (e: ClassCastException) { println("cce") }; try { h9(A9(null)) } catch (e: NullPointerException) { println("npe") }; try { k9("s") } catch (e: ClassCastException) { println("cce2") } }
class Two10<T : Any>(val l: T?, val r: T)
class P10<T>(val a: T, val b: T) { override fun toString() = "$a:$b" }
class Q10<T>(val a: T?, val f: (T) -> T, val b: T) { fun g() = f(b) }
fun <T : Any> d10(t: Two10<T>): T = if (t.l != null) t.l else t.r
fun <T : Any> h10(a: T?, b: T) = a ?: b
fun o10(x: Any?): Int { return if (x is String?) x?.length ?: 0 else -1 }
fun o210(x: Any?): String { x as String?; return x ?: "null!" }
fun o310(x: Any?): Int = when (x) { is Int? -> (x ?: 0) + 1; is String? -> 5; else -> 7 }
class Bx10(val v: Any?); fun o410(b: Bx10): Int = if (b.v is String?) b.v?.length ?: 0 else -1; fun o510(b: Bx10): Int = if (b.v is Int?) (b.v ?: 9) + 1 else -1
fun main10() { println(Two10(null, 3).r); println(d10(Two10(null, 3))); println(d10(Two10(2, 3))); println(d10(Two10(null, "x"))); println(h10(null, 3)); println(P10(null, 3)); println(P10("a", null)); println(Q10(null, { it + 1 }, 4).g())
  for (x in listOf("ab", null, 3)) println("${o10(x)} ${if (x is Int) "i" else o210(x)} ${o310(x)} ${o410(Bx10(x))} ${o510(Bx10(x))}") }

fun main() { main1(); main2(); main3(); main4(); main5(); main6(); main7(); main8(); main9(); main10() }
