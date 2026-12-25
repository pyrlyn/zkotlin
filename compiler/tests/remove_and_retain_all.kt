fun main() {
    val m = mutableListOf(1, 2, 3, 2); println(m.removeAll(listOf(2))); println(m); println(m.removeAll(listOf(9))); println(m.retainAll(setOf(3, 4))); println(m); m.reverse(); println(m)
    val s = mutableSetOf(1, 2, 3, 4); println(s.removeAll(listOf(1, 9))); println(s.removeAll(setOf(9))); println(s.retainAll(arrayListOf(2, 3))); println(s); println(s.containsAll(listOf(2, 3))); println(s.containsAll(setOf(1))); println(s.removeAll { it == 2 }); println(s.retainAll { it > 5 }); println(s.isEmpty())
    val d = ArrayDeque(listOf(1, 2, 3, 4)); println(d.removeAll(listOf(1))); println(d); println(d.retainAll(setOf(2, 4))); println(d); println(d.removeAll { it > 3 }); println(d); println(d.retainAll { it > 1 })
    val w = arrayListOf("a", "b", "c"); w.removeAll(arrayOf("a")); w -= setOf("b"); println(w); println(w.removeAll(emptyList())); println(w.retainAll(emptySet<String>())); println(w)
    val t = mutableListOf<String?>("x", null, "y"); t.removeAll(listOf(null, "x")); println(t); val p = { n: Int -> n > 1 }; val q = mutableSetOf(1, 2); q.removeAll(p); println(q); val z = mutableListOf(1, 2); z.removeAll(p); println(z); z.removeAll(z); println(z)
}
