package zkotlin.dotnet

import zkotlin.CompileError
import zkotlin.jvm.*

/** The user's source document. [sha256] is 64 lowercase hex characters of the file bytes. */
class CilSource(val path: String, val sha256: String)

/**
 * Resolves `!dbg` attachments to Kotlin source lines.
 *
 * Line-tables-only metadata has one file. A location that does not match that file, a dangling metadata id,
 * or a non-positive line fails the compilation instead of producing a PDB that would lie.
 * Instructions with no attachment stay at source line 0 (a hidden sequence point).
 */
internal fun bindClrDebug(module: LModule, ir: String, source: CilSource?) {
    val files = HashMap<Int, String>()
    val subs = HashMap<Int, Int>()
    val locs = HashMap<Int, Pair<Int, Int>>()
    for (raw in ir.lineSequence()) {
        val line = raw.trim()
        if (!line.startsWith("!")) continue
        val file = DI_FILE.matchEntire(line)
        val sub = DI_SUB.matchEntire(line)
        val loc = DI_LOC.matchEntire(line)
        when {
            file != null -> files[file.groupValues[1].toInt()] = debugPath(unescape(file.groupValues[3]), unescape(file.groupValues[2]))
            sub != null -> subs[sub.groupValues[1].toInt()] = sub.groupValues[2].toInt()
            loc != null -> {
                val n = loc.groupValues[1].toInt()
                val src = loc.groupValues[2].toInt()
                val column = loc.groupValues[3].toInt()
                if (src < 1 || src >= 0xFEEFEE || column < 1) fail("invalid debug location !$n")
                locs[n] = src to loc.groupValues[4].toInt()
            }
            line.contains("!DILocation(") || line.contains("!DIFile(") || line.contains("!DISubprogram(") ->
                fail("invalid debug metadata")
        }
    }
    if (files.values.distinct().size > 1) fail("debug metadata names more than one source file")
    for ((id, file) in subs) if (file !in files) fail("debug subprogram !$id has no file")
    for ((id, loc) in locs) if (loc.second !in subs) fail("debug location !$id is not in a subprogram")
    var used = false
    for (f in module.funcs.values) for (b in f.blocks) for (i in b.insts) {
        if (i.dbg == 0) continue
        used = true
        val loc = locs[i.dbg] ?: fail("unknown debug location !${i.dbg}")
        val file = files[subs.getValue(loc.second)] ?: fail("debug location !${i.dbg} has no file")
        if (source == null || file != source.path) fail("debug file $file does not match the source")
        i.srcLine = loc.first
    }
    when {
        source == null && (files.isNotEmpty() || used) -> fail("debug metadata without a source document")
        source != null && files.isEmpty() -> fail("missing debug file")
        source != null && files.values.any { it != source.path } -> fail("debug file does not match ${source.path}")
        source != null && !source.sha256.matches(Regex("[0-9a-f]{64}")) -> fail("invalid source checksum")
    }
}

private fun fail(message: String): Nothing = throw CompileError("dotnet: $message")

private fun unescape(s: String): String {
    val out = StringBuilder()
    var i = 0
    while (i < s.length) {
        if (s[i] == '\\' && i + 1 < s.length) {
            if (s[i + 1] == '\\') { out.append('\\'); i += 2; continue }
            if (s.startsWith("\\22", i)) { out.append('"'); i += 3; continue }
        }
        out.append(s[i]); i++
    }
    return out.toString()
}

private fun debugPath(dir: String, file: String) = when {
    dir == "." -> file
    dir.isEmpty() -> "/$file"
    else -> "$dir/$file"
}

private val DI_FILE = Regex("""^!(\d+) = !DIFile\(filename: "((?:\\.|[^"\\])*)", directory: "((?:\\.|[^"\\])*)"\)$""")
private val DI_SUB = Regex("""^!(\d+) = (?:distinct )?""" + """!DISubprogram\(name: "(?:\\.|[^"\\])*", scope: !\d+, file: !(\d+), line: \d+,.*\)$""")
private val DI_LOC = Regex("""^!(\d+) = !DILocation\(line: (\d+), column: (\d+), scope: !(\d+)\)$""")
