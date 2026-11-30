// kxbindgen: one C header -> `external fun` / `const val` bindings.
//
// Compiled by zkotlinc (see compiler/tools/kxbindgen). Clang parses the header
// (`clang -Xclang -ast-dump=json`); this file walks that JSON. ZKotlin programs can read
// files, but not write them, spawn a process, or resolve a path, so those three calls go
// through kxspawn.c, linked only into this tool. `main`'s `args[i]` needs the compiler to
// keep argv (see @rt_argv). There is no JSON library in the subset, so the parser below
// is the whole reader.
//
// Default output is ZKotlin (`CPointer`, no annotations). `--kn` is stock Kotlin/Native:
// `@SymbolName` plus `COpaquePointer`. The ZKotlin text does not change in that mode.
//
// BindingBackend is the contract both targets implement. generate() walks the AST once
// and calls the backend; ZKotlinBackend and KnBackend only override what differs
// (pointer type, function declaration, file imports). Shared work (file header, link
// hint, const val, type walk, skipped-struct wording) lives on the base class. New
// mapping hooks (mapString, emitStruct, emitCallback) are on the base so both targets
// get a feature when the driver starts calling them.

external fun kx_write(blob: CPointer, n: Long): Int
external fun kx_realpath(blob: CPointer): Int
external fun kx_eprint(s: CPointer): Unit
external fun kx_unlink(path: CPointer): Unit
external fun kx_capture(blob: CPointer, nargs: Int): Int
external fun kx_exit(code: Int): Unit

const val JSON_NULL = 0
const val JSON_BOOL = 1
const val JSON_NUM = 2
const val JSON_STR = 3
const val JSON_ARR = 4
const val JSON_OBJ = 5
const val ITEM_FUN = 0
const val ITEM_ENUM = 1
// Must match KX_PATH_CAP in kxspawn.c (PATH_MAX on Linux).
const val PATH_CAP = 4096
const val TYPEDEF_CHAIN_MAX = 16
const val PROBE_PREFIX = "__kx_"
const val TOOL_NAME = "compiler/tools/kxbindgen.kt"
const val INT_MIN_TEXT = "-2147483648"
const val INT_LIMIT_TEXT = "2147483648"
// Whole words, with the spaces, so `is` does not match inside `this`.
const val KEYWORD_LIST = " as break class continue do else false for fun if in interface is null object package return super this throw true try typealias val var when while "

val pendingTemps = ArrayList<String>()

class Json(val kind: Int, val text: String) {
    val keys = ArrayList<String>()
    val kids = ArrayList<Json>()
    fun child(k: String): Json {
        var i = 0
        while (i < keys.size) {
            if (keys[i] == k) return kids[i]
            i++
        }
        return JSON_NONE
    }
}

val JSON_NONE = Json(JSON_NULL, "")

class Item(val kind: Int, val text: String)

