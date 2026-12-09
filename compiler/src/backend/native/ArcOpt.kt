package zkotlin

// ARC optimization pass (--memory=arc): removes retain/release pairs that cancel out. It runs on the finished
// LLVM IR, after lowering and before `opt`, so it can be switched off (--arc-opt=off) to compare against the
// unoptimized counting, and it never has to be trusted by the code that emits the counts.
//
// LLVM cannot do this itself: after inlining, a pair is "add 1, store, load, subtract 1, compare with zero",
// and only the language knows that a count the function holds cannot be zero there.

/** What [arcOptimize] saw and did: counting calls in the input, and the pairs it removed. */
class ArcOptStats(val retains: Int, val releases: Int, val pairs: Int)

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
 * between two accesses in a block whatever is called in between, because no other code has their address.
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

/**
 * Removes `retain(x) ... release(x)` inside one basic block when nothing in between can release a reference
 * or look at a count. Between the two, x is held twice, so dropping both leaves every count as it was at every
 * instruction that can observe one:
 *
 * - a call may release anything, so any call other than a retain ends the window;
 * - a release of another value may destroy an object that holds x, so it ends the window too;
 * - an i64 load or store may read or write a count word (the reuse check does), so it ends the window.
 *
 * `x` is matched by value, not by name: two loads of one private local slot with no store between them are
 * the same reference. Nothing is tracked across basic blocks.
 */
fun arcOptimize(ir: String): Pair<String, ArcOptStats> {
    val lines = ir.split('\n')
    val out = ArrayList<String?>(lines.size)
    var retains = 0
    var releases = 0
    var pairs = 0
    var i = 0
    while (i < lines.size) {
        if (!lines[i].startsWith("define ")) { out.add(lines[i]); i++; continue }
        var end = i
        while (end < lines.size && lines[end] != "}") end++
        val body = lines.subList(i, minOf(end + 1, lines.size))
        val slots = privateSlots(body)
        val same = HashMap<String, String>()      // SSA value -> the earlier value it is known to equal
        val content = HashMap<String, String>()   // slot -> value it holds, within the current block
        val open = ArrayList<Pair<String, Int>>() // retains not yet matched: value, index in `out`
        fun canon(v: String) = same[v] ?: v
        for (l in body) {
            val idx = out.size
            out.add(l)
            if (l.isEmpty() || l[0] != ' ') { // a label or the function header: a new block starts
                if (l.endsWith(":") || l.startsWith("define ")) { content.clear(); open.clear() }
                continue
            }
            val cc = countingCall(l)
            when {
                cc != null && cc.first in ARC_RETAINS -> { retains++; open.add(canon(cc.second) to idx) }
                cc != null && isRelease(cc.first) -> {
                    releases++
                    val v = canon(cc.second)
                    val at = open.indexOfLast { it.first == v }
                    if (at >= 0) {
                        out[open[at].second] = null
                        out[idx] = null
                        open.removeAt(at)
                        pairs++
                    } else open.clear()
                }
                l.contains(" = load ptr, ptr %") -> {
                    val slot = slotOf(l)
                    if (slot != null && slot in slots) {
                        val v = l.substring(2, l.indexOf(' ', 2))
                        val known = content[slot]
                        if (known != null) same[v] = known else content[slot] = v
                    }
                }
                l.startsWith("  store ptr ") -> {
                    val slot = slotOf(l)
                    if (slot != null && slot in slots) {
                        val v = l.substring(12, l.indexOf(',', 12))
                        // A constant expression is not a single token; the slot is simply unknown after it.
                        if (v.indexOf(' ') < 0) content[slot] = canon(v) else content.remove(slot)
                    }
                }
                l.contains("call ") || l.contains("invoke ") ->
                    if (!l.contains("@llvm.dbg.") && !l.contains("@llvm.lifetime.")) open.clear()
                l.contains("load i64") || l.contains("store i64") || l.contains("atomicrmw") || l.contains("cmpxchg") -> open.clear()
            }
        }
        i = end + 1
    }
    val sb = StringBuilder(ir.length)
    var first = true
    for (l in out) if (l != null) { if (!first) sb.append('\n'); sb.append(l); first = false }
    return sb.toString() to ArcOptStats(retains, releases, pairs)
}
