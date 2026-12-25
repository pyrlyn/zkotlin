// Function values that give a subtype or take a supertype, also where the values are boxed.
open class A(val n: String)
class B : A("b")
fun mk(f: () -> A) = f().n
fun <T : A> via(f: () -> T): String { val g: () -> A = f; return mk(f) + g().n }
fun objects() { val f: () -> B = { B() }; println(mk(f)); println(via { B() }); val h: (A) -> String = { it.n }; val k: (B) -> Any = h; println(k(B())); val m = mutableMapOf<String, () -> Any>(); m["x"] = f; println((m["x"]!!() as A).n)
  val q: () -> Int = { 4 }; val r: () -> Any = q; println(r()) }
fun app(f: (String) -> Any?) = f("ab")
fun num(f: (Int) -> Any) = f(3)
fun opt(f: () -> Int?) = f()
fun main() {
    objects()
    val up: (Any) -> String = { "<$it>" }; println(app(up)); println(num(up)); val len: (String) -> Int = { it.length }; println(app(len)); println(app(String::length))
    val i: () -> Int = { 7 }; println(opt(i)); var n: (() -> Int)? = null; val o: (() -> Any)? = n; println(o == null); n = i; val p: (() -> Any)? = n; println(p?.invoke())
    val c: (Any?) -> Int = { it.hashCode() }; println(listOf("a", "b").map(c)); println(listOf(1, 2).map(up))
    val ext: Any.() -> String = { "e$this" }; val e2: Int.() -> Any = ext; println(5.e2());
}