class Parser(val src: String) {
    var i: Int = 0
    fun at(): Char = if (i < src.length) src[i] else '\u0000'
    fun skip() {
        while (i < src.length) {
            val c = src[i]
            if (c != ' ' && c != '\t' && c != '\n' && c != '\r') break
            i++
        }
    }
    fun parse(): Json {
        skip()
        return value()
    }
    fun value(): Json {
        skip()
        val c = at()
        if (c == '{') return obj()
        if (c == '[') return arr()
        if (c == '"') return Json(JSON_STR, str())
        if (c == 't') { eat("true"); return Json(JSON_BOOL, "true") }
        if (c == 'f') { eat("false"); return Json(JSON_BOOL, "false") }
        if (c == 'n') { eat("null"); return Json(JSON_NULL, "null") }
        if (c == '-' || (c >= '0' && c <= '9')) return Json(JSON_NUM, num())
        die("bad JSON at " + i)
        return JSON_NONE
    }
    fun obj(): Json {
        val o = Json(JSON_OBJ, "")
        i++
        skip()
        if (at() == '}') { i++; return o }
        while (true) {
            skip()
            if (at() != '"') { die("JSON key expected at " + i); return o }
            val key = str()
            skip()
            if (at() != ':') { die("JSON colon expected at " + i); return o }
            i++
            val v = value()
            o.keys.add(key)
            o.kids.add(v)
            skip()
            if (at() == ',') { i++; continue }
            if (at() == '}') { i++; return o }
            die("JSON ',' or '}' expected at " + i)
            return o
        }
        return o
    }
    fun arr(): Json {
        val a = Json(JSON_ARR, "")
        i++
        skip()
        if (at() == ']') { i++; return a }
        while (true) {
            a.kids.add(value())
            skip()
            if (at() == ',') { i++; continue }
            if (at() == ']') { i++; return a }
            die("JSON ',' or ']' expected at " + i)
            return a
        }
        return a
    }
    fun eat(lit: String) {
        var k = 0
        while (k < lit.length) {
            if (i >= src.length || src[i] != lit[k]) { die("JSON expected " + lit); return }
            i++
            k++
        }
    }
    fun str(): String {
        val sb = StringBuilder()
        i++
        while (i < src.length) {
            val c = src[i]
            if (c == '"') { i++; return sb.toString() }
            if (c == '\\') {
                i++
                if (i >= src.length) { die("JSON string escape"); return "" }
                val e = src[i]
                i++
                if (e == '"' || e == '\\' || e == '/') sb.append(e)
                else if (e == 'b') sb.append('\b')
                else if (e == 'f') sb.append('\u000c')
                else if (e == 'n') sb.append('\n')
                else if (e == 'r') sb.append('\r')
                else if (e == 't') sb.append('\t')
                else if (e == 'u') {
                    var code = 0
                    var h = 0
                    while (h < 4) {
                        if (i >= src.length) { die("JSON unicode escape"); return "" }
                        val d = hex(src[i])
                        if (d < 0) { die("JSON unicode escape"); return "" }
                        code = code * 16 + d
                        i++
                        h++
                    }
                    sb.append(code.toChar())
                } else { die("JSON escape \\" + e); return "" }
            } else {
                sb.append(c)
                i++
            }
        }
        die("unterminated JSON string")
        return ""
    }
    fun num(): String {
        val start = i
        if (at() == '-') i++
        while (i < src.length) {
            val c = src[i]
            val ok = (c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-'
            if (!ok) break
            i++
        }
        return src.substring(start, i)
    }
}

fun hex(c: Char): Int {
    if (c >= '0' && c <= '9') return c - '0'
    if (c >= 'a' && c <= 'f') return c - 'a' + 10
    if (c >= 'A' && c <= 'F') return c - 'A' + 10
    return -1
}

fun cstr(s: String): ByteArray {
    val b = s.encodeToByteArray()
    val r = ByteArray(b.size + 1)
    var i = 0
    while (i < b.size) { r[i] = b[i]; i++ }
    r[b.size] = 0.toByte()
    return r
}

fun eprint(s: String) {
    val b = cstr(s)
    b.usePinned { kx_eprint(it.addressOf(0)) }
}

fun cleanupTemps() {
    var i = 0
    while (i < pendingTemps.size) { val b = cstr(pendingTemps[i]); b.usePinned { kx_unlink(it.addressOf(0)) }; i++ }
    pendingTemps.clear()
}

fun die(msg: String) {
    cleanupTemps()
    eprint("kxbindgen: " + msg + "\n")
    kx_exit(1)
}

fun usage() {
    eprint("kxbindgen: C header -> Kotlin bindings for ZKotlin, or stock Kotlin/Native with --kn\n")
    eprint("Usage: kxbindgen <header.h> -o <out.kt> [--link <arg>]... [--cc clang] [--kn] [-- <extra clang args>]\n")
    kx_exit(1)
}

fun nulJoin(parts: ArrayList<String>): ByteArray {
    var n = 0
    var i = 0
    while (i < parts.size) { n += parts[i].encodeToByteArray().size + 1; i++ }
    val blob = ByteArray(n)
    var at = 0
    i = 0
    while (i < parts.size) {
        val b = parts[i].encodeToByteArray()
        var j = 0
        while (j < b.size) { blob[at] = b[j]; at++; j++ }
        blob[at] = 0.toByte()
        at++
        i++
    }
    return blob
}

fun writeText(path: String, text: String) {
    val pb = path.encodeToByteArray()
    val tb = text.encodeToByteArray()
    val blob = ByteArray(pb.size + 1 + tb.size)
    var i = 0
    while (i < pb.size) { blob[i] = pb[i]; i++ }
    blob[pb.size] = 0.toByte()
    i = 0
    while (i < tb.size) { blob[pb.size + 1 + i] = tb[i]; i++ }
    val rc = blob.usePinned { kx_write(it.addressOf(0), tb.size.toLong()) }
    if (rc != 0) die("cannot write " + path)
}

fun cstrLen(b: ByteArray, at: Int, cap: Int): Int {
    var i = 0
    while (i < cap && b[at + i] != 0.toByte()) i++
    return i
}

fun realpathOf(path: String): String {
    val pb = path.encodeToByteArray()
    val blob = ByteArray(pb.size + 1 + PATH_CAP)
    var i = 0
    while (i < pb.size) { blob[i] = pb[i]; i++ }
    blob[pb.size] = 0.toByte()
    val rc = blob.usePinned { kx_realpath(it.addressOf(0)) }
    if (rc != 0) return ""
    val n = cstrLen(blob, pb.size + 1, PATH_CAP)
    return blob.decodeToString(pb.size + 1, pb.size + 1 + n)
}

fun readFile(path: String): String {
    val f = fopen(path, "rb")
    if (f == null) die("cannot read " + path)
    fseek(f, 0L, SEEK_END)
    val n = ftell(f)
    fseek(f, 0L, SEEK_SET)
    val maxRead = 256L * 1024L * 1024L
    if (n < 0L || n > maxRead) { fclose(f); die("cannot read " + path); return "" }
    val sz = n.toInt()
    val buf = ByteArray(sz + 1)
    val got = buf.usePinned { fread(it.addressOf(0), 1L, n, f) }
    fclose(f)
    if (got != n) die("short read " + path)
    return buf.decodeToString(0, sz)
}

fun capture(args: ArrayList<String>, stdoutPath: String, stderrPath: String): Int {
    val parts = ArrayList<String>()
    var i = 0
    while (i < args.size) { parts.add(args[i]); i++ }
    parts.add(stdoutPath)
    parts.add(stderrPath)
    val blob = nulJoin(parts)
    return blob.usePinned { kx_capture(it.addressOf(0), args.size) }
}

fun runClang(args: ArrayList<String>, outPath: String, errPath: String): String {
    val rc = capture(args, outPath, errPath)
    if (rc != 0) {
        val err = readFile(errPath)
        if (err != "") eprint(err)
        if (err != "" && !err.endsWith("\n")) eprint("\n")
        die("clang exited with status " + rc)
        return ""
    }
    return readFile(outPath)
}

fun isKeyword(n: String): Boolean = KEYWORD_LIST.contains(" " + n + " ")
fun ident(n: String): String = if (isKeyword(n)) "`" + n + "`" else n

fun stripZeros(s: String): String {
    var i = 0
    while (i + 1 < s.length && s[i] == '0') i++
    if (i == 0) return s
    return s.substring(i)
}

fun normDec(s: String): String {
    if (s.startsWith("-")) {
        val a = stripZeros(s.substring(1))
        if (a == "0") return "0"
        return "-" + a
    }
    return stripZeros(s)
}

fun decAbs(s: String): String = if (s.startsWith("-")) stripZeros(s.substring(1)) else stripZeros(s)

fun cmpAbs(a: String, b: String): Int {
    val aa = decAbs(a)
    val bb = decAbs(b)
    if (aa.length != bb.length) return if (aa.length < bb.length) -1 else 1
    var i = 0
    while (i < aa.length) {
        if (aa[i] != bb[i]) return if (aa[i] < bb[i]) -1 else 1
        i++
    }
    return 0
}

fun decCmp(a: String, b: String): Int {
    val an = a.startsWith("-")
    val bn = b.startsWith("-")
    if (an != bn) return if (an) -1 else 1
    val c = cmpAbs(a, b)
    return if (an) -c else c
}

fun reverseText(s: String): String {
    val sb = StringBuilder()
    var i = s.length - 1
    while (i >= 0) { sb.append(s[i]); i-- }
    return sb.toString()
}

fun addMag(a: String, b: String): String {
    var i = a.length - 1
    var j = b.length - 1
    var carry = 0
    val sb = StringBuilder()
    while (i >= 0 || j >= 0 || carry != 0) {
        var d = carry
        if (i >= 0) { d += a[i] - '0'; i-- }
        if (j >= 0) { d += b[j] - '0'; j-- }
        sb.append('0' + (d % 10))
        carry = d / 10
    }
    return stripZeros(reverseText(sb.toString()))
}

fun subMag(a: String, b: String): String {
    var i = a.length - 1
    var j = b.length - 1
    var borrow = 0
    val sb = StringBuilder()
    while (i >= 0) {
        var d = (a[i] - '0') - borrow
        if (j >= 0) { d -= b[j] - '0'; j-- }
        if (d < 0) { d += 10; borrow = 1 } else borrow = 0
        sb.append('0' + d)
        i--
    }
    return stripZeros(reverseText(sb.toString()))
}

fun decNeg(s0: String): String {
    val s = normDec(s0)
    if (s == "0") return "0"
    if (s.startsWith("-")) return s.substring(1)
    return "-" + s
}

fun decInc(s0: String): String {
    val s = normDec(s0)
    if (s.startsWith("-")) {
        val less = subMag(s.substring(1), "1")
        if (less == "0") return "0"
        return "-" + less
    }
    return addMag(s, "1")
}

fun fitsInt(s: String): Boolean {
    val n = normDec(s)
    if (decCmp(n, INT_MIN_TEXT) < 0) return false
    if (decCmp(n, INT_LIMIT_TEXT) >= 0) return false
    return true
}

fun isIdentStart(c: Char): Boolean = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_'
fun isIdentChar(c: Char): Boolean = isIdentStart(c) || (c >= '0' && c <= '9')

fun cleanType(raw: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (isIdentStart(c)) {
            val start = i
            while (i < raw.length && isIdentChar(raw[i])) i++
            val w = raw.substring(start, i)
            if (w != "const" && w != "volatile" && w != "restrict" && w != "__restrict") {
                if (sb.length > 0 && !sb.toString().endsWith("*")) sb.append(' ')
                sb.append(w)
            }
        } else if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
            i++
        } else {
            sb.append(c)
            i++
        }
    }
    return sb.toString()
}

