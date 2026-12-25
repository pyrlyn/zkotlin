class M { val d = IntArray(4); operator fun get(i: Int, j: Int) = d[i * 2 + j]; operator fun set(i: Int, j: Int, v: Int) { d[i * 2 + j] = v } }
fun m(): M { println("m"); return M() }
interface F { fun f(): Int }
val top = if (listOf(1).size == 1) object : F { override fun f() = 1 } else null
fun main() {
    val m = M(); val c = 3
    if (c > 5) m()[0, 0] += 1 else m[1, 1] += c
    when (c) { 3 -> m[0, 1] += 2; else -> m()[0, 0] -= 1 }
    var i = 0
    while (i < 2) m[i++, 0] += 7
    do m[0, 0] *= 2 while (m[0, 0] < 50)
    for (k in 0..1) for (f in listOf(object : F { override fun f() = k })) m[k, 1] += f.f()
    val o = if (c == 3) object : F { override fun f() = c } else object : F { override fun f() = 0 }
    println(m.d.toList()); println(o.f()); println(top?.f())
}
