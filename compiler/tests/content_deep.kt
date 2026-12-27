// `contentDeepEquals`, `contentDeepHashCode` and `contentDeepToString`.
class M(val n: Int) { val d = Array(n) { i -> IntArray(n) { j -> i + j } }
  fun same(o: M) = d.contentDeepEquals(o.d)
  override fun equals(other: Any?) = other is M && d.contentDeepEquals(other.d)
  override fun hashCode() = d.contentDeepHashCode() }
fun fields() { val a = M(2); val b = M(2); println(a.same(b)); println(a == b); println(a.d.contentDeepEquals(b.d)); println(a.hashCode() == b.hashCode()); println(a.d.contentEquals(b.d)) }
fun main() {
    fields()
    val a = arrayOf(doubleArrayOf(1.0, Double.NaN), doubleArrayOf(2.0)); val b = arrayOf(doubleArrayOf(1.0, Double.NaN), doubleArrayOf(2.0))
    println(a.contentDeepEquals(b)); println(a.contentDeepToString())
    val x = arrayOf(intArrayOf(1, 2), intArrayOf(3)); val y = arrayOf(intArrayOf(1, 2), intArrayOf(4))
    println(x.contentDeepEquals(y)); println(x contentDeepEquals arrayOf(intArrayOf(1, 2), intArrayOf(3))); println(x.contentDeepToString()); println(x.contentDeepHashCode() == arrayOf(intArrayOf(1, 2), intArrayOf(3)).contentDeepHashCode())
    val s = arrayOf(arrayOf("a", "b"), arrayOf("c")); println(s.contentDeepEquals(arrayOf(arrayOf("a", "b"), arrayOf("c")))); println(s.contentDeepToString()); println(s.contentDeepHashCode())
    val n = arrayOf(arrayOf(intArrayOf(1)), arrayOf(intArrayOf(2, 3))); println(n.contentDeepToString()); println(n.contentDeepEquals(arrayOf(arrayOf(intArrayOf(1)), arrayOf(intArrayOf(2, 3)))))
    println(arrayOf(1, 2).contentDeepEquals(arrayOf(1, 2))); println(arrayOf(booleanArrayOf(true)).contentDeepToString()); println(arrayOf(arrayOf<String?>(null, "z")).contentDeepToString())
}