fun scalar(t: String): String? {
    if (t == "int" || t == "signed int" || t == "int32_t") return "Int"
    if (t == "long long" || t == "int64_t" || t == "long") return "Long"
    if (t == "unsigned int" || t == "uint32_t") return "UInt"
    if (t == "unsigned long long" || t == "uint64_t" || t == "unsigned long") return "ULong"
    if (t == "size_t") return "ULong"
    if (t == "ssize_t" || t == "intptr_t") return "Long"
    if (t == "uintptr_t") return "ULong"
    if (t == "signed char" || t == "int8_t" || t == "char") return "Byte"
    if (t == "_Bool" || t == "bool") return "Boolean"
    if (t == "float") return "Float"
    if (t == "double") return "Double"
    if (t == "void") return "Unit"
    return null
}

fun isIntMacro(s: String): Boolean {
    var t = s
    if (t.startsWith("(") && t.endsWith(")") && t.length >= 2) t = t.substring(1, t.length - 1)
    if (t.startsWith("-")) t = t.substring(1)
    if (t.length == 0) return false
    var i = 0
    if (t.startsWith("0x") || t.startsWith("0X")) {
        i = 2
        if (i >= t.length) return false
        var any = false
        while (i < t.length && hex(t[i]) >= 0) { any = true; i++ }
        if (!any) return false
    } else {
        if (t[0] < '0' || t[0] > '9') return false
        while (i < t.length && t[i] >= '0' && t[i] <= '9') i++
    }
    while (i < t.length && (t[i] == 'u' || t[i] == 'U' || t[i] == 'l' || t[i] == 'L')) i++
    return i == t.length
}

