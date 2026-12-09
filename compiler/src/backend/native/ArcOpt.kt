package zkotlin

// ARC optimization pass (--memory=arc): removes retain/release pairs that cancel out. It runs on the finished
// LLVM IR, after lowering and before `opt`, so it can be switched off (--arc-opt=off) to compare against the
// unoptimized counting, and it never has to be trusted by the code that emits the counts.
//
// LLVM cannot do this itself: after inlining, a pair is "add 1, store, load, subtract 1, compare with zero",
// and only the language knows that a count the function holds cannot be zero there.

/**
 * What [arcOptimize] saw and did: counting calls in the input, the ones it removed, and how many of the removed
 * retains had a release in another basic block.
 */
class ArcOptStats(val retains: Int, val releases: Int, val removedRetains: Int, val removedReleases: Int, val acrossBlocks: Int)

private val ARC_RETAINS = setOf("@rt_retain", "@rt_hdr_retain", "@rt_weak_retain")
private val ARC_RELEASES = setOf("@rt_release_dyn", "@rt_list_release", "@rt_map_release", "@rt_sb_release",
    "@rt_weak_release", "@rt_str_release", "@rt_arr_release")

private fun isRelease(fn: String) = fn in ARC_RELEASES || fn.startsWith("@rel.")

/** `call void @fn(ptr %v)` as (fn, v), or null for any other instruction. */
private fun countingCall(line: String): Pair<String, String>? {
    if (!line.startsWith("  call void @")) return null
    val open = line.indexOf('(')
    val close = line.indexOf(')', open)
    if (open < 0 || close < 0 || !line.startsWith("ptr ", open + 1)) return null
    val arg = line.substring(open + 5, close)
    if (arg.indexOf(',') >= 0 || arg.indexOf(' ') >= 0) return null
    return line.substring(12, open) to arg
}

/** The slot of `%x = load ptr, ptr %slot` / `store ptr %v, ptr %slot`: the text after the last `ptr `. */
private fun slotOf(line: String): String? {
    val at = line.lastIndexOf(", ptr %")
    if (at < 0) return null
    var end = at + 7
    while (end < line.length && line[end] != ',' && line[end] != ' ') end++
    return line.substring(at + 6, end)
}

/**
 * Local slots (`alloca ptr`) that are only ever loaded from and stored to directly. Their content is known
 * between two accesses whatever is called in between, because no other code has their address.
 */
private fun privateSlots(body: List<String>): Set<String> {
    val slots = HashSet<String>()
    for (l in body) if (l.startsWith("  %") && l.contains(" = alloca ptr")) slots.add(l.substring(2, l.indexOf(' ', 2)))
    if (slots.isEmpty()) return slots
    for (l in body) {
        if (l.contains(" = alloca ")) continue
        val direct = if (l.contains(" = load ptr, ptr %") || l.startsWith("  store ptr ")) slotOf(l) else null
        var i = l.indexOf('%')
        while (i >= 0) {
            var end = i + 1
            while (end < l.length && (l[end].isLetterOrDigit() || l[end] == '.' || l[end] == '_' || l[end] == '$')) end++
            val name = l.substring(i, end)
            // A use anywhere but the pointer operand of a direct load/store lets the address escape.
            if (name in slots && !(name == direct && l.lastIndexOf(name) == i)) slots.remove(name)
            i = l.indexOf('%', end)
        }
    }
    return slots
}

private const val K_RETAIN = 1
private const val K_RELEASE = 2
private const val K_CLOSE = 3   // may release a reference or look at a count
private const val K_LOAD = 4    // of a private slot
private const val K_STORE = 5   // to a private slot

/** A basic block: lines [from, to) of the function body, and its edges as block numbers. */
private class ArcBlock(val from: Int, var to: Int) {
    val succ = ArrayList<Int>()
    val pred = ArrayList<Int>()
}

private fun isLabel(l: String) = l.isNotEmpty() && l[0] != ' ' && l.endsWith(":")

private val TERMINATORS = listOf("  br ", "  ret ", "  switch ", "  unreachable", "  resume ", "  indirectbr ")

/**
 * The blocks of a function body and the edges between them. When the body is not laid out the way this pass
 * reads it (a label it cannot resolve, an instruction after a terminator, a block without one), the blocks come
 * back without edges, and every block is then optimized on its own.
 */
