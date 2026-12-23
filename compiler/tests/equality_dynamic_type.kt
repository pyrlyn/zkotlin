// `==`, `hashCode` and `toString` of values typed by an interface or a superclass use the dynamic type.
sealed interface Sh
data class Ci(val r: Int) : Sh
data object Em : Sh
sealed class Ev { data class K(val c: Int) : Ev(); class P : Ev() }
data class H(val s: Sh, val e: Ev, val n: Sh?)
interface Nm { val x: Int }
data class N1(override val x: Int) : Nm
fun mk(i: Int): Sh = if (i > 0) Ci(i) else Em
fun ev(i: Int): Ev = if (i > 0) Ev.K(i) else Ev.P()
fun nm(i: Int): Nm = N1(i)
fun main() {
    println(mk(1) == mk(1)); println(mk(1) == mk(2)); println(mk(0) == mk(0)); println(mk(1) != mk(1)); println(mk(1) == Ci(1)); println(Ci(1) == mk(1))
    println(ev(1) == ev(1)); println(ev(0) == ev(0)); println(ev(1) == ev(2))
    println(nm(1) == nm(1))
    println(H(mk(1), ev(1), null) == H(mk(1), ev(1), null)); println(H(mk(1), ev(1), mk(3)) == H(mk(1), ev(1), null))
    println(H(mk(1), ev(1), null))
    println(H(mk(1), ev(1), mk(2)).hashCode() == H(mk(1), ev(1), mk(2)).hashCode())
    println(listOf<Sh>(Ci(1), Em) == listOf<Sh>(Ci(1), Em)); println(listOf<Sh>(Ci(1)).contains(Ci(1))); println(listOf<Sh>(Ci(1), Em).indexOf(Em))
    val s: Sh? = null; println(s == mk(1)); println(mk(1) == s); println(s == null)
    println(ev(4))
}