fun macroName(line: String): String? {
    var i = 0
    while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
    if (i >= line.length || line[i] != '#') return null
    i++
    while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
    val define = "define"
    if (i + define.length > line.length) return null
    var k = 0
    while (k < define.length) {
        if (line[i + k] != define[k]) return null
        k++
    }
    i += define.length
    if (i < line.length && isIdentChar(line[i])) return null
    if (i >= line.length || (line[i] != ' ' && line[i] != '\t')) return null
    while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
    if (i >= line.length || !isIdentStart(line[i])) return null
    val start = i
    i++
    while (i < line.length && isIdentChar(line[i])) i++
    if (i < line.length && line[i] == '(') return null
    val name = line.substring(start, i)
    while (i < line.length && (line[i] == ' ' || line[i] == '\t')) i++
    if (i >= line.length) return null
    var end = line.length
    while (end > i && (line[end - 1] == ' ' || line[end - 1] == '\t' || line[end - 1] == '\r')) end--
    val rest = line.substring(i, end)
    if (!isIntMacro(rest)) return null
    return name
}

fun fieldText(n: Json, k: String): String? {
    val c = n.child(k)
    if (c.kind == JSON_STR || c.kind == JSON_NUM) return c.text
    return null
}

fun kindOf(n: Json): String {
    val t = fieldText(n, "kind")
    if (t == null) return ""
    return t
}