private fun arcBlocks(body: List<String>): List<ArcBlock> {
    val blocks = ArrayList<ArcBlock>()
    val names = HashMap<String, Int>()
    blocks.add(ArcBlock(1, body.size - 1))
    for (j in 1 until body.size - 1) {
        if (!isLabel(body[j])) continue
        if (j > 1) { blocks.last().to = j; blocks.add(ArcBlock(j, body.size - 1)) }
        names["%" + body[j].dropLast(1)] = blocks.size - 1
    }
    var linked = true
    for ((b, blk) in blocks.withIndex()) {
        var ended = false
        for (j in blk.from until blk.to) {
            val l = body[j]
            if (l.isEmpty() || l[0] != ' ') continue
            // After the terminator only the table of a `switch` may follow.
            if (ended && !l.startsWith("    ") && !l.startsWith("  ]")) linked = false
            if (TERMINATORS.any { l.startsWith(it) } || l == "  ret void" || l.contains("invoke ")) ended = true
            var at = l.indexOf("label %")
            while (at >= 0) {
                var end = at + 7
                if (end < l.length && l[end] == '"') { end = l.indexOf('"', end + 1); end = if (end < 0) l.length else end + 1 }
                else while (end < l.length && l[end] != ',' && l[end] != ' ' && l[end] != ']' && l[end] != ')') end++
                val to = names[l.substring(at + 6, end)]
                if (to == null) linked = false else if (to !in blk.succ) blk.succ.add(to)
                at = l.indexOf("label %", end)
            }
        }
        if (!ended) linked = false
        if (!linked) break
        for (s in blk.succ) blocks[s].pred.add(b)
    }
    if (!linked) for (blk in blocks) { blk.succ.clear(); blk.pred.clear() }
    return blocks
}

/** The elements of sorted [a] that are also in sorted [b]. */
private fun meet(a: List<Int>, b: List<Int>): ArrayList<Int> {
    val r = ArrayList<Int>()
    var i = 0
    var j = 0
    while (i < a.size && j < b.size) {
        when {
            a[i] == b[j] -> { r.add(a[i]); i++; j++ }
            a[i] < b[j] -> i++
            else -> j++
        }
    }
    return r
}

/**
 * One function. Two forward analyses over its blocks, both "true on every path into the block" (the state at
 * the start of a block is what all its predecessors agree on), then the removal.
 *
 * 1. What each private slot holds, as the name of an SSA value. A load of a slot whose content is known is
 *    that value under another name, and so is a phi of one value: `x` is matched by value, not by name.
 * 2. Which retains are open: executed, with nothing since that can release a reference or look at a count.
 *    A release of the same value closes the newest open retain of it: a candidate pair.
 *
 * A retain is removed only when every path from it reaches such a release with the retain still open. One
 * that is open where a window ends (a call, a release of another value, a count access, a `ret`, an edge into
 * a block that another path enters without it) is kept, and then its releases are real releases that end the
 * windows of other retains, so the analysis runs again without it until no retain is lost that way.
 *
 * `if (c) retain(x) else retain(x)` followed by one release has a different retain on each path. Such retains
 * are put in one group, and what is open, lost or removed is then the group as a whole.
 */
private class ArcFunction(val body: List<String>) {
    val blocks = arcBlocks(body)
    val kind = IntArray(body.size)
    val arg = arrayOfNulls<String>(body.size)   // retain/release: the value; load: the loaded value; store: the stored one
    val slot = arrayOfNulls<String>(body.size)
    val root = BooleanArray(blocks.size)         // entered with nothing known: the entry, and blocks no path reaches
    val same = HashMap<String, String>()         // SSA value -> a value it equals (union-find parent)
    val banned = HashSet<Int>()                  // retains that stay
    val groupOf = IntArray(body.size) { it }     // retain line -> its group (union-find parent): retains one release cancels
    val pairOf = HashMap<Int, Int>()             // release line -> the group it cancels
    var retains = 0
    var releases = 0

