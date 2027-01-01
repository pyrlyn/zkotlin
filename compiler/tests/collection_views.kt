// Changes through a view of a map or a list, `MutableIterator.remove` and `MutableEntry.setValue`.
class User(val name: String, var tags: MutableMap<String, Int>)

class Countdown(var n: Int) : Iterator<Int> { override fun hasNext() = n > 0; override fun next(): Int = n-- }

fun dropSmall(it: MutableIterator<Int>, limit: Int): Int { var n = 0; while (it.hasNext()) if (it.next() < limit) { it.remove(); n++ }; return n }

fun fresh() = mutableMapOf("a" to 1, "b" to 2, "c" to 3, "d" to 2)

fun main() {
    val m = fresh()
    println(m.keys.remove("a")); println(m.keys.remove("zz")); println(m)
    println(m.values.remove(2)); println(m.values.remove(77)); println(m)
    println(m.keys.removeAll { it > "c" }); println(m)
    val q = fresh()
    println(q.values.removeAll { it == 2 }); println(q); println(q.entries.retainAll { it.key == "c" }); println(q)
    val s = fresh()
    println(s.keys.removeAll(listOf("a", "x"))); println(s.keys.retainAll(setOf("b", "c"))); println(s)
    println(s.values.removeAll(listOf(3, 9))); println(s); println(s.values.retainAll(listOf(5))); println(s.isEmpty())
    val u = User("u", fresh())
    u.tags.entries.removeAll { (k, v) -> k == "a" || v == 3 }; println(u.tags); u.tags.keys.clear(); println(u.tags.size)

    val byText = mutableMapOf<User, String>(); byText[u] = "x"; byText[User("w", fresh())] = "y"
    byText.keys.removeAll { it.name == "w" }; println(byText.values.toList())

    val l = mutableListOf(5, 3, 9, 1, 7, 2)
    l.subList(1, 4).sort(); println(l)
    l.subList(0, 2).clear(); println(l)
    println(l.subList(1, 3).removeAt(0)); println(l)
    l.subList(0, 2).add(100); println(l); l.subList(1, 3).reverse(); println(l)
    println(l.subList(0, 3).removeAll { it > 50 }); println(l)
    val limit = 6; l.subList(0, l.size).retainAll { it < limit }; println(l)

    val part = mutableListOf(3, 1, 2); var at = 1
    part.subList(0, 2)[0] = 9; println(part); part.subList(1, 3)[1] += 5; println(part)
    println(part.subList(0, 2)[at]++); println(part); println(--part.subList(1, 3)[at]); println(part)
    part.subList(0, 1)[0] = at++; println("$part $at")
    part.subList(0, 2) += 8; println(part); part.subList(1, 3) -= listOf(8, 2); println(part)
    val copy = part.asReversed().toMutableList(); copy[0] = 70; copy += 4; println("$copy $part")

    val nums = mutableListOf(1, 20, 3, 40); println(dropSmall(nums.iterator(), 10)); println(nums)
    val set = mutableSetOf(1, 20, 3, 40); println(dropSmall(set.iterator(), 10)); println(set)
    val names = mutableListOf("ann", "bob", "cy"); val i = names.iterator()
    while (i.hasNext()) { val n = i.next(); if (n.length == 3) i.remove() }
    println(names)
    val e = fresh(); val ei = e.entries.iterator()
    while (ei.hasNext()) { val x = ei.next(); if (x.key == "a") ei.remove() else x.setValue(x.value * 10) }
    println(e)
    val ki = e.keys.iterator(); ki.next(); ki.remove(); println(e)
    val vi = e.values.iterator(); while (vi.hasNext()) if (vi.next() == 30) vi.remove(); println(e)
    val mi = e.iterator(); while (mi.hasNext()) { mi.next(); mi.remove() }; println(e)
    try { names.iterator().remove() } catch (x: IllegalStateException) { println("nothing to remove") }
    println(Countdown(3).asSequence().toList())

    val r = fresh()
    for (x in r) x.setValue(x.value + 1)
    println(r); for (x in r.entries) if (x.key == "b") println(x.setValue(0)); println(r)
    r.entries.forEach { it.setValue(it.value * 2) }; println(r); println(r.entries.first { it.value == 0 }.key)
    val t = mutableMapOf("k" to listOf(1)); for (x in t) x.setValue(x.value + 2); println(t)
}