fun flag(n: Json, k: String): Boolean {
    val c = n.child(k)
    return c.kind == JSON_BOOL && c.text == "true"
}

fun findValue(n: Json): String? {
    if (n.kind != JSON_OBJ) return null
    val k = kindOf(n)
    val v = fieldText(n, "value")
    if (v != null && (k == "IntegerLiteral" || k == "ConstantExpr")) return normDec(v)
    if (k == "UnaryOperator" && fieldText(n, "opcode") == "-") {
        val inner = n.child("inner")
        if (inner.kind == JSON_ARR) {
            var i = 0
            while (i < inner.kids.size) {
                val got = findValue(inner.kids[i])
                if (got != null) return decNeg(got)
                i++
            }
        }
        return null
    }
    val inner = n.child("inner")
    if (inner.kind == JSON_ARR) {
        var i = 0
        while (i < inner.kids.size) {
            val got = findValue(inner.kids[i])
            if (got != null) return got
            i++
        }
    }
    return null
}


// File header, type mapping and declaration text for one target (ZKotlin or --kn).
// Abstract class rather than an interface: the zkotlinc subset supports both, and a
// class holds the shared preamble / const / link / skip implementations once.
abstract class BindingBackend {
    abstract fun pointerType(): String
    abstract fun funDecl(cName: String, params: String, ret: String): String
    abstract fun imports(): String

    fun mapType(t: String): String? {
        if (t == "") return null
        if (t.endsWith("*") && !t.contains("(")) return pointerType()
        return scalar(t)
    }

    // Hooks for later features (C strings, structs, callbacks). The driver does not
    // call them yet, so existing fixture text stays unchanged.
    fun mapString(t: String): String? = null
    fun emitStruct(name: String): String? = null
    fun emitCallback(name: String): String? = null

    fun linkHint(links: ArrayList<String>): String {
        val sb = StringBuilder()
        sb.append("// kx-link:")
        if (links.size > 0) {
            sb.append(" ")
            var k = 0
            while (k < links.size) {
                if (k > 0) sb.append(" ")
                sb.append(links[k])
                k++
            }
        }
        sb.append("\n")
        return sb.toString()
    }

    fun fileHeader(toolName: String, headerBase: String, links: ArrayList<String>): String {
        val sb = StringBuilder()
        sb.append("// Generated by ")
        sb.append(toolName)
        sb.append(" from ")
        sb.append(headerBase)
        sb.append(". Do not edit.\n")
        sb.append(linkHint(links))
        sb.append(imports())
        return sb.toString()
    }

