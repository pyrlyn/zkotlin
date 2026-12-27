class Graph(val n: Int) {
    val adj = List(n) { mutableListOf<Int>() }
    fun edge(a: Int, b: Int) { adj[a].add(b); adj[b].add(a) }
    fun components(): List<List<Int>> {
        val seen = BooleanArray(n); val out = ArrayList<List<Int>>()
        for (s in 0 until n) if (!seen[s]) { val cur = mutableListOf<Int>(); fun dfs(v: Int) { seen[v] = true; cur += v; for (w in adj[v]) if (!seen[w]) dfs(w) }; dfs(s); out += cur.sorted() }
        return out
    }
}
fun permutations(s: String): List<String> { val out = mutableListOf<String>(); val chars = s.toList()
    fun go(rest: List<Char>, acc: String) { if (rest.isEmpty()) { out.add(acc); return }; for (c in rest) go(rest - c, acc + c) }
    go(chars, ""); return out }
fun main() {
    val g = Graph(6); g.edge(0, 1); g.edge(1, 2); g.edge(3, 4); println(g.components()); println(permutations("abc"))
    val memo = HashMap<Int, Long>(); fun fib(n: Int): Long = if (n < 2) n.toLong() else memo.getOrPut(n) { fib(n - 1) + fib(n - 2) }
    println(fib(80))
    val names = listOf("x", "y"); fun rep(k: Int, vararg p: String): String = if (k == 0) p.joinToString() + names else rep(k - 1, *p, names[k % 2])
    println(rep(3, "a"))
}