    init {
        val slots = privateSlots(body)
        for (j in 1 until body.size - 1) {
            val l = body[j]
            if (l.isEmpty() || l[0] != ' ') continue
            val cc = countingCall(l)
            when {
                cc != null && cc.first in ARC_RETAINS -> { kind[j] = K_RETAIN; arg[j] = cc.second; retains++ }
                cc != null && isRelease(cc.first) -> { kind[j] = K_RELEASE; arg[j] = cc.second; releases++ }
                l.contains(" = load ptr, ptr %") -> {
                    val s = slotOf(l)
                    if (s != null && s in slots) { kind[j] = K_LOAD; slot[j] = s; arg[j] = l.substring(2, l.indexOf(' ', 2)) }
                }
                l.startsWith("  store ptr ") -> {
                    val s = slotOf(l)
                    if (s != null && s in slots) {
                        kind[j] = K_STORE; slot[j] = s
                        val v = l.substring(12, l.indexOf(',', 12))
                        // A constant expression is not a single token; the slot is simply unknown after it.
                        arg[j] = if (v.indexOf(' ') < 0) v else null
                    }
                }
                l.contains("call ") || l.contains("invoke ") ->
                    if (!l.contains("@llvm.dbg.") && !l.contains("@llvm.lifetime.")) kind[j] = K_CLOSE
                l.contains("load i64") || l.contains("store i64") || l.contains("atomicrmw") || l.contains("cmpxchg") -> kind[j] = K_CLOSE
            }
        }
        val seen = BooleanArray(blocks.size)
        val todo = ArrayList<Int>()
        todo.add(0); seen[0] = true
        while (todo.isNotEmpty()) for (s in blocks[todo.removeAt(todo.size - 1)].succ) if (!seen[s]) { seen[s] = true; todo.add(s) }
        for (b in blocks.indices) root[b] = b == 0 || !seen[b] || blocks[b].pred.isEmpty()
    }

    fun rep(v: String): String {
        var r = v
        while (true) r = same[r] ?: break
        return r
    }

    /** `%x = phi ptr [ %a, %p ], [ %b, %q ]` whose incoming values are all one value: %x is that value too. */
    fun samePhi(l: String) {
        var value: String? = null
        var at = l.indexOf("[ ")
        while (at >= 0) {
            val end = l.indexOf(',', at)
            if (end < 0) return
            val v = rep(l.substring(at + 2, end))
            if (value != null && value != v) return
            value = v
            at = l.indexOf("[ ", end)
        }
        val x = rep(l.substring(2, l.indexOf(' ', 2)))
        if (value != null && x != value) same[x] = value
    }