    fun constDecl(name: String, v: String): String {
        val n = normDec(v)
        val id = ident(name)
        if (fitsInt(n)) return "const val " + id + ": Int = " + n
        return "const val " + id + ": Long = " + n + "L"
    }

    // Wording is fixed, including "CPointer", so --kn output stays byte-identical.
    fun skippedStruct(name: String): String {
        return "struct " + name + ": structs are opaque (pass as CPointer)"
    }
}

class ZKotlinBackend : BindingBackend() {
    override fun pointerType(): String = "CPointer"
    override fun funDecl(cName: String, params: String, ret: String): String {
        return "external fun " + ident(cName) + "(" + params + "): " + ret
    }
    override fun imports(): String = ""
}

class KnBackend : BindingBackend() {
    override fun pointerType(): String = "COpaquePointer"
    override fun funDecl(cName: String, params: String, ret: String): String {
        return "@SymbolName(\"" + cName + "\")\nexternal fun " + ident(cName) + "(" + params + "): " + ret
    }
    override fun imports(): String {
        return "@file:Suppress(\"OPT_IN_USAGE_ERROR\")\n" +
            "@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)\n" +
            "import kotlin.native.SymbolName\n" +
            "import kotlinx.cinterop.COpaquePointer\n" +
            "import kotlinx.cinterop.ExperimentalForeignApi\n"
    }
}

class Gen(val backend: BindingBackend) {
    val typedefs = HashMap<String, String>()
    val values = HashMap<String, String>()
    val realCache = HashMap<String, String>()
    fun realCached(path: String): String {
        if (realCache.containsKey(path)) return realCache.get(path)
        val r = realpathOf(path)
        if (r == "") die("realpath failed: " + path)
        realCache.put(path, r)
        return r
    }
    fun mapOne(t: String): String? = backend.mapType(t)
    fun ktTypeAt(qual: String?, desugared: String?, depth: Int): String? {
        if (depth > TYPEDEF_CHAIN_MAX) return null
        val a = if (qual != null) cleanType(qual) else ""
        val b = if (desugared != null) cleanType(desugared) else ""
        val ma = mapOne(a)
        if (ma != null) return ma
        val mb = mapOne(b)
        if (mb != null) return mb
        if (a != "" && typedefs.containsKey(a)) return ktTypeAt(typedefs.get(a), null, depth + 1)
        if (b != "" && typedefs.containsKey(b)) return ktTypeAt(typedefs.get(b), null, depth + 1)
        return null
    }
    fun ktType(qual: String?, desugared: String?): String? = ktTypeAt(qual, desugared, 0)
    fun constLine(name: String, v: String): String = backend.constDecl(name, v)
    fun collectTypedefs(root: Json) {
        val inner = root.child("inner")
        if (inner.kind != JSON_ARR) return
        var i = 0
        while (i < inner.kids.size) {
            val d = inner.kids[i]
            if (kindOf(d) == "TypedefDecl") {
                val name = fieldText(d, "name")
                val ty = d.child("type")
                if (name != null && ty.kind == JSON_OBJ) {
                    val des = fieldText(ty, "desugaredQualType")
                    val q = fieldText(ty, "qualType")
                    val u = if (des != null) des else q
                    if (u != null) typedefs.put(name, u)
                }
            }
            i++
        }
    }
    fun locFile(loc: Json): String? {
        val f = fieldText(loc, "file")
        if (f != null) return f
        val sp = loc.child("spellingLoc")
        if (sp.kind != JSON_OBJ) return null
        return fieldText(sp, "file")
    }
}

fun baseName(path: String): String {
    val s = path.lastIndexOf("/")
    if (s < 0) return path
    return path.substring(s + 1)
}

fun envString(name: String): String {
    val p = getenv(name)
    if (p == null) return ""
    return p.toKString()
}

