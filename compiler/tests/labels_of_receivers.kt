// this@label: the receivers of lambdas, classes and extensions from inside other lambdas, objects and templates
import kotlinx.coroutines.*
fun main1() = runBlocking { println(coroutineScope { listOf(1, 2).map { i -> async { f1(this@coroutineScope, i) } }.awaitAll() }); println(with("ab") { listOf(1).map { this@with.length + it } }); val r = this@runBlocking.isActive; println(r) }
suspend fun f1(s: CoroutineScope, i: Int): Int = s.async { i * 2 }.await()
fun main2() { println(with("ab") { listOf(1).map { this@with.length + it } }) }
fun main3() = runBlocking { println(coroutineScope { val a = listOf(1, 2).map { this@coroutineScope.isActive }; a }); val r = this@runBlocking.isActive; println(r) }
fun main4() = runBlocking { println(coroutineScope { val a = this@coroutineScope.isActive; a }) }
fun String.ext(): List<String> = with(3) { listOf("x").map { it + this@ext + this@with + this } }
class K5(val v: Int) { fun g() = buildString { append(v); listOf(1, 2).forEach { x -> this@buildString.append(x); with(x) { this@buildString.append("<${this@K5.v}${this@with}>") } } } }
class Html5(val name: String) { val kids = mutableListOf<Any>(); fun tag(n: String, f: Html5.() -> Unit) { kids += Html5(n).apply(f) }; override fun toString() = "$name$kids" }
fun html5(f: Html5.() -> Unit) = Html5("html").apply(f)
fun main5() {
    println("ab".ext()); println(K5(7).g())
    println(html5 { tag("a") { this@html5.kids += name; tag("b") { this@html5.kids += this@tag.name + this@html5.name; kids += "t" } } })
    println(buildList { listOf(1, 2).forEach { this@buildList.add(it); listOf(5).forEach { x -> this@buildList += x } } })
    println(buildList<Int> { repeat(2) { this@buildList.add(it) } })
    println(sequence { listOf(1, 2).forEach { this@sequence.yield(it) } }.toList())
    val r = "q".run outer@{ listOf(1).map { x -> this@outer + x + "z".let { this@outer.length } } }; println(r)
    println(with("ab") { listOf(1, 2).map { if (it == 1) return@map 0; this@with.length + it } })
    println("ab".run { val o = object { val n = this@run.length }; o.n })
}
fun main6() { println(buildList { listOf(1, 2).forEach { this@buildList.add(it); listOf(5).forEach { x -> this@buildList += x } } }) }
fun main7() { println(buildList { listOf(1, 2).forEach { this@buildList.add(it) } }) }
fun main8() { println(buildList { listOf(1, 2).forEach { this@buildList.add(it); listOf(5).forEach { x -> this@buildList.add(x) } } }) }
fun main9() { println("ab".run { val o = object { val n = this@run.length; fun f() = listOf(n).map { this@run + it }[0]; fun g() = this@run + "g" }; o.f() + o.g() }); println(with(5) { listOf(1).map { val o = object { val n = this@with + it }; o.n } }) }
class K10(val v: Int) { fun g() = buildString { with(3) { append(this@K10.v) } } }
fun main10() { println(K10(7).g()) }
class K11(val v: Int) { fun g() = buildString { with(3) { append("<${this@K11.v}>") } } }
fun main11() { println(K11(7).g()) }
class K12(val v: Int) { fun g() = buildString { listOf(1).forEach { x -> with(x) { this@buildString.append("<${this@K12.v}${this@with}>") } } } }
fun main12() { println(K12(7).g()) }
class K13(val v: Int) { fun g() = buildString { listOf(1).forEach { x -> this@buildString.append(x); with(x) { append(this@K13.v) } } } }
fun main13() { println(K13(7).g()) }
class O14(val a: Int) { inner class I(val b: Int) { fun s() = "${this@O14.a} ${this@I.b} ${with("x") { "${this@I.b}$this${this@O14.a}" }}" }; val q = "q".let { "${this@O14.a}$it" }; fun String.e() = "${this@O14.a}${this@e}${this}" ; fun r() = "z".e() }
fun find14(xs: List<Int>): String = "r=${xs.map { if (it > 1) return@map "big$it"; "s" }}"
fun main14() { println(O14(1).I(2).s()); println(O14(3).q + O14(4).r()); println(find14(listOf(1, 2))) }

fun main() { main1(); main2(); main3(); main4(); main5(); main6(); main7(); main8(); main9(); main10(); main11(); main12(); main13(); main14() }