    /** Analysis 1 to its fixed point, then the equalities it proves. */
    fun slotContents() {
        val outs = arrayOfNulls<HashMap<String, String>>(blocks.size)
        fun enter(b: Int): HashMap<String, String>? {
            if (root[b]) return HashMap()
            var st: HashMap<String, String>? = null
            for (p in blocks[b].pred) {
                val o = outs[p] ?: continue
                if (st == null) st = HashMap(o) else st.entries.removeAll { o[it.key] != it.value }
            }
            return st
        }
        fun run(b: Int, st: HashMap<String, String>, prove: Boolean) {
            for (j in blocks[b].from until blocks[b].to) {
                if (prove && kind[j] == 0 && body[j].contains(" = phi ptr ")) samePhi(body[j])
                if (kind[j] == K_LOAD) {
                    val known = st[slot[j]!!]
                    if (known == null) st[slot[j]!!] = arg[j]!!
                    else if (prove) { val a = rep(arg[j]!!); val k = rep(known); if (a != k) same[a] = k }
                } else if (kind[j] == K_STORE) {
                    val v = arg[j]
                    if (v != null) st[slot[j]!!] = v else st.remove(slot[j]!!)
                }
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for (b in blocks.indices) {
                val st = enter(b) ?: continue
                run(b, st, false)
                // A state only ever loses facts, so the loop ends whatever the order of the blocks.
                outs[b]?.let { old -> st.entries.removeAll { old[it.key] != it.value } }
                if (st != outs[b]) { outs[b] = st; changed = true }
            }
        }
        for (b in blocks.indices) run(b, enter(b) ?: HashMap(), true)
    }

    fun group(r: Int): Int {
        var g = r
        while (groupOf[g] != g) g = groupOf[g]
        return g
    }

    /**
     * Analysis 2 to its fixed point for the current [banned] and groups. Returns the groups that turned out to
     * stay, or null when it merged groups instead (the caller runs it again).
     */
    fun openRetains(): Set<Int>? {
        val key = arrayOfNulls<String>(body.size)
        for (j in body.indices) if (kind[j] == K_RETAIN || kind[j] == K_RELEASE) key[j] = rep(arg[j]!!)
        val outs = arrayOfNulls<ArrayList<Int>>(blocks.size)
        fun enter(b: Int): ArrayList<Int>? {
            if (root[b]) return ArrayList()
            var st: ArrayList<Int>? = null
            for (p in blocks[b].pred) {
                val o = outs[p] ?: continue
                st = if (st == null) ArrayList(o) else meet(st, o)
            }
            return st
        }
        fun run(b: Int, open: ArrayList<Int>, lost: MutableSet<Int>?) {
            for (j in blocks[b].from until blocks[b].to) {
                when (kind[j]) {
                    K_RETAIN -> if (j !in banned) {
                        val g = group(j)
                        var at = open.size
                        while (at > 0 && open[at - 1] > g) at--
                        // The state holds a group once, so it cannot say "held twice by this group".
                        if (at > 0 && open[at - 1] == g) lost?.add(g) else open.add(at, g)
                    }
                    K_RELEASE -> {
                        val at = open.indexOfLast { key[it] == key[j] }
                        if (at >= 0) { if (lost != null) pairOf[j] = open[at]; open.removeAt(at) }
                        else { lost?.addAll(open); open.clear() }
                    }
                    K_CLOSE -> { lost?.addAll(open); open.clear() }
                }
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for (b in blocks.indices) {
                var st = enter(b) ?: continue
                run(b, st, null)
                outs[b]?.let { st = meet(st, it) }
                if (st != outs[b]) { outs[b] = st; changed = true }
            }
        }
        pairOf.clear()
        val lost = HashSet<Int>()
        val ins = Array(blocks.size) { enter(it) ?: ArrayList() }
        val ends = Array(blocks.size) { b -> ArrayList(ins[b]).also { run(b, it, lost) } }
        // A value retained on every way into a block, by a different retain on each: those retains are one
        // group from here on, and the group is open in the block where none of them was.
        var merged = false
        for (b in blocks.indices) {
            val preds = blocks[b].pred
            if (root[b] || preds.size < 2) continue
            for (g in ends[preds[0]]) {
                if (group(g) != g) continue // already merged in this round
                val others = ArrayList<Int>()
                for (p in preds) {
                    val with = ends[p].filter { key[it] == key[g] }
                    if (with.size != 1) { others.clear(); break }
                    others.add(group(with[0]))
                }
                if (others.any { it != g }) { for (o in others) if (group(o) != g) groupOf[group(o)] = g; merged = true }
            }
        }
        if (merged) return null
        // Still open at the end of a block: lost on an edge into a block that does not start with it, and at
        // a `ret` or `unreachable`.
        for (b in blocks.indices) {
            if (blocks[b].succ.isEmpty()) lost.addAll(ends[b])
            else for (s in blocks[b].succ) for (g in ends[b]) if (g !in ins[s]) lost.add(g)
        }
        return lost
    }

    /** The lines to drop, and how many of the dropped retains had a release in another block. */
    fun optimize(): Pair<Set<Int>, Int> {
        if (retains == 0 || releases == 0) return emptySet<Int>() to 0
        slotContents()
        val all = body.indices.filter { kind[it] == K_RETAIN }
        while (true) {
            val lost = openRetains() ?: continue
            if (lost.isEmpty()) break
            for (r in all) if (group(r) in lost) banned.add(r)
        }
        val blockOf = IntArray(body.size)
        for ((b, blk) in blocks.withIndex()) for (j in blk.from until blk.to) blockOf[j] = b
        val drop = HashSet<Int>(pairOf.keys)
        var across = 0
        for (r in all) {
            if (r in banned) continue
            val g = group(r)
            drop.add(r)
            if (pairOf.any { it.value == g && blockOf[it.key] != blockOf[r] }) across++
        }
        return drop to across
    }
}

/**
 * Removes `retain(x) ... release(x)` when nothing in between can release a reference or look at a count.
 * Between the two, x is held twice, so dropping both leaves every count as it was at every instruction that
 * can observe one:
 *
 * - a call may release anything, so any call other than a retain ends the window;
 * - a release of another value may destroy an object that holds x, so it ends the window too;
 * - an i64 load or store may read or write a count word (the reuse check does), so it ends the window.
 *
 * The retain and its release may be in different basic blocks ([ArcFunction] says when that is safe); `x` is
 * matched by value, not by name.
 */
fun arcOptimize(ir: String): Pair<String, ArcOptStats> {
    val lines = ir.split('\n')
    val out = ArrayList<String>(lines.size)
    var retains = 0
    var releases = 0
    var removedRetains = 0
    var removedReleases = 0
    var across = 0
    var i = 0
    while (i < lines.size) {
        if (!lines[i].startsWith("define ")) { out.add(lines[i]); i++; continue }
        var end = i
        while (end < lines.size && lines[end] != "}") end++
        if (end == lines.size) { while (i < end) out.add(lines[i++]); break }
        val f = ArcFunction(lines.subList(i, end + 1))
        val (drop, far) = f.optimize()
        retains += f.retains
        releases += f.releases
        across += far
        for (j in f.body.indices) {
            if (j !in drop) out.add(f.body[j])
            else if (f.kind[j] == K_RETAIN) removedRetains++ else removedReleases++
        }
        i = end + 1
    }
    return out.joinToString("\n") to ArcOptStats(retains, releases, removedRetains, removedReleases, across)
}
