package zkotlin

/** Default file name when the compilation has no path (tests that pass source text only). */
internal const val DEBUG_DEFAULT_FILE = "input.kt"

/** Default directory component of [DIFile] when the compilation has no path. */
internal const val DEBUG_DEFAULT_DIR = "."

/** Path recorded in `!DIFile` and the Portable PDB. A missing directory is the file name alone. */
internal fun debugPath(dir: String, file: String) = when {
    dir == "." -> file
    dir.isEmpty() -> "/$file"
    else -> "$dir/$file"
}

/** DWARF version written in `!llvm.module.flags`. */
internal const val DEBUG_DWARF_VERSION = 4

/** LLVM debug-info metadata version (the `Debug Info Version` module flag). */
internal const val DEBUG_INFO_VERSION = 3

/** Module-flag behavior `Max` for the DWARF version. */
internal const val DEBUG_FLAG_DWARF_BEHAVIOR = 7

/** Module-flag behavior `Warning` for the debug-info version. */
internal const val DEBUG_FLAG_INFO_BEHAVIOR = 2

// Reserved metadata ids, written by [NativeBackend.dbgMetadata].
// Prelude TBAA and `!prof` already occupy 0..97 (see NativePrelude.kt); stay strictly above that range.
internal const val DEBUG_ID_BASE = 100
internal const val DEBUG_ID_FLAG_DWARF = DEBUG_ID_BASE + 0
internal const val DEBUG_ID_FLAG_INFO = DEBUG_ID_BASE + 1
internal const val DEBUG_ID_EMPTY = DEBUG_ID_BASE + 2
internal const val DEBUG_ID_FILE = DEBUG_ID_BASE + 3
internal const val DEBUG_ID_CU = DEBUG_ID_BASE + 4
internal const val DEBUG_ID_SUBTY = DEBUG_ID_BASE + 5
internal const val DEBUG_ID_FIRST_USER = DEBUG_ID_BASE + 6

internal const val DEBUG_ATTACHMENT = ", !dbg !"

/**
 * Line-tables-only debug info for zpit and other IR consumers: each user-facing function gets a
 * `DISubprogram`, and each instruction emitted while [NativeBackend.line] is set is tagged `!dbg`
 * with a `DILocation`. Generated helpers with no source line are left untagged.
 */
internal fun NativeBackend.ensureDbgModule() {
    if (dbgStarted) return
    dbgStarted = true
    dbgNextId = DEBUG_ID_FIRST_USER
}

internal fun NativeBackend.beginFunctionDbg(name: String, fnLine: Int, user: Boolean = true) {
    // Library functions keep their own line numbers. Attributing them to the user's file would make a
    // stack trace point at the wrong source, so they stay unmapped.
    if (!compilationContext.emitDebugInfo || !user || fnLine <= 0) {
        dbgSub = null
        dbgLocs.clear()
        return
    }
    dbgSub = if (fnLine > 0) dbgSubprogram(name, fnLine) else null
    dbgLocs.clear()
}

internal fun NativeBackend.dbgSuffix(): String {
    val sp = dbgSub ?: return ""
    return " !dbg !$sp"
}

internal fun NativeBackend.withDbg(s: String): String {
    val sp = dbgSub ?: return s
    if (line <= 0) return s
    if (DEBUG_ATTACHMENT in s) return s
    return s + DEBUG_ATTACHMENT + dbgLocation(sp, line)
}

private fun NativeBackend.dbgSubprogram(name: String, fnLine: Int): Int {
    ensureDbgModule()
    val id = dbgNextId++
    // A DISubprogram must name a compile unit and a subroutine type; LineTablesOnly does not need parameter types.
    dbgDecls.append("!$id = distinct !DISubprogram(name: \"${llvmEscape(name)}\", scope: !$DEBUG_ID_FILE, file: !$DEBUG_ID_FILE, ")
        .append("line: $fnLine, type: !$DEBUG_ID_SUBTY, scopeLine: $fnLine, flags: DIFlagPrototyped, ")
        .append("spFlags: DISPFlagDefinition, unit: !$DEBUG_ID_CU, retainedNodes: !$DEBUG_ID_EMPTY)\n")
    return id
}

private fun NativeBackend.dbgLocation(scope: Int, srcLine: Int): Int {
    val key = scope to srcLine
    dbgLocs[key]?.let { return it }
    ensureDbgModule()
    val id = dbgNextId++
    dbgDecls.append("!$id = !DILocation(line: $srcLine, column: 1, scope: !$scope)\n")
    dbgLocs[key] = id
    return id
}

internal fun NativeBackend.dbgMetadata(): String {
    if (!dbgStarted) return ""
    val file = llvmEscape(compilationContext.sourceFile)
    val dir = llvmEscape(compilationContext.sourceDir)
    val head = StringBuilder()
    head.append("!llvm.dbg.cu = !{!$DEBUG_ID_CU}\n")
    head.append("!llvm.module.flags = !{!$DEBUG_ID_FLAG_DWARF, !$DEBUG_ID_FLAG_INFO}\n")
    head.append("!$DEBUG_ID_FLAG_DWARF = !{i32 $DEBUG_FLAG_DWARF_BEHAVIOR, !\"Dwarf Version\", i32 $DEBUG_DWARF_VERSION}\n")
    head.append("!$DEBUG_ID_FLAG_INFO = !{i32 $DEBUG_FLAG_INFO_BEHAVIOR, !\"Debug Info Version\", i32 $DEBUG_INFO_VERSION}\n")
    head.append("!$DEBUG_ID_EMPTY = !{}\n")
    head.append("!$DEBUG_ID_FILE = !DIFile(filename: \"$file\", directory: \"$dir\")\n")
    head.append("!$DEBUG_ID_CU = distinct !DICompileUnit(language: DW_LANG_C, file: !$DEBUG_ID_FILE, producer: \"zkotlinc\", ")
        .append("isOptimized: false, runtimeVersion: 0, emissionKind: LineTablesOnly, enums: !$DEBUG_ID_EMPTY)\n")
    head.append("!$DEBUG_ID_SUBTY = !DISubroutineType(types: !$DEBUG_ID_EMPTY)\n")
    return head.append(dbgDecls).toString()
}

private fun llvmEscape(s: String): String {
    val o = StringBuilder()
    for (ch in s) when (ch) {
        '\\' -> o.append("\\\\")
        '"' -> o.append("\\22")
        else -> o.append(ch)
    }
    return o.toString()
}