fun generate(header: String, outPath: String, links: ArrayList<String>, cc: String, extra: ArrayList<String>, kn: Boolean) {
    val hpath = realpathOf(header)
    if (hpath == "") die("not found: " + header)
    val astPath = outPath + ".ast.json"
    val astErr = outPath + ".ast.err"
    val probeC = outPath + ".probe.c"
    val probeOut = outPath + ".probe.json"
    val probeErr = outPath + ".probe.err"
    pendingTemps.add(astPath)
    pendingTemps.add(astErr)
    pendingTemps.add(probeC)
    pendingTemps.add(probeOut)
    pendingTemps.add(probeErr)
    val args = ArrayList<String>()
    args.add(cc)
    args.add("-x")
    args.add("c")
    args.add("-Xclang")
    args.add("-ast-dump=json")
    args.add("-fsyntax-only")
    var i = 0
    while (i < extra.size) { args.add(extra[i]); i++ }
    args.add(hpath)
    val astText = runClang(args, astPath, astErr)
    val root = Parser(astText).parse()
    val backend: BindingBackend = if (kn) KnBackend() else ZKotlinBackend()
    val g = Gen(backend)
    g.realCache.put(hpath, hpath)
    g.collectTypedefs(root)
    val items = ArrayList<Item>()
    val skipped = ArrayList<String>()
    val macros = ArrayList<String>()
    var cur = ""
    val inner = root.child("inner")
    if (inner.kind == JSON_ARR) {
        var d = 0
        while (d < inner.kids.size) {
            val decl = inner.kids[d]
            val loc = decl.child("loc")
            val f = g.locFile(loc)
            if (f != null) cur = f
            val other = cur != "" && g.realCached(cur) != hpath
            val fromInclude = loc.child("includedFrom").kind == JSON_OBJ
            if (fromInclude || other || flag(decl, "isImplicit")) { d++; continue }
            val kind = kindOf(decl)
            val name = fieldText(decl, "name")
            if (kind == "FunctionDecl") {
                val tyNode = decl.child("type")
                val ty = fieldText(tyNode, "qualType")
                val shown = if (name == null) "<anon>" else name
                if (ty == null) skipped.add(shown + ": unsupported type")
                else if (ty.contains("...")) skipped.add(shown + ": variadic")
                else {
                    val paren = ty.indexOf("(")
                    val retQ = if (paren < 0) ty.trim() else ty.substring(0, paren).trim()
                    val ret = g.ktType(retQ, null)
                    val ps = decl.child("inner")
                    var bad = ""
                    val argSb = StringBuilder()
                    var argc = 0
                    var first = true
                    if (ps.kind == JSON_ARR) {
                        var p = 0
                        while (p < ps.kids.size && bad == "") {
                            val parm = ps.kids[p]
                            if (kindOf(parm) == "ParmVarDecl") {
                                val pq = fieldText(parm.child("type"), "qualType")
                                val pd = fieldText(parm.child("type"), "desugaredQualType")
                                val pt = if (pq == null) null else g.ktType(pq, pd)
                                val raw = fieldText(parm, "name")
                                val pname = if (raw == null || raw == "") "p" + argc else raw
                                val label = if (raw == null || raw == "") "" + argc else raw
                                if (pt == null || pt == "Unit") {
                                    val shownTy = if (pq == null) "?" else pq
                                    bad = "parameter " + label + ": " + shownTy
                                } else {
                                    if (!first) argSb.append(", ")
                                    first = false
                                    argSb.append(ident(pname))
                                    argSb.append(": ")
                                    argSb.append(pt)
                                }
                                argc++
                            }
                            p++
                        }
                    }
                    if (bad == "" && ret == null) bad = "return type " + retQ
                    if (bad != "") skipped.add(shown + ": unsupported " + bad)
                    else {
                        val text = g.backend.funDecl(shown, argSb.toString(), ret!!)
                        items.add(Item(ITEM_FUN, text))
                    }
                }
            } else if (kind == "EnumDecl") {
                var nxt = "0"
                val body = decl.child("inner")
                if (body.kind == JSON_ARR) {
                    var e = 0
                    while (e < body.kids.size) {
                        val ec = body.kids[e]
                        if (kindOf(ec) == "EnumConstantDecl") {
                            val ev = findValue(ec)
                            if (ev != null) nxt = normDec(ev)
                            val en = fieldText(ec, "name")
                            if (en != null) {
                                g.values.put(en, nxt)
                                items.add(Item(ITEM_ENUM, en))
                            }
                            nxt = decInc(nxt)
                        }
                        e++
                    }
                }
            } else if (kind == "RecordDecl" && flag(decl, "completeDefinition")) {
                val sn = if (name == null || name == "") "<anon>" else name
                skipped.add(g.backend.skippedStruct(sn))
            }
            d++
        }
    }
    val src = readFile(hpath)
    val lines = src.split("\n")
    var li = 0
    while (li < lines.size) {
        val mn = macroName(lines[li])
        if (mn != null) macros.add(mn)
        li++
    }
    if (macros.size > 0) {
        val sb = StringBuilder()
        var m = 0
        while (m < macros.size) {
            val n = macros[m]
            sb.append("long long ")
            sb.append(PROBE_PREFIX)
            sb.append(n)
            sb.append(" = (long long)(")
            sb.append(n)
            sb.append(");\n")
            m++
        }
        writeText(probeC, sb.toString())
        val pargs = ArrayList<String>()
        pargs.add(cc)
        pargs.add("-x")
        pargs.add("c")
        pargs.add("-include")
        pargs.add(hpath)
        var x = 0
        while (x < extra.size) { pargs.add(extra[x]); x++ }
        pargs.add("-Xclang")
        pargs.add("-ast-dump=json")
        pargs.add("-fsyntax-only")
        pargs.add(probeC)
        val probeText = runClang(pargs, probeOut, probeErr)
        val probeRoot = Parser(probeText).parse()
        val pin = probeRoot.child("inner")
        if (pin.kind == JSON_ARR) {
            var p = 0
            while (p < pin.kids.size) {
                val vd = pin.kids[p]
                if (kindOf(vd) == "VarDecl") {
                    val vn = fieldText(vd, "name")
                    if (vn != null && vn.startsWith(PROBE_PREFIX)) {
                        val fv = findValue(vd)
                        if (fv != null) g.values.put(vn.substring(PROBE_PREFIX.length), normDec(fv))
                    }
                }
                p++
            }
        }
    }
    val out = StringBuilder()
    out.append(g.backend.fileHeader(TOOL_NAME, baseName(hpath), links))
    var s = 0
    while (s < skipped.size) {
        out.append("// skipped: ")
        out.append(skipped[s])
        out.append("\n")
        s++
    }
    var nf = 0
    var nc = 0
    var it = 0
    while (it < items.size) {
        val item = items[it]
        if (item.kind == ITEM_ENUM) {
            if (g.values.containsKey(item.text)) {
                out.append(g.constLine(item.text, g.values.get(item.text)))
                out.append("\n")
                nc++
            }
        } else {
            out.append(item.text)
            out.append("\n")
            nf++
        }
        it++
    }
    var mi = 0
    while (mi < macros.size) {
        val n = macros[mi]
        if (g.values.containsKey(n)) {
            out.append(g.constLine(n, g.values.get(n)))
            out.append("\n")
            nc++
        }
        mi++
    }
    writeText(outPath, out.toString())
    cleanupTemps()
    println(outPath + ": " + nf + " functions, " + nc + " constants, " + skipped.size + " skipped")
}

fun main(args: Array<String>) {
    var header = ""
    var out = ""
    var cc = ""
    var kn = false
    var dash = false
    val links = ArrayList<String>()
    val extra = ArrayList<String>()
    var i = 0
    while (i < args.size) {
        val a = args[i]
        if (dash) extra.add(a)
        else if (a == "--") dash = true
        else if (a == "-o" || a == "--link" || a == "--cc") {
            if (i + 1 >= args.size) die("option " + a + " needs a value")
            i++
            val v = args[i]
            if (a == "-o") out = v
            else if (a == "--link") links.add(v)
            else cc = v
        } else if (a == "--kn") kn = true
        else if (a == "-h" || a == "--help") usage()
        else if (a.startsWith("-")) die("unknown option: " + a)
        else header = a
        i++
    }
    if (cc == "") cc = envString("CC")
    if (cc == "") cc = "clang"
    if (header == "" || out == "") usage()
    generate(header, out, links, cc, extra, kn)
}
