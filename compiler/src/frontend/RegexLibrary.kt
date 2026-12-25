package zkotlin

/** Programs that use regular expressions, unless they declare a `Regex` of their own. */
private val REGEX_USE = Regex("""\b(Regex|RegexOption|MatchResult|MatchGroup)\b|\.toRegex\(""")
private val OWN_REGEX = Regex("""\b(class|object|interface|typealias)\s+Regex\b""")
fun usesRegex(src: String): Boolean = REGEX_USE.containsMatchIn(src) && !OWN_REGEX.containsMatchIn(src)

/**
 * `kotlin.text.Regex`: a backtracking matcher with the syntax of `java.util.regex`. Character classes and case-insensitive matching know
 * ASCII letters only, and positions count bytes, like the rest of the library. Unsupported syntax is an `IllegalArgumentException`.
 * The `kxr_` functions are the members of String that take a regex (`kxrp_`: and a function); the backend picks them by the types of the arguments.
 */
const val REGEX_LIBRARY = """
enum class RegexOption { IGNORE_CASE, MULTILINE, LITERAL, UNIX_LINES, COMMENTS, DOT_MATCHES_ALL, CANON_EQ }
data class MatchGroup(val value: String, val range: IntRange)
interface MatchResult {
    val range: IntRange
    val value: String
    val groups: MatchGroupCollection
    val groupValues: List<String>
    val destructured: KxDestructured
    fun next(): MatchResult?
}
class KxDestructured(val match: MatchResult) {
    fun toList(): List<String> { val r = ArrayList<String>(); var i = 1; while (i < match.groupValues.size) { r.add(match.groupValues[i]); i++ }; return r }
    operator fun component1(): String = match.groupValues[1]
    operator fun component2(): String = match.groupValues[2]
    operator fun component3(): String = match.groupValues[3]
    operator fun component4(): String = match.groupValues[4]
    operator fun component5(): String = match.groupValues[5]
    operator fun component6(): String = match.groupValues[6]
    operator fun component7(): String = match.groupValues[7]
    operator fun component8(): String = match.groupValues[8]
    operator fun component9(): String = match.groupValues[9]
    operator fun component10(): String = match.groupValues[10]
}
class MatchGroupCollection(private val input: String, private val regs: IntArray, private val names: HashMap<String, Int>) {
    val size: Int get() = regs.size / 2
    operator fun get(index: Int): MatchGroup? {
        if (index < 0 || index >= size) throw IndexOutOfBoundsException("No group " + index)
        val from = regs[2 * index]
        return if (from < 0) null else MatchGroup(kxSlice(input, from, regs[2 * index + 1]), IntRange(from, regs[2 * index + 1] - 1))
    }
    operator fun get(name: String): MatchGroup? = get(names[name] ?: throw IllegalArgumentException("No group with name <" + name + ">"))
}
class KxMatch(private val regex: Regex, private val input: String, private val n: Int, private val regs: IntArray) : MatchResult {
    override val range: IntRange get() = IntRange(regs[0], regs[1] - 1)
    override val value: String get() = kxSlice(input, regs[0], regs[1])
    override val groups: MatchGroupCollection get() = MatchGroupCollection(input, regs, regex.names)
    override val groupValues: List<String> get() {
        val r = ArrayList<String>(); var i = 0
        while (i < regs.size) { r.add(if (regs[i] < 0) "" else kxSlice(input, regs[i], regs[i + 1])); i += 2 }
        return r
    }
    override val destructured: KxDestructured get() = KxDestructured(this)
    override fun next(): MatchResult? {
        val from = if (regs[1] > regs[0]) regs[1] else if (regs[1] < n) regs[1] + kxCharLen(input, regs[1], n) else regs[1] + 1
        return if (from > n) null else regex.search(input, from, n)
    }
}
// Strings are UTF-8: a character of the pattern or of the input may take several bytes.
// The length of a string is counted anew every time it is asked for, so the matcher keeps it ([n]) and reads the bytes unchecked.
fun kxCharLen(s: String, i: Int, n: Int): Int { val b = kxStrChar(s, i).code and 255; val k = if (b < 192) 1 else if (b < 224) 2 else if (b < 240) 3 else 4; return if (i + k > n) n - i else k }
fun kxCharAt(s: String, i: Int, n: Int): Int {
    val b = kxStrChar(s, i).code and 255
    if (b < 192) return b
    val len = kxCharLen(s, i, n)
    var c = b and (if (b < 224) 31 else if (b < 240) 15 else 7); var k = 1
    while (k < len) { c = (c shl 6) or (kxStrChar(s, i + k).code and 63); k++ }
    return c
}
fun kxSlice(s: String, from: Int, to: Int): String { val b = StringBuilder(); var i = from; while (i < to) { b.append(kxStrChar(s, i)); i++ }; return b.toString() }
fun kxFold(c: Int): Int = if (c >= 65 && c <= 90) c + 32 else c
fun kxWordChar(c: Int): Boolean = c >= 97 && c <= 122 || c >= 65 && c <= 90 || c >= 48 && c <= 57 || c == 95
fun kxLineEnd(c: Int): Boolean = c == 10 || c == 13 || c == 0x85 || c == 0x2028 || c == 0x2029

/** A character class: ranges and nested classes, intersected with [also]. */
class KxCharSet(var negated: Boolean) {
    val bounds = ArrayList<Int>(); val parts = ArrayList<KxCharSet>(); var also: KxCharSet? = null
    fun add(from: Int, to: Int) { bounds.add(from); bounds.add(to) }
    fun has(c: Int): Boolean {
        var r = false; var i = 0
        while (!r && i < bounds.size) { r = c >= bounds[i] && c <= bounds[i + 1]; i += 2 }
        i = 0
        while (!r && i < parts.size) { r = parts[i].has(c); i++ }
        val o = also
        if (r && o != null) r = o.has(c)
        return r != negated
    }
    fun hasFold(c: Int): Boolean = has(c) || c >= 65 && c <= 90 && has(c + 32) || c >= 97 && c <= 122 && has(c - 32)
}
/**
 * [op]: 0 end, 1 character [a], 2 the same without case, 3 character of set [a], 4 sequence, 5 alternatives, 6 repetition from [a] to [b] times
 * ([mode] 1 lazy, 2 possessive), 7 group [a], 8 to 11 and 18 start and end of the text or a line, 12 back reference to group [a], 13 look-around or
 * atomic group, 14 and 15 word boundary or not, 16 and 17 any character, 24 line break. Only in the code: 19 remember the position in register [a],
 * 20 try [a] and later [b], 21 jump, 22 and 23 begin and check a round of a loop, which ends when a round matched nothing.
 */
class KxNode(val op: Int, val a: Int, val b: Int, val mode: Int, val kids: ArrayList<KxNode>)

/** Pattern -> syntax tree -> code of [KxMatcher], three numbers an instruction. */
class KxRegexParser(private val src: String, ignoreCase: Boolean, multiline: Boolean, dotAll: Boolean, comments: Boolean) {
    private var p = 0; private var fold = ignoreCase; private var lines = multiline; private var all = dotAll; private var spaced = comments
    var groups = 1; val names = HashMap<String, Int>(); val sets = ArrayList<KxCharSet>(); val code = ArrayList<Int>(); private var marks = 0
    fun bad(message: String): String = message + " near index " + p + "\n" + src
    private fun leaf(op: Int, a: Int): KxNode = KxNode(op, a, 0, 0, ArrayList<KxNode>())
    private fun inner(op: Int, a: Int, b: Int, mode: Int, kid: KxNode): KxNode { val k = ArrayList<KxNode>(); k.add(kid); return KxNode(op, a, b, mode, k) }
    private fun more(): Boolean = p < src.length
    private fun at(s: String): Boolean { var k = 0; while (k < s.length) { if (p + k >= src.length || src[p + k] != s[k]) return false; k++ }; return true }
    private fun take(s: String): Boolean { if (!at(s)) return false; p += s.length; return true }
    fun parse(): KxNode { val n = alternatives(); if (more()) throw IllegalArgumentException(bad("Unmatched closing ')'")); return n }
    private fun alternatives(): KxNode {
        val f = fold; val l = lines; val d = all; val x = spaced
        val alts = ArrayList<KxNode>(); alts.add(sequence())
        while (take("|")) alts.add(sequence())
        fold = f; lines = l; all = d; spaced = x
        return if (alts.size == 1) alts[0] else KxNode(5, 0, 0, 0, alts)
    }
    private fun sequence(): KxNode {
        val items = ArrayList<KxNode>()
        while (more() && !at("|") && !at(")")) {
            if (spaced && (src[p] == ' ' || src[p] == '\n' || src[p] == '\t' || src[p] == '\r')) { p++; continue }
            if (spaced && at("#")) { while (more() && src[p] != '\n') p++; continue }
            if (take("\\Q")) {
                while (more() && !at("\\E")) { items.add(char(kxCharAt(src, p, src.length))); p += kxCharLen(src, p, src.length) }
                // A quantifier after the quotation is for its last character.
                if (take("\\E") && items.size > 0) items.add(repeated(items.removeAt(items.size - 1)))
                continue
            }
            val a = atom()
            if (a != null) items.add(repeated(a))
        }
        return if (items.size == 1) items[0] else KxNode(4, 0, 0, 0, items)
    }
    private fun char(c: Int): KxNode = if (fold) leaf(2, kxFold(c)) else leaf(1, c)
    private fun set(s: KxCharSet): KxNode { sets.add(s); return KxNode(3, sets.size - 1, if (fold) 1 else 0, 0, ArrayList<KxNode>()) }
    private fun repeated(atom: KxNode): KxNode {
        var n = atom
        while (more()) {
            var lo = 0; var hi = -1
            if (take("*")) { } else if (take("+")) lo = 1 else if (take("?")) hi = 1
            else if (at("{")) {
                p++; lo = number(); hi = lo
                if (take(",")) hi = if (at("}")) -1 else number()
                if (!take("}")) throw IllegalArgumentException(bad("Unclosed counted closure"))
                if (hi >= 0 && hi < lo) throw IllegalArgumentException(bad("Illegal repetition range"))
            } else return n
            val mode = if (take("?")) 1 else if (take("+")) 2 else 0
            n = inner(6, lo, hi, mode, n)
        }
        return n
    }
    private fun number(): Int {
        if (!more() || src[p] < '0' || src[p] > '9') throw IllegalArgumentException(bad("Illegal repetition"))
        var n = 0
        while (more() && src[p] >= '0' && src[p] <= '9') { n = n * 10 + (src[p].code - 48); if (n > 100000) throw IllegalArgumentException(bad("Illegal repetition range")); p++ }
        return n
    }
    private fun atom(): KxNode? {
        if (take("(")) return group()
        if (take("[")) return set(charClass(true))
        if (take(".")) return leaf(if (all) 17 else 16, 0)
        if (take("^")) return leaf(if (lines) 9 else 8, 0)
        if (take("$")) return leaf(if (lines) 11 else 10, 0)
        if (at("*") || at("+") || at("?")) throw IllegalArgumentException(bad("Dangling meta character '" + src[p] + "'"))
        if (at("{")) throw IllegalArgumentException(bad("Illegal repetition"))
        if (take("\\")) return escaped()
        val c = kxCharAt(src, p, src.length); p += kxCharLen(src, p, src.length)
        return char(c)
    }
    private fun group(): KxNode? {
        var kind = -1
        if (take("?:")) kind = 0 else if (take("?=")) kind = 1 else if (take("?!")) kind = 2 else if (take("?<=")) kind = 3 else if (take("?<!")) kind = 4 else if (take("?>")) kind = 5
        else if (take("?<")) {
            val from = p
            while (more() && src[p] != '>') p++
            val name = src.substring(from, p)
            if (!take(">") || name.isEmpty()) throw IllegalArgumentException(bad("named capturing group is missing trailing '>'"))
            if (name in names) throw IllegalArgumentException(bad("Named capturing group <" + name + "> is already defined"))
            names[name] = groups
        } else if (take("?")) {
            var on = true; val f = fold; val l = lines; val d = all; val x = spaced
            while (more() && !at(")") && !at(":")) {
                val c = src[p]; p++
                if (c == '-') on = false else if (c == 'i') fold = on else if (c == 'm') lines = on else if (c == 's') all = on else if (c == 'x') spaced = on
                else if (c != 'u' && c != 'd') throw IllegalArgumentException(bad("Unknown inline modifier"))
            }
            if (take(")")) return null
            p++
            val n = alternatives()
            fold = f; lines = l; all = d; spaced = x
            if (!take(")")) throw IllegalArgumentException(bad("Unclosed group"))
            return n
        }
        val index = groups
        if (kind < 0) groups++
        val body = alternatives()
        if (!take(")")) throw IllegalArgumentException(bad("Unclosed group"))
        return if (kind < 0) inner(7, index, 0, 0, body) else if (kind == 0) body else inner(13, 0, 0, kind, body)
    }
    private fun escaped(): KxNode {
        if (!more()) throw IllegalArgumentException(bad("Unexpected internal error"))
        val c = src[p]
        if (c >= '1' && c <= '9') {
            var n = c.code - 48; p++
            while (more() && src[p] >= '0' && src[p] <= '9' && n * 10 + (src[p].code - 48) < groups) { n = n * 10 + (src[p].code - 48); p++ }
            return KxNode(12, n, if (fold) 1 else 0, 0, ArrayList<KxNode>())
        }
        if (take("k<")) {
            val from = p
            while (more() && src[p] != '>') p++
            val name = src.substring(from, p); p++
            return KxNode(12, names[name] ?: throw IllegalArgumentException(bad("named capturing group <" + name + "> does not exist")), if (fold) 1 else 0, 0, ArrayList<KxNode>())
        }
        if (take("b")) return leaf(14, 0)
        if (take("B")) return leaf(15, 0)
        if (take("A")) return leaf(8, 0)
        if (take("z")) return leaf(18, 0)
        if (take("Z")) return leaf(10, 0)
        if (take("R")) return leaf(24, 0)
        val s = classEscape()
        return if (s != null) set(s) else char(charEscape())
    }
    /** `\d`, `\w`, `\p{Alpha}`, ...: null when the escape is one character. */
    private fun classEscape(): KxCharSet? {
        val c = src[p]
        val s = KxCharSet(c == 'D' || c == 'W' || c == 'S' || c == 'P')
        if (c == 'd' || c == 'D') s.add(48, 57)
        else if (c == 'w' || c == 'W') { s.add(97, 122); s.add(65, 90); s.add(48, 57); s.add(95, 95) }
        else if (c == 's' || c == 'S') { s.add(9, 13); s.add(32, 32) }
        else if (c == 'h') { s.add(9, 9); s.add(32, 32); s.add(160, 160) }
        else if (c == 'p' || c == 'P') {
            val from = p + 1
            val end = src.indexOf("}", from)
            if (from >= src.length || src[from] != '{' || end < 0) throw IllegalArgumentException(bad("Unknown character property"))
            val name = src.substring(from + 1, end)
            if (name == "Alpha") { s.add(97, 122); s.add(65, 90) } else if (name == "Digit") s.add(48, 57) else if (name == "Alnum") { s.add(97, 122); s.add(65, 90); s.add(48, 57) }
            else if (name == "Upper") s.add(65, 90) else if (name == "Lower") s.add(97, 122) else if (name == "Punct") { s.add(33, 47); s.add(58, 64); s.add(91, 96); s.add(123, 126) }
            else if (name == "Space") { s.add(9, 13); s.add(32, 32) } else if (name == "Blank") { s.add(9, 9); s.add(32, 32) } else if (name == "XDigit") { s.add(48, 57); s.add(65, 70); s.add(97, 102) }
            else if (name == "Graph") s.add(33, 126) else if (name == "Print") s.add(32, 126) else if (name == "Cntrl") { s.add(0, 31); s.add(127, 127) } else if (name == "ASCII") s.add(0, 127)
            else throw IllegalArgumentException(bad("Character property {" + name + "} is not supported"))
            p = end
        } else return null
        p++
        return s
    }
    private fun charEscape(): Int {
        val c = src[p]
        if (c == 'x' || c == 'u') { val n = if (c == 'x') 2 else 4; p++; var v = 0; var k = 0; while (k < n) { val d = if (more()) "0123456789abcdef".indexOf(kxFold(src[p].code).toChar().toString()) else -1; if (d < 0) throw IllegalArgumentException(bad("Illegal hexadecimal escape sequence")); v = v * 16 + d; p++; k++ }; return v }
        if (c == '0') { p++; var v = 0; var k = 0; while (more() && k < 3 && src[p] >= '0' && src[p] <= '7' && v * 8 + (src[p].code - 48) < 256) { v = v * 8 + (src[p].code - 48); p++; k++ }; return v }
        if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z') {
            p++
            return if (c == 'n') 10 else if (c == 't') 9 else if (c == 'r') 13 else if (c == 'f') 12 else if (c == 'a') 7 else if (c == 'e') 27 else if (c == 'v') 11 else throw IllegalArgumentException(bad("Illegal/unsupported escape sequence"))
        }
        val r = kxCharAt(src, p, src.length); p += kxCharLen(src, p, src.length)
        return r
    }
    /** From after its `[` ([opened]) or an `&&` in it up to and with the `]`. */
    private fun charClass(opened: Boolean): KxCharSet {
        val s = KxCharSet(opened && take("^")); var first = opened
        while (true) {
            if (!more()) throw IllegalArgumentException(bad("Unclosed character class"))
            if (!first && take("]")) return s
            first = false
            if (take("[")) { s.parts.add(charClass(true)); continue }
            if (take("&&")) { s.also = charClass(false); return s }
            if (at("\\") && p + 1 < src.length) { p++; val e = classEscape(); if (e != null) { s.parts.add(e); continue }; p-- }
            val from = classChar()
            if (at("-") && p + 1 < src.length && src[p + 1] != ']' && src[p + 1] != '[') { p++; val to = classChar(); if (to < from) throw IllegalArgumentException(bad("Illegal character range")); s.add(from, to) } else s.add(from, from)
        }
    }
    private fun classChar(): Int { if (take("\\")) return charEscape(); val c = kxCharAt(src, p, src.length); p += kxCharLen(src, p, src.length); return c }
    private fun mayBeEmpty(n: KxNode): Boolean {
        if (n.op == 1 || n.op == 2 || n.op == 3 || n.op == 16 || n.op == 17 || n.op == 24) return false
        if (n.op == 4) { for (k in n.kids) if (!mayBeEmpty(k)) return false; return true }
        if (n.op == 5) { for (k in n.kids) if (mayBeEmpty(k)) return true; return false }
        if (n.op == 6) return n.a == 0 || mayBeEmpty(n.kids[0])
        if (n.op == 7) return mayBeEmpty(n.kids[0])
        return true
    }
    fun emit(op: Int, a: Int, b: Int): Int { if (code.size > 1500000) throw IllegalArgumentException(bad("Pattern is too large")); code.add(op); code.add(a); code.add(b); return code.size - 3 }
    /** The preferred way first: into the body, or for a lazy repetition past it. */
    private fun split(lazy: Boolean): Int { val at = emit(20, 0, 0); if (lazy) code[at + 2] = code.size else code[at + 1] = code.size; return if (lazy) at + 1 else at + 2 }
    fun gen(n: KxNode) {
        if (n.op == 4) { for (k in n.kids) gen(k) }
        else if (n.op == 5) {
            val ends = ArrayList<Int>(); var i = 0
            while (i < n.kids.size - 1) { val other = split(false); gen(n.kids[i]); ends.add(emit(21, 0, 0) + 1); code[other] = code.size; i++ }
            gen(n.kids[i])
            for (e in ends) code[e] = code.size
        } else if (n.op == 6 && n.mode == 2) { val at = emit(13, 0, 5); gen(KxNode(6, n.a, n.b, 0, n.kids)); emit(0, 0, 0); code[at + 1] = code.size }
        else if (n.op == 6) {
            val body = n.kids[0]; var i = 0
            while (i < n.a) { gen(body); i++ }
            if (n.b < 0) {
                val top = code.size; val exit = split(n.mode == 1); val mark = if (mayBeEmpty(body)) marks++ else -1
                if (mark >= 0) emit(22, mark, 0)
                gen(body)
                val check = if (mark >= 0) emit(23, mark, 0) + 2 else -1
                emit(21, top, 0); code[exit] = code.size
                if (check >= 0) code[check] = code.size
            } else {
                val exits = ArrayList<Int>()
                while (i < n.b) { exits.add(split(n.mode == 1)); gen(body); i++ }
                for (e in exits) code[e] = code.size
            }
        } else if (n.op == 7) { emit(19, 2 * n.a, 0); gen(n.kids[0]); emit(19, 2 * n.a + 1, 0) }
        else if (n.op == 13) { val at = emit(13, 0, n.mode); gen(n.kids[0]); emit(0, 0, 0); code[at + 1] = code.size }
        else emit(n.op, n.a, n.b)
    }
    /** The registers: the bounds of the groups, then the positions where the loops with a possibly empty body began. */
    fun registers(): Int = 2 * groups + marks
}

/** Backtracking matcher. The stack holds choices (code, position) and, as (-1 - register, value), what to restore on the way back to them. */
class KxMatcher(private val code: IntArray, private val sets: ArrayList<KxCharSet>, private val groups: Int, registers: Int, private val s: String, private val n: Int) {
    val regs = IntArray(registers); private var stack = IntArray(64); private var sp = 0
    private fun push(a: Int, b: Int) {
        if (sp + 2 > stack.size) { val more = IntArray(stack.size * 2); var i = 0; while (i < sp) { more[i] = stack[i]; i++ }; stack = more }
        stack[sp] = a; stack[sp + 1] = b; sp += 2
    }
    private fun word(i: Int): Boolean = i >= 0 && i < n && kxWordChar(kxStrChar(s, i).code and 255)
    private fun lineEnd(i: Int): Boolean = kxLineEnd(kxCharAt(s, i, n))
    /** Runs the code at [start] from position [from]: the end of the match or -1. [upTo] >= 0: only a match that ends there. */
    fun run(start: Int, from: Int, upTo: Int): Int {
        val base = sp; var pc = start; var i = from
        while (true) {
            val op = code[pc]; val a = code[pc + 1]; val b = code[pc + 2]; var ok = true
            if (op == 1) { if (i < n && (if (a < 128) kxStrChar(s, i).code == a else kxCharAt(s, i, n) == a)) { i += if (a < 128) 1 else kxCharLen(s, i, n); pc += 3 } else ok = false }
            else if (op == 20) { push(b, i); pc = a }
            else if (op == 21) pc = a
            else if (op == 3) { if (i < n) { val c = kxCharAt(s, i, n); if (if (b == 1) sets[a].hasFold(c) else sets[a].has(c)) { i += kxCharLen(s, i, n); pc += 3 } else ok = false } else ok = false }
            else if (op == 16 || op == 17) { if (i < n && (op == 17 || !lineEnd(i))) { i += kxCharLen(s, i, n); pc += 3 } else ok = false }
            else if (op == 2) { if (i < n && kxFold(kxCharAt(s, i, n)) == a) { i += kxCharLen(s, i, n); pc += 3 } else ok = false }
            else if (op == 19 || op == 22) { val r = if (op == 19) a else 2 * groups + a; push(-1 - r, regs[r]); regs[r] = i; pc += 3 }
            else if (op == 23) pc = if (regs[2 * groups + a] == i) b else pc + 3
            else if (op == 0) { if (upTo < 0 || i == upTo) return i; ok = false }
            else if (op == 8) { ok = i == 0; pc += 3 }
            else if (op == 9) { ok = i == 0 || i < n && (kxStrChar(s, i - 1) == '\n' || kxStrChar(s, i - 1) == '\r' && kxStrChar(s, i) != '\n'); pc += 3 }
            else if (op == 10 || op == 11) {
                ok = i == n || lineEnd(i) && !(kxStrChar(s, i) == '\n' && i > 0 && kxStrChar(s, i - 1) == '\r') && (op == 11 || i + kxCharLen(s, i, n) == n || kxStrChar(s, i) == '\r' && i + 2 == n && kxStrChar(s, i + 1) == '\n')
                pc += 3
            }
            else if (op == 18) { ok = i == n; pc += 3 }
            else if (op == 24) {
                ok = i < n && (lineEnd(i) || kxStrChar(s, i).code == 11 || kxStrChar(s, i).code == 12)
                if (ok) i += if (kxStrChar(s, i) == '\r' && i + 1 < n && kxStrChar(s, i + 1) == '\n') 2 else kxCharLen(s, i, n)
                pc += 3
            }
            else if (op == 14 || op == 15) { ok = (word(i - 1) != word(i)) == (op == 14); pc += 3 }
            else if (op == 12) {
                val f = if (a < groups) regs[2 * a] else -1; val len = if (f < 0) 0 else regs[2 * a + 1] - f; var k = 0
                ok = f >= 0 && i + len <= n
                while (ok && k < len) { val x = kxStrChar(s, f + k).code; val y = kxStrChar(s, i + k).code; if (x != y && (b == 0 || kxFold(x) != kxFold(y))) ok = false; k++ }
                i += len; pc += 3
            } else {
                // 1, 2: lookahead and its negation, 3, 4: lookbehind, 5: a group that is not tried again.
                val before = IntArray(regs.size); var k = 0
                while (k < regs.size) { before[k] = regs[k]; k++ }
                val at = sp; var end = -1
                if (b == 3 || b == 4) { var f = i; while (f >= 0 && end < 0) { end = run(pc + 3, f, i); f-- } } else end = run(pc + 3, i, -1)
                sp = at; k = 0
                val wanted = b != 2 && b != 4
                while (k < regs.size) { if (end >= 0 && wanted) { if (regs[k] != before[k]) push(-1 - k, before[k]) } else regs[k] = before[k]; k++ }
                ok = (end >= 0) == wanted
                if (ok && b == 5) i = end
                pc = a
            }
            if (!ok) {
                var found = false
                while (sp > base && !found) { sp -= 2; val c = stack[sp]; if (c >= 0) { pc = c; i = stack[sp + 1]; found = true } else regs[-1 - c] = stack[sp + 1] }
                if (!found) return -1
            }
        }
    }
    /** The bounds of the groups of a match from [from] exactly (up to the end of the text if [whole]), or null. */
    fun match(from: Int, whole: Boolean): IntArray? {
        var i = 0
        while (i < regs.size) { regs[i] = -1; i++ }
        sp = 0
        val end = run(0, from, if (whole) n else -1)
        if (end < 0) return null
        val r = IntArray(2 * groups)
        i = 2
        while (i < r.size) { val open = regs[i] >= 0 && regs[i + 1] >= 0; r[i] = if (open) regs[i] else -1; r[i + 1] = if (open) regs[i + 1] else -1; i++; i++ }
        r[0] = from; r[1] = end
        return r
    }
}
class Regex(val pattern: String, val options: Set<RegexOption>) {
    constructor(pattern: String) : this(pattern, HashSet<RegexOption>())
    constructor(pattern: String, option: RegexOption) : this(pattern, kxOneOption(option))
    val names = HashMap<String, Int>(); private val code: IntArray; private val sets: ArrayList<KxCharSet>; private val groups: Int; private val registers: Int
    init {
        val text = if (RegexOption.LITERAL in options) kxLiteral(pattern) else pattern
        val parser = KxRegexParser(text, RegexOption.IGNORE_CASE in options, RegexOption.MULTILINE in options, RegexOption.DOT_MATCHES_ALL in options, RegexOption.COMMENTS in options)
        parser.gen(parser.parse()); parser.emit(0, 0, 0)
        val c = IntArray(parser.code.size); var i = 0
        while (i < c.size) { c[i] = parser.code[i]; i++ }
        code = c; sets = parser.sets; groups = parser.groups; registers = parser.registers()
        for ((k, v) in parser.names) names[k] = v
    }
    private fun matcher(input: String, n: Int): KxMatcher = KxMatcher(code, sets, groups, registers, input, n)
    fun search(input: String, from: Int, n: Int): MatchResult? {
        val m = matcher(input, n); var i = from
        while (i <= n) {
            if (i == n || code[0] != 1 || code[1] > 127 || kxStrChar(input, i).code == code[1]) { val r = m.match(i, false); if (r != null) return KxMatch(this, input, n, r) }
            i += if (i < n) kxCharLen(input, i, n) else 1
        }
        return null
    }
    fun find(input: String, startIndex: Int = 0): MatchResult? {
        if (startIndex < 0 || startIndex > input.length) throw IndexOutOfBoundsException("Illegal start index")
        return search(input, startIndex, input.length)
    }
    fun findAll(input: String, startIndex: Int = 0): Sequence<MatchResult> {
        if (startIndex < 0 || startIndex > input.length) throw IndexOutOfBoundsException("Start index out of bounds: " + startIndex + ", input length: " + input.length)
        return sequence { var m = search(input, startIndex, input.length); while (m != null) { yield(m); m = m.next() } }
    }
    fun matchEntire(input: String): MatchResult? { val r = matcher(input, input.length).match(0, true); return if (r == null) null else KxMatch(this, input, input.length, r) }
    fun matchAt(input: String, index: Int): MatchResult? { val r = matcher(input, input.length).match(index, false); return if (r == null) null else KxMatch(this, input, input.length, r) }
    fun matchesAt(input: String, index: Int): Boolean = matcher(input, input.length).match(index, false) != null
    infix fun matches(input: String): Boolean = matcher(input, input.length).match(0, true) != null
    fun containsMatchIn(input: String): Boolean = search(input, 0, input.length) != null
    fun replace(input: String, transform: (MatchResult) -> String): String {
        val out = StringBuilder(); var last = 0; var m = search(input, 0, input.length)
        while (m != null) { out.append(kxSlice(input, last, m.range.first)); out.append(transform(m)); last = m.range.last + 1; m = m.next() }
        out.append(input.substring(last)); return out.toString()
    }
    fun replace(input: String, replacement: String): String = replace(input) { m -> expand(m, replacement) }
    fun replaceFirst(input: String, replacement: String): String {
        val m = search(input, 0, input.length)
        return if (m == null) input else input.substring(0, m.range.first) + expand(m, replacement) + input.substring(m.range.last + 1)
    }
    private fun expand(m: MatchResult, replacement: String): String {
        val out = StringBuilder(); var i = 0; val n = replacement.length
        while (i < n) {
            val c = replacement[i]; i++
            if (c == '\\') { if (i == n) throw IllegalArgumentException("character to be escaped is missing"); out.append(replacement[i]); i++ }
            else if (c == '$') {
                if (i < n && replacement[i] == '{') {
                    val end = replacement.indexOf("}", i)
                    if (end < 0) throw IllegalArgumentException("named capturing group is missing trailing '}'")
                    val name = replacement.substring(i + 1, end)
                    val g = names[name] ?: throw IllegalArgumentException("No group with name {" + name + "}")
                    out.append(m.groupValues[g]); i = end + 1
                } else {
                    if (i == n || replacement[i] < '0' || replacement[i] > '9') throw IllegalArgumentException("Illegal group reference")
                    var g = replacement[i].code - 48; i++
                    if (g >= groups) throw IndexOutOfBoundsException("No group " + g)
                    while (i < n && replacement[i] >= '0' && replacement[i] <= '9' && g * 10 + (replacement[i].code - 48) < groups) { g = g * 10 + (replacement[i].code - 48); i++ }
                    out.append(m.groupValues[g])
                }
            } else out.append(c)
        }
        return out.toString()
    }
    fun split(input: String, limit: Int = 0): List<String> {
        if (limit < 0) throw IllegalArgumentException("Limit must be non-negative, but was " + limit)
        val r = ArrayList<String>(); var last = 0; var m = if (limit == 1) null else search(input, 0, input.length)
        while (m != null) { r.add(kxSlice(input, last, m.range.first)); last = m.range.last + 1; m = if (limit > 0 && r.size == limit - 1) null else m.next() }
        r.add(input.substring(last)); return r
    }
    override fun toString(): String = pattern
    companion object {
        fun fromLiteral(literal: String): Regex = Regex(literal, RegexOption.LITERAL)
        fun escape(literal: String): String = kxLiteral(literal)
        fun escapeReplacement(literal: String): String { val b = StringBuilder(); for (c in literal) { if (c == '\\' || c == '$') b.append('\\'); b.append(c) }; return b.toString() }
    }
}
fun kxOneOption(option: RegexOption): Set<RegexOption> { val s = HashSet<RegexOption>(); s.add(option); return s }
fun kxLiteral(s: String): String = if (s.indexOf("\\E") < 0) "\\Q" + s + "\\E" else "\\Q" + s.replace("\\E", "\\E\\\\E\\Q") + "\\E"
fun String.toRegex(): Regex = Regex(this)
fun String.toRegex(option: RegexOption): Regex = Regex(this, option)
fun String.toRegex(options: Set<RegexOption>): Regex = Regex(this, options)
infix fun String.matches(regex: Regex): Boolean = regex.matches(this)
fun String.kxr_replace(regex: Regex, replacement: String): String = regex.replace(this, replacement)
fun String.kxrp_replace(regex: Regex, transform: (MatchResult) -> String): String = regex.replace(this, transform)
fun String.kxr_replaceFirst(regex: Regex, replacement: String): String = regex.replaceFirst(this, replacement)
fun String.kxr_split(regex: Regex, limit: Int = 0): List<String> = regex.split(this, limit)
fun String.kxr_contains(regex: Regex): Boolean = regex.containsMatchIn(this)
"""
