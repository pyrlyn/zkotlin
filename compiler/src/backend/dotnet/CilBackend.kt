package zkotlin.dotnet

import zkotlin.ClrObj
import zkotlin.CompileError
import zkotlin.jvm.*

/**
 * Scalar CLR lane: the shared LLVM program IR, without the native C runtime or collector.
 * Only reachable supported methods are lowered. Every LLVM SSA value and nonescaping scalar
 * alloca has a CLI local; heap pointers are distinct checked logical handles. The evaluation
 * stack is empty at instruction/block boundaries.
 * The textual protocol is an internal CIL instruction stream, not C# source.
 */
class CilBackend(private val ir: String, private val exports: Set<String>? = null, private val source: CilSource? = null) {
    private val module = try { IrParser(ir, distinguishZero = true, strictMemory = true).parse() } catch (e: CompileError) {
        throw CompileError("dotnet: ${e.message}")
    }
    private val methods = linkedMapOf<String, Int>()
    // Nonescaping scalars use direct static fields. Address-taken/aggregate
    // globals instead use one logical allocation, rooted by a ptr field.
    private class Field(val g: LGlobal, val logical: Boolean)
    private val fields = linkedMapOf<String, Field>()
    private val fieldIds = HashMap<String, Int>()
    private val logicalGlobals = linkedSetOf<String>()
    private var usesMemory = false
    // Method id of @reld.Any when a list or map releases class elements. The type initializer installs it before init.
    private var objectReleaser: Int? = null
    // Suspend functions lowered to heap frames. Their handles cross the Long ABI through ptrtoint.
    private var coroInits: Set<String> = emptySet()
    private val coroCalls = setOf("k.coro.resume", "k.coro.done", "k.coro.destroy")
    private val lowered = ArrayList<String>()
    private fun fail(message: String): Nothing = throw CompileError("dotnet: $message")
    private fun ty(t: LType): String = when (t) {
        is IntT -> when (t.bits) { 1, 8, 16, 32 -> "i4"; 64 -> "i8"; else -> fail("unsupported integer width ${t.bits}") }
        FloatT -> "r4"
        DoubleT -> "r8"
        PtrT -> "ptr"
        VoidT -> "void"
        else -> fail("unsupported scalar type $t")
    }
    // Names accepted by the terminal rt_throw projection. Caught exceptions use
    // the record ABI and rt_exc_throw, which maps the same names.
    private val clrPanicLiterals = setOf(
        "ArithmeticException: / by zero", "NullPointerException", ClrObj.PANIC_DISPATCH, ClrObj.PANIC_RELEASE,
        "bad coroutine"
    )
    /** Defined functions the class ABI may call. Runtime declares stay on their own lowerers. */
    private fun isProgramFun(name: String) = name.startsWith("k.") || name.startsWith("ctor.") || name.startsWith("m.") ||
        name.startsWith("init.") || name.startsWith("rel.") || name.startsWith("reld.") || name.startsWith("br.")
    private val knownExceptions = setOf(
        "java.lang.Throwable", "kotlin.Throwable", "java.lang.Exception", "java.lang.RuntimeException", "java.lang.Error",
        "java.lang.AssertionError", "java.lang.IllegalStateException", "java.lang.IllegalArgumentException",
        "java.lang.UnsupportedOperationException", "java.lang.ArithmeticException", "java.lang.IndexOutOfBoundsException",
        "java.lang.ArrayIndexOutOfBoundsException", "kotlin.ArrayIndexOutOfBoundsException",
        "java.lang.NullPointerException", "java.lang.ClassCastException", "java.lang.NumberFormatException",
        "java.lang.ConcurrentModificationException", "java.util.NoSuchElementException",
        "java.lang.UninitializedPropertyAccessException", "kotlin.UninitializedPropertyAccessException", "kotlin.NotImplementedError"
    )
    private fun bits(t: LType): Int = (t as? IntT)?.bits ?: fail("expected integer, got $t")
    private fun same(a: LType, b: LType) = a.toString() == b.toString()
    private fun fn(name: String): LFunc = module.funcs[name]?.takeUnless { it.isDecl }
        ?: fail("no definition for @$name")
    private fun id(name: String): Int = methods.getOrPut(name) { methods.size + 1 }
    private fun classRelease(name: String) = name.startsWith("rel.") || name.startsWith("reld.")
    private fun needsObjectReleaser(): Boolean = module.funcs.values.any { f ->
        f.blocks.any { b -> b.insts.any { i ->
            val name = (i.callee as? GlobalRef)?.name
            val callback = i.ops.lastOrNull()?.v as? GlobalRef
            (name == "rt_list_new" || name == "rt_map_with_vrel") && callback != null && classRelease(callback.name)
        } }
    }

    private fun scalarFieldType(t: LType): Boolean =
        t === FloatT || t === DoubleT || t is IntT && t.bits in listOf(1, 8, 16, 32, 64)

    private fun globalId(name: String, logical: Boolean): Int {
        val g = module.globals[name] ?: fail("unknown global @$name")
        if (g.init == null) fail("unsupported global @$name")
        if (!logical && !scalarFieldType(g.ty)) fail("unsupported direct global type @$name")
        val old = fields[name]
        if (old != null && old.logical != logical) fail("inconsistent global representation @$name")
        return fieldIds.getOrPut(name) { fields.size.also { fields[name] = Field(g, logical) } }
    }

    private fun literalBytes(g: LGlobal): ByteArray? {
        val s = g.ty as? StructT ?: return null
        val a = (g.init as? CAgg)?.elems ?: return null
        val b = (a.getOrNull(1)?.v as? CBytes)?.bytes ?: return null
        val arr = s.fields.getOrNull(1) as? ArrayT ?: return null
        if (!g.name.matches(Regex("\\.s[0-9]+")) || (a.getOrNull(0)?.v as? CInt)?.v != 4611686018427387904L ||
            s.fields.size != 2 || a.size != 2 || !same(s.fields[0], IntT(64)) ||
            !same(arr.elem, IntT(8)) || arr.n != b.size.toLong() || b.isEmpty() || b.last() != 0.toByte()) return null
        return b
    }

    // Exact direct literal projection can avoid a runtime sidecar. C-string
    // semantics stop at the first NUL. Invalid source bytes take the raw
    // managed runtime print path rather than CLR text replacement.
    private fun literalText(v: TV): String? {
        val e = v.v as? CExpr ?: return null
        val name = (e.args.firstOrNull()?.v as? GlobalRef)?.name ?: return null
        if (e.op != "getelementptr" || e.args.size != 3 || e.args[0].t !== PtrT ||
            (e.args[1].v as? CInt)?.v != 0L || (e.args[2].v as? CInt)?.v != 1L) return null
        val g = module.globals[name] ?: return null
        if (!same(g.ty, e.srcElem ?: VoidT)) return null
        val bytes = literalBytes(g) ?: return null
        val end = bytes.indexOf(0.toByte())
        return try { bytes.copyOf(end).decodeToString(throwOnInvalidSequence = true) } catch (_: Exception) { null }
    }

    // Classify based on reachable program instructions and transitive static
    // initializers before assigning any field. A global cannot have both a
    // direct scalar field and an independently mutable logical address.
    private fun classifyGlobals() {
        val seen = HashSet<String>()
        val todo = arrayListOf("k.init.globals", "k.main")
        if (module.funcs["k.uncaught"]?.isDecl == false) todo.add("k.uncaught")
        fun visit(v: LValue) {
            when (v) {
                is GlobalRef -> if (module.globals.containsKey(v.name)) logicalGlobals.add(v.name)
                is CAgg -> v.elems.forEach { visit(it.v) }
                is CExpr -> v.args.forEach { visit(it.v) }
                else -> Unit
            }
        }
        var n = 0
        while (n < todo.size) {
            val name = todo[n++]
            if (!seen.add(name)) continue
            val f = module.funcs[name] ?: continue
            for (b in f.blocks) for (i in b.insts) {
                val callee = (i.callee as? GlobalRef)?.name
                if (callee != null && isProgramFun(callee) && module.funcs[callee]?.isDecl == false) todo.add(callee)
                for ((k, v) in i.ops.withIndex()) {
                    // Static text printing and the known panic literal do not
                    // require a logical address; other uses visit their globals.
                    if (callee == "rt_panic" && literalText(v) in clrPanicLiterals ||
                        callee == "rt_print_str" && literalText(v) != null ||
                        callee == "rt_throw" && k == 0 && literalText(v) in knownExceptions) continue
                    val address = i.op == "load" && k == 0 || i.op == "store" && k == 1
                    val global = (v.v as? GlobalRef)?.name?.let { module.globals[it] }
                    val accessType = if (i.op == "load") i.ty else i.ops.firstOrNull()?.t
                    if (address && global != null && accessType != null &&
                        scalarFieldType(global.ty) && same(global.ty, accessType)) continue
                    visit(v.v)
                }
                for ((v, _) in i.incoming) visit(v)
            }
        }
        // Pointer relocation dependencies can be cyclic. Walk a growing set
        // once and allocate every identity before initializing any content.
        var k = 0
        while (k < logicalGlobals.size) {
            val name = logicalGlobals.elementAt(k++)
            module.globals[name]?.init?.let { visit(it) }
        }
        for (name in logicalGlobals) globalId(name, logical = true)
        if (logicalGlobals.isNotEmpty()) usesMemory = true
    }

    private fun memoryType(t: LType, error: (String) -> Nothing): String = when (t.r()) {
        is IntT -> when ((t.r() as IntT).bits) {
            1, 8 -> "i8"; 16 -> "i16"; 32 -> "i32"; 64 -> "i64"
            else -> error("unsupported memory integer width $t")
        }
        PtrT -> "ptr"
        FloatT -> "r4"
        DoubleT -> "r8"
        else -> error("unsupported memory value type $t")
    }

    private fun layoutSize(t: LType, error: (String) -> Nothing): Long {
        val cap = Int.MAX_VALUE.toLong()
        fun add(a: Long, b: Long): Long {
            if (a < 0 || b < 0 || a > cap - b) error("logical layout exceeds byte-array limit")
            return a + b
        }
        fun mul(a: Long, b: Long): Long {
            if (a < 0 || b < 0 || b != 0L && a > cap / b) error("logical layout exceeds byte-array limit")
            return a * b
        }
        fun align(a: Long, n: Int) = add(a, (n - (a % n)) % n)
        return when (val r = t.r()) {
            is IntT -> when (r.bits) { 1, 8, 16, 32, 64 -> sizeOf(r); else -> error("unsupported layout type $r") }
            PtrT, FloatT, DoubleT -> sizeOf(r)
            is ArrayT -> mul(r.n, layoutSize(r.elem, error))
            is StructT -> {
                var offset = 0L
                for (f in r.fields) {
                    val size = layoutSize(f, error)
                    if (!r.packed) offset = align(offset, alignOf(f))
                    offset = add(offset, size)
                }
                if (r.packed) offset else align(offset, alignOf(r))
            }
            else -> error("unsupported logical layout type $r")
        }
    }

    private fun constantOffset(element: LType, indices: List<TV>, error: (String) -> Nothing): Long {
        var t = element
        var offset = 0L
        fun add(a: Long, b: Long): Long {
            if (b > 0 && a > Long.MAX_VALUE - b || b < 0 && a < Long.MIN_VALUE - b)
                error("logical constant GEP overflow")
            return a + b
        }
        fun multiply(a: Long, b: Long): Long {
            if (b < 0 || b != 0L && (a > Long.MAX_VALUE / b || a < Long.MIN_VALUE / b))
                error("logical constant GEP overflow")
            return a * b
        }
        for ((n, index) in indices.withIndex()) {
            val x = (index.v as? CInt)?.v ?: error("nonconstant global GEP")
            val w = (index.t as? IntT)?.bits ?: error("noninteger global GEP index")
            if (w !in listOf(1, 8, 16, 32, 64)) error("unsupported global GEP index width $w")
            val idx = if (w == 64) x else (x shl (64 - w)) shr (64 - w)
            if (n > 0 && t.r() is StructT) {
                val struct = t.r() as StructT
                layoutSize(struct, error)
                if (idx < 0 || idx >= struct.fields.size) error("invalid struct field $idx")
                offset = add(offset, fieldOffset(struct, idx.toInt()))
                t = struct.fields[idx.toInt()]
            } else {
                if (n > 0) {
                    val arr = t.r() as? ArrayT ?: error("unsupported global GEP indexing into $t")
                    t = arr.elem
                }
                offset = add(offset, multiply(idx, layoutSize(t, error)))
            }
        }
        return offset
    }

    private fun StringBuilder.emitPointerConstant(v: LValue, error: (String) -> Nothing) {
        when (v) {
            is GlobalRef -> {
                if (v.name !in logicalGlobals) error("unsupported global address @${v.name}")
                appendLine("ldglob ${globalId(v.name, logical = true)}")
            }
            is CExpr -> {
                if (v.op != "getelementptr" || v.srcElem == null || v.args.firstOrNull()?.t !== PtrT)
                    error("unsupported pointer constant $v")
                emitPointerConstant(v.args[0].v, error)
                appendLine("ldc8 ${constantOffset(v.srcElem, v.args.drop(1), error)}")
                appendLine("memoffset")
            }
            is CSpecial -> if (v.spelling == "null") appendLine("ldnull") else error("unsupported pointer constant $v")
            else -> error("unsupported pointer constant $v")
        }
    }

    private fun StringBuilder.emitScalarConstant(t: LType, v: LValue, error: (String) -> Nothing) {
        when (v) {
            is CInt -> {
                val width = (t.r() as? IntT)?.bits ?: error("integer initializer for $t")
                if (width == 64) appendLine("ldc8 ${v.v}")
                else if (width in listOf(1, 8, 16, 32)) {
                    val value = if (width < 32) v.v.toInt() and ((1 shl width) - 1) else v.v.toInt()
                    appendLine("ldc4 $value")
                } else error("unsupported initializer width $width")
            }
            is CFloat -> when (t.r()) {
                FloatT -> appendLine("ldc_r4 ${v.v.toFloat().toRawBits()}")
                DoubleT -> appendLine("ldc_r8 ${v.v.toRawBits()}")
                else -> error("floating initializer for $t")
            }
            else -> if (t.r() === PtrT) emitPointerConstant(v, error) else error("unsupported initializer $v")
        }
    }

    private fun StringBuilder.emitGlobalInit(field: Field, id: Int) {
        val g = field.g
        val err: (String) -> Nothing = { fail("global @${g.name}: $it") }
        fun address(offset: Long) {
            appendLine("ldglob $id")
            if (offset != 0L) { appendLine("ldc8 $offset"); appendLine("memoffset") }
        }
        fun init(t: LType, value: LValue, offset: Long) {
            if (value === CZero || t.r() === PtrT && value is CSpecial && value.spelling == "null") return
            when (value) {
                is CAgg -> when (val r = t.r()) {
                    is StructT -> {
                        if (value.elems.size != r.fields.size) err("struct initializer arity")
                        for ((k, e) in value.elems.withIndex()) {
                            if (!same(e.t, r.fields[k])) err("struct initializer type mismatch")
                            init(r.fields[k], e.v, offset + fieldOffset(r, k))
                        }
                    }
                    is ArrayT -> {
                        if (value.elems.size.toLong() != r.n) err("array initializer arity")
                        val stride = layoutSize(r.elem, err)
                        for ((k, e) in value.elems.withIndex()) {
                            if (!same(e.t, r.elem)) err("array initializer type mismatch")
                            init(r.elem, e.v, offset + k * stride)
                        }
                    }
                    else -> err("aggregate initializer for $t")
                }
                is CBytes -> {
                    val array = t.r() as? ArrayT ?: err("byte initializer is not an array")
                    if (!same(array.elem, IntT(8)) || array.n != value.bytes.size.toLong()) err("byte initializer length/type mismatch")
                    // Chunk constant strings so large byte initializers cannot
                    // exceed CLI user-string limits or balloon one stack item.
                    for (start in value.bytes.indices step 4096) {
                        val end = minOf(value.bytes.size, start + 4096)
                        val hex = value.bytes.copyOfRange(start, end).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
                        val wire = hex.encodeToByteArray().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
                        address(offset + start); appendLine("ldstr $wire"); appendLine("meminitbytes")
                    }
                }
                else -> {
                    address(offset)
                    emitScalarConstant(t, value, err)
                    appendLine("memwrite_${memoryType(t, err)}")
                }
            }
        }
        val value = g.init ?: err("undefined")
        if (field.logical) init(g.ty, value, 0)
        else if (value !== CZero) {
            emitScalarConstant(g.ty, value, err)
            appendLine("stglob $id")
        }
    }

    private fun validateMemoryLayout() {
        val arch = module.targetTriple?.substringBefore('-')
        if (arch != null && arch !in listOf("x86_64", "aarch64", "arm64"))
            fail("unsupported logical-memory target triple ${module.targetTriple}")
        val layout = module.dataLayout ?: return
        val parts = layout.split('-')
        if (parts.firstOrNull() != "e") fail("logical memory requires little-endian data layout")
        // The shared layout helper is intentionally the fixed 64-bit scalar ABI.
        // Refuse overrides that would change it instead of silently host-laying out.
        for (part in parts.drop(1)) {
            val key = part.substringBefore(':')
            val args = part.split(':').drop(1)
            when {
                key == "p" || key == "p0" -> if (args.take(2) != listOf("64", "64") ||
                    args.size >= 4 && args[3] != "64") fail("unsupported pointer data layout $part")
                key.matches(Regex("[if][0-9]+")) -> {
                    val width = key.drop(1).toIntOrNull() ?: fail("invalid scalar layout $part")
                    val align = when (width) { 1, 8 -> 8; 16 -> 16; 32 -> 32; 64 -> 64; else -> null }
                    if (align != null && args.firstOrNull() != align.toString()) fail("unsupported scalar data layout $part")
                }
                key == "a" -> if (args.firstOrNull() != "0") fail("unsupported aggregate alignment $part")
                key.startsWith("p") && key.drop(1).all { it.isDigit() } -> Unit // nondefault ptr types are rejected
                key in listOf("m") || key.startsWith("n") || key.startsWith("S") || key.startsWith("v") || key.startsWith("F") -> Unit
                key in listOf("A0", "P0", "G0") -> Unit
                else -> fail("unsupported logical-memory data layout $part")
            }
        }
    }

    /** Approved `external fun` imports. The token is the CIL opcode; the signature is the only accepted shape. */
    private data class BclImport(val token: String, val ret: LType, val params: List<LType>)
    private val bclImports = mapOf(
        "System_Math_Abs" to BclImport("abs.i4", IntT(32), listOf(IntT(32))),
        "System_Math_AbsLong" to BclImport("abs.i8", IntT(64), listOf(IntT(64))),
    )
    private val publishedExports = HashSet<String>()
    private val exportName = Regex("""^k\.([A-Za-z_][A-Za-z0-9_]*)(\${'$'}ov\d+)?$""")

    /** Kotlin top-level name, or null when the function stays an assembly-only method. */
    private fun cliExport(name: String): String? {
        if (exports != null && name.removePrefix("k.") !in exports) return null
        val ident = exportName.matchEntire(name)?.groupValues?.get(1) ?: return null
        if (ident == "main" || ident == "uncaught" || ident in bclImports) return null
        return ident
    }

    private fun noteExport(name: String, signature: String) {
        if (name == "Main") fail("CLR export Main collides with the entry point")
        if (!publishedExports.add("$name $signature")) fail("CLR export $name $signature is already defined")
    }

    private fun approvedBcl(name: String, i: Inst): String? {
        val spec = bclImports[name] ?: return null
        val decl = module.funcs[name] ?: return null
        if (decl.varargs || !same(spec.ret, decl.ret) || decl.params.size != spec.params.size ||
            !spec.params.zip(decl.params).all { same(it.first, it.second) }) return null
        if (!same(spec.ret, i.ty) || i.ops.size != spec.params.size) return null
        if (!spec.params.zip(i.ops).all { same(it.first, it.second.t) }) return null
        return spec.token
    }

    fun generate(): String {
        coroInits = lowerClrCoroutines(module)
        bindClrDebug(module, ir, source)
        val roots = arrayListOf("k.init.globals", "k.main")
        if (module.funcs["k.uncaught"]?.isDecl == false) roots.add(0, "k.uncaught")
        for (name in roots) {
            val f = fn(name)
            if (f.ret !== VoidT || f.params.isNotEmpty()) fail("unsupported entry signature @$name")
            id(name)
        }
        if (needsObjectReleaser()) {
            if (module.funcs["reld.Any"]?.isDecl != false) fail("object collections need @reld.Any")
            objectReleaser = id("reld.Any")
        }
        classifyGlobals()
        var n = 0
        while (n < methods.size) {
            val name = methods.keys.elementAt(n++)
            lowered += Lower(fn(name), methods.getValue(name)).generate()
        }
        if (usesMemory) validateMemoryLayout()
        return buildString {
            appendLine("zkotlin-cil-v1")
            source?.let { appendLine("document ${hexUtf8(it.path)} ${it.sha256}") }
            if (usesMemory) appendLine("memory")
            // Metadata names of class records. Values stay logical handles inside Program; these types have no fields.
            for (name in module.types.keys.filter { it.startsWith("C.") }.map { it.removePrefix("C.") }.sorted()) {
                // Closure, box and callable-reference classes keep the frontend's `$` prefix.
                if (!name.matches(Regex("[A-Za-z_\$][A-Za-z0-9_.\$]*"))) fail("unsupported CLR type name $name")
                appendLine("klass $name")
            }
            for ((idx, field) in fields.values.withIndex())
                appendLine("field $idx ${if (field.logical) "ptr" else ty(field.g.ty)}")
            appendLine("method 0 public Main void - -")
            appendLine("call ${id("k.main")}")
            if (module.funcs["k.uncaught"]?.isDecl == false) appendLine("call ${id("k.uncaught")}")
            appendLine("ret")
            appendLine("end")
            append(lowered.joinToString(""))
            // The first call can be a C# export. Run initialization once, before any static method.
            appendLine("method ${methods.size + 1} assembly .cctor void - -")
            objectReleaser?.let {
                if (!usesMemory) fail("object releaser without memory runtime")
                appendLine("objrel $it")
            }
            // Allocate every logical global before any pointer relocation, then
            // initialize all bytes and freeze constants before source init.
            for ((idx, field) in fields.values.withIndex()) if (field.logical) {
                val size = layoutSize(field.g.ty) { fail("global @${field.g.name}: $it") }
                appendLine("ldc8 $size")
                appendLine("memglobal")
                appendLine("stglob $idx")
            }
            for ((idx, field) in fields.values.withIndex()) emitGlobalInit(field, idx)
            for ((idx, field) in fields.values.withIndex()) if (field.logical) {
                if (literalBytes(field.g) != null) {
                    appendLine("ldglob $idx")
                    appendLine("memmarkstr")
                } else if (field.g.isConst) {
                    appendLine("ldglob $idx")
                    appendLine("memfreeze")
                }
            }
            appendLine("call ${id("k.init.globals")}")
            if (module.funcs["k.uncaught"]?.isDecl == false) appendLine("call ${id("k.uncaught")}")
            appendLine("ret")
            appendLine("end")
        }
    }

    private inner class Lower(val f: LFunc, val methodId: Int) {
        val code = StringBuilder()
        val locals = ArrayList<LType>()
        val slots = HashMap<String, Int>()
        val allocations = HashMap<String, Int>() // nonescaping direct scalar slots
        val logicalAllocas = HashSet<String>()
        private val listPacks = HashSet<String>()
        private val listUnpacks = HashSet<String>()
        private fun callName(i: Inst) = (i.callee as? GlobalRef)?.name
        private fun localName(v: LValue) = (v as? Local)?.name
        private fun packedSlot(name: String?, operand: Int) = when (name) {
            "rt_list_add" -> operand == 1
            "rt_list_set" -> operand == 2
            "rt_map_put" -> operand == 1 || operand == 2
            "rt_map_get", "rt_map_contains", "rt_map_remove" -> operand == 1
            "rt_map_get_or" -> operand == 1 || operand == 2
            else -> false
        }
        private val unpackedSlots = setOf(
            "rt_list_get", "rt_list_set", "rt_list_remove_at",
            "rt_map_get", "rt_map_get_or", "rt_map_remove", "rt_map_key_at", "rt_map_val_at")

        // The frontend erases List element references to i64 at a narrow ABI
        // boundary. Never interpret arbitrary integer data as a logical pointer.
        // Each erased SSA value must be local to an explicit List bridge.
        private fun classifyListBridges() {
            val insts = f.blocks.flatMap { it.insts }
            if (insts.none { it.op == "ptrtoint" || it.op == "inttoptr" }) return
            val definitions = insts.mapNotNull { i -> i.res?.let { it to i } }.toMap()
            data class Use(val instruction: Inst, val operand: Int)
            val uses = HashMap<String, MutableList<Use>>()
            fun scan(v: LValue, user: Inst, operand: Int) {
                when (v) {
                    is Local -> uses.getOrPut(v.name) { arrayListOf() }.add(Use(user, operand))
                    is CExpr -> v.args.forEach { scan(it.v, user, -1) }
                    is CAgg -> v.elems.forEach { scan(it.v, user, -1) }
                    else -> Unit
                }
            }
            for (i in insts) {
                i.ops.forEachIndexed { n, v -> scan(v.v, i, n) }
                i.incoming.forEach { scan(it.first, i, -1) }
                i.callee?.let { scan(it, i, -1) }
            }
            fun coroPointer(v: LValue?, depth: Int = 0): Boolean {
                if (depth > 8) return false
                val name = localName(v ?: return false) ?: return false
                val def = definitions[name] ?: return false
                if (def.op == "call" && callName(def) in coroInits) return true
                if (def.op == "phi") return def.incoming.isNotEmpty() && def.incoming.all { coroPointer(it.first, depth + 1) }
                return false
            }
            fun coroHandleUse(i: Inst): Boolean {
                val destinations = uses[i.res ?: return false].orEmpty()
                return i.ty === PtrT && destinations.isNotEmpty() && destinations.all { (u, n) ->
                    u.op == "call" && n == 0 && callName(u) in coroCalls
                }
            }
            for (i in insts.filter { it.op == "ptrtoint" }) {
                val r = i.res ?: err(i, "unsupported instruction 'ptrtoint'")
                val destinations = uses[r].orEmpty()
                val packed = destinations.singleOrNull()
                val into = packed != null && packed.instruction.op == "call" && packedSlot(callName(packed.instruction), packed.operand)
                val coro = same(i.ty, IntT(64)) && i.ops.singleOrNull()?.t === PtrT && destinations.isNotEmpty() &&
                    coroPointer(i.ops.single().v)
                if (same(i.ty, IntT(64)) && i.ops.singleOrNull()?.t === PtrT && destinations.size == 1 && into) {
                    listPacks.add(r); continue
                }
                if (coro) { listPacks.add(r); continue }
                err(i, "unsupported instruction 'ptrtoint' outside direct List or Map slot")
            }
            for (i in insts.filter { it.op == "inttoptr" }) {
                val operand = i.ops.singleOrNull() ?: err(i, "unsupported instruction 'inttoptr'")
                val name = localName(operand.v) ?: err(i, "unsupported instruction 'inttoptr'")
                val source = definitions[name]
                val list = source != null && i.ty === PtrT && same(operand.t, IntT(64)) && source.op == "call" &&
                    callName(source) in unpackedSlots &&
                    uses[name].orEmpty().size == 1 && uses[name].orEmpty().all { (u, n) -> u.op == "inttoptr" && n == 0 }
                if (list) { listUnpacks.add(name); continue }
                val held = source == null || source.op in setOf("load", "phi", "select", "call", "ptrtoint", "sext", "zext", "trunc")
                if (i.ty === PtrT && same(operand.t, IntT(64)) && held && coroHandleUse(i)) {
                    listUnpacks.add(name); continue
                }
                err(i, "unsupported instruction 'inttoptr' outside direct List or Map slot")
            }
            for (i in insts.filter { callName(it) == "rt_list_set" }) {
                if ((localName(i.ops.getOrNull(2)?.v ?: continue) in listPacks) != (i.res in listUnpacks))
                    err(i, "mismatched List slot bridge on set")
            }
        }
        private var frameSlot: Int? = null
        private var returnSlot: Int? = null
        private var returnLabel: Int? = null
        val args = f.paramNames.withIndex().associate { it.value to it.index }
        val labels = f.blocks.withIndex().associate { it.value.name to it.index }
        private var nextLabel = f.blocks.size
        private fun freshLabel() = nextLabel++
        private fun edge(from: Block, target: String, i: Inst) {
            val dest = branch(target, i)
            // Evaluate all incoming operands before storing any destination. In particular,
            // a loop backedge may swap two phi values or form a longer cycle.
            val copies = f.blocks[dest].insts.takeWhile { it.op == "phi" }.map { phi ->
                val incoming = phi.incoming.filter { it.second == from.name }
                if (incoming.size != 1) err(phi, "expected exactly one phi input from %${from.name}")
                val scratch = local(phi.ty)
                load(TV(phi.ty, incoming.single().first), phi)
                emit("stloc $scratch")
                phi to scratch
            }
            for ((phi, scratch) in copies) {
                emit("ldloc $scratch")
                save(phi)
            }
            emit("br $dest")
        }
        private fun err(i: Inst, why: String): Nothing = fail("@${f.name} IR line ${i.line}: $why")
        private inline fun <T> located(i: Inst, action: () -> T): T {
            try { return action() } catch (e: CompileError) {
                val message = e.message ?: "unsupported instruction"
                if (message.startsWith("dotnet: @")) throw e
                err(i, message.removePrefix("dotnet: "))
            }
        }
        private var openLine = -1
        private fun emit(op: String) { code.append(op).append('\n') }
        /** A source line, or 0 to hide compiler-generated instructions from the previous line. */
        private fun mark(i: Inst) {
            if (source == null) return
            if (i.srcLine == openLine) return
            openLine = i.srcLine
            emit("loc $openLine")
        }
        private fun local(t: LType): Int {
            if (ty(t) == "void") fail("void local")
            return locals.size.also { locals.add(t) }
        }
        private fun load(v: TV, i: Inst) {
            when (val x = v.v) {
                is Local -> {
                    val l = slots[x.name]; val a = args[x.name]
                    if (l != null && same(locals[l], v.t)) emit("ldloc $l")
                    else if (a != null && same(f.params[a], v.t)) emit("ldarg $a")
                    else err(i, "unsupported or mismatched operand %${x.name}")
                }
                is CInt -> if (bits(v.t) == 64) emit("ldc8 ${x.v}")
                    else {
                        val n = bits(v.t)
                        if (n == 1 && x.v !in 0..1) err(i, "invalid i1")
                        emit("ldc4 ${x.v.toInt()}")
                        normalize(n)
                    }
                is CFloat -> when (v.t) {
                    FloatT -> emit("ldc_r4 ${x.v.toFloat().toRawBits()}")
                    DoubleT -> emit("ldc_r8 ${x.v.toRawBits()}")
                    else -> err(i, "floating constant has nonfloating type")
                }
                is GlobalRef, is CExpr -> if (v.t === PtrT) {
                    code.emitPointerConstant(x) { err(i, it) }
                    usesMemory = true
                } else err(i, "unsupported operand $v")
                is CSpecial -> if (x.spelling == "null" && v.t === PtrT) emit("ldnull")
                    else err(i, "unsupported operand $v")
                // zeroinitializer is only supported for defined field initializers.
                else -> err(i, "unsupported operand $v")
            }
        }
        // Narrow LLVM integers use zero-extended bit patterns in CLI I4 slots.
        // Convert only at signed operation boundaries; preserve the low bits at stores.
        private fun normalize(n: Int) {
            if (n < 32) { emit("ldc4 ${(1 shl n) - 1}"); emit("and") }
        }
        private fun signed(n: Int) {
            when (n) { 1 -> emit("neg"); 8 -> emit("conv_i1"); 16 -> emit("conv_i2") }
        }
        private fun save(i: Inst) {
            val slot = slots[i.res] ?: err(i, "missing result")
            emit("stloc $slot")
        }
        private fun address(v: TV, valueType: LType, i: Inst): Int {
            val a = (v.v as? Local)?.name?.let { allocations[it] } ?: err(i, "only direct scalar alloca memory is supported")
            if (v.t !== PtrT || !same(locals[a], valueType)) err(i, "mismatched scalar alloca access")
            return a
        }
        private fun field(v: TV, valueType: LType, i: Inst, write: Boolean): Int? {
            val name = (v.v as? GlobalRef)?.name ?: return null
            val g = module.globals[name] ?: err(i, "unknown global @$name")
            if (write && g.isConst) err(i, "write to constant global @$name")
            if (name in logicalGlobals) return null
            if (v.t !== PtrT || !same(g.ty, valueType) || g.init == null ||
                g.init !is CInt && g.init !is CFloat && g.init !== CZero)
                err(i, "unsupported global @$name")
            return globalId(name, logical = false)
        }
        // Determine all alloca address uses before assigning direct locals.
        // A nonescaping scalar in entry stays cheap; every aggregate,
        // dynamically counted or address-taken allocation belongs to a frame.
        private fun classifyAllocas() {
            val defs = HashMap<String, LType>()
            for ((b, block) in f.blocks.withIndex()) for (i in block.insts) if (i.op == "alloca") {
                val name = i.res ?: err(i, "missing alloca result")
                val t = i.srcElem ?: err(i, "missing alloca type")
                defs[name] = t
                if (b != 0 || i.ops.isNotEmpty() || !(scalarFieldType(t) || t === PtrT))
                    logicalAllocas.add(name)
            }
            for (block in f.blocks) for (i in block.insts) {
                for ((k, v) in i.ops.withIndex()) {
                    val name = (v.v as? Local)?.name ?: continue
                    val t = defs[name] ?: continue
                    val direct = i.op == "load" && k == 0 && same(i.ty, t) ||
                        i.op == "store" && k == 1 && same(i.ops[0].t, t)
                    if (!direct) logicalAllocas.add(name)
                }
                for ((v, _) in i.incoming) {
                    val name = (v as? Local)?.name ?: continue
                    if (defs.containsKey(name)) logicalAllocas.add(name)
                }
                val callee = (i.callee as? Local)?.name
                if (callee != null && defs.containsKey(callee)) logicalAllocas.add(callee)
            }
        }

        private fun stackAlloca(i: Inst) {
            val name = i.res ?: err(i, "missing alloca result")
            if (name !in logicalAllocas) return
            val frame = frameSlot ?: err(i, "missing logical frame")
            val element = i.srcElem ?: err(i, "missing alloca type")
            emit("ldloc $frame")
            emit("ldc8 ${layoutSize(element, i)}")
            if (i.ops.size > 1) err(i, "unsupported alloca arity")
            i.ops.singleOrNull()?.let { count ->
                val n = bits(count.t)
                ty(count.t); load(count, i)
                if (n != 64) emit("conv_u8")
                emit("mul_ovf")
            }
            mem("memstack"); save(i)
        }
        private fun branch(name: String, i: Inst): Int = labels[name] ?: err(i, "unknown branch target $name")
        private fun reachableNames(): Set<String> {
            val seen = HashSet<String>()
            val todo = ArrayList<String>()
            val entry = f.blocks.firstOrNull()?.name ?: return emptySet()
            todo.add(entry)
            val byName = f.blocks.associateBy { it.name }
            var n = 0
            while (n < todo.size) {
                val name = todo[n++]
                if (!seen.add(name)) continue
                val term = byName[name]?.insts?.lastOrNull() ?: continue
                for (target in term.labels + term.cases.map { it.second }) todo.add(target)
            }
            return seen
        }
        private fun loadLiteral(text: String) {
            val hex = text.encodeToByteArray().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            emit("ldstr ${hex.ifEmpty { "-" }}")
        }
        private fun printLiteral(text: String) {
            loadLiteral(text)
            emit("printstr")
        }
        private fun mem(op: String) { usesMemory = true; emit(op) }
        private fun elementRelease(v: LValue, i: Inst): String = when (v) {
            is CSpecial -> if (v.spelling == "null") "scalar" else err(i, "unsupported element release callback")
            is GlobalRef -> when (v.name) {
                "rt_str_release" -> "string"
                "rt_list_release" -> "list"
                "rt_map_release" -> "map"
                else -> if (classRelease(v.name)) "object" else err(i, "unsupported element release callback ${v.name}")
            }
            else -> err(i, "unsupported element release callback")
        }
        private fun memoryType(t: LType, i: Inst): String = this@CilBackend.memoryType(t) { err(i, it) }
        private fun directAlloca(v: TV): Boolean {
            val name = (v.v as? Local)?.name ?: return false
            return name in allocations
        }
        private fun layoutSize(t: LType, i: Inst): Long = this@CilBackend.layoutSize(t) { err(i, it) }
        private fun gep(i: Inst) {
            var t = i.srcElem ?: err(i, "missing getelementptr layout")
            val base = i.ops.firstOrNull() ?: err(i, "missing getelementptr base")
            if (base.t !== PtrT) err(i, "getelementptr base is not ptr")
            load(base, i)
            emit("ldc8 0")
            for ((n, index) in i.ops.drop(1).withIndex()) {
                if (n > 0 && t.r() is StructT) {
                    val struct = t.r() as StructT
                    layoutSize(struct, i) // validate all fields before shared layout helpers
                    val k = (index.v as? CInt)?.v ?: err(i, "nonconstant struct field")
                    if (k < 0 || k >= struct.fields.size) err(i, "invalid struct field $k")
                    emit("ldc8 ${fieldOffset(struct, k.toInt())}")
                    t = struct.fields[k.toInt()]
                } else {
                    if (n > 0) {
                        val arr = t.r() as? ArrayT ?: err(i, "unsupported getelementptr indexing into $t")
                        t = arr.elem
                    }
                    val width = bits(index.t)
                    ty(index.t)
                    load(index, i); signed(width)
                    if (width != 64) emit("conv_i8")
                    emit("ldc8 ${layoutSize(t, i)}"); emit("mul_ovf")
                }
                emit("add_ovf")
            }
            mem("memoffset"); save(i)
        }
        private fun fp(t: LType, i: Inst): String = when (t) {
            FloatT -> "r4"; DoubleT -> "r8"; else -> err(i, "expected floating type")
        }
        private fun boolNot() { emit("ldc4 0"); emit("ceq") }
        private fun compareFloat(i: Inst) {
            fp(i.ops[0].t, i)
            fun cmp(op: String) { i.ops.forEach { load(it, i) }; emit(op) }
            when (i.pred) {
                "false" -> emit("ldc4 0")
                "true" -> emit("ldc4 1")
                "oeq", "une" -> { cmp("ceq"); if (i.pred == "une") boolNot() }
                "olt", "uge" -> { cmp("clt"); if (i.pred == "uge") boolNot() }
                "ogt", "ule" -> { cmp("cgt"); if (i.pred == "ule") boolNot() }
                "ult", "oge" -> { cmp("clt_un"); if (i.pred == "oge") boolNot() }
                "ugt", "ole" -> { cmp("cgt_un"); if (i.pred == "ole") boolNot() }
                "one", "ueq" -> { cmp("clt"); cmp("cgt"); emit("or"); if (i.pred == "ueq") boolNot() }
                "ord", "uno" -> {
                    for (v in i.ops) { load(v, i); load(v, i); emit("ceq") }
                    emit("and")
                    if (i.pred == "uno") boolNot()
                }
                else -> err(i, "unsupported fcmp ${i.pred}")
            }
            save(i)
        }
        private fun saturate(i: Inst, name: String) {
            val v = i.ops.singleOrNull() ?: err(i, "bad saturating conversion arity")
            val src = fp(v.t, i)
            val n = bits(i.ty)
            val u = name.startsWith("llvm.fptoui.")
            if (n !in listOf(32, 64) || name != "llvm.fp${if (u) "toui" else "tosi"}.sat.i$n.f${if (src == "r4") 32 else 64}")
                err(i, "unsupported saturating conversion")
            val upper = when (n) { 32 -> if (u) 4294967296.0 else 2147483648.0
                else -> if (u) 18446744073709551616.0 else 9223372036854775808.0 }
            val lower = if (u) 0.0 else -upper
            val zero = freshLabel(); val min = freshLabel(); val max = freshLabel(); val done = freshLabel()
            load(v, i); load(v, i); emit("ceq"); emit("brfalse $zero")
            load(v, i); load(TV(v.t, CFloat(upper)), i); emit("clt"); emit("brfalse $max")
            load(v, i); load(TV(v.t, CFloat(lower)), i); emit("cgt"); emit("brfalse $min")
            load(v, i); emit("conv_${if (u) "u" else "i"}${n / 8}"); save(i); emit("br $done")
            fun constant(label: Int, value: Long) {
                emit("label $label"); load(TV(i.ty, CInt(value)), i); save(i); emit("br $done")
            }
            constant(zero, 0)
            constant(min, if (u) 0 else if (n == 32) Int.MIN_VALUE.toLong() else Long.MIN_VALUE)
            constant(max, if (u) -1 else if (n == 32) Int.MAX_VALUE.toLong() else Long.MAX_VALUE)
            emit("label $done")
        }
        private fun runtime(i: Inst, op: String, result: LType, vararg parameters: LType) {
            if (!same(i.ty, result) || i.ops.size != parameters.size ||
                !parameters.zip(i.ops).all { same(it.first, it.second.t) })
                err(i, "bad runtime signature ${(i.callee as? GlobalRef)?.name}")
            i.ops.forEach { load(it, i) }
            mem(op)
        }
        private fun call(i: Inst) {
            val name = (i.callee as? GlobalRef)?.name ?: err(i, "indirect call unsupported")
            when (name) {
                "rt_print_str" -> {
                    if (i.ops.size != 1 || i.ty !== VoidT || i.ops[0].t !== PtrT) err(i, "bad print signature")
                    val text = literalText(i.ops[0])
                    if (text != null) printLiteral(text) else runtime(i, "memprintstr", VoidT, PtrT)
                }
                "rt_print_char" -> runtime(i, "memprintchar", VoidT, IntT(32))
                "rt_print_bool" -> runtime(i, "memprintbool", VoidT, IntT(1))
                "rt_print_u64" -> runtime(i, "memprintu64", VoidT, IntT(64))
                "rt_print_f32" -> runtime(i, "memprintr4", VoidT, FloatT)
                "rt_print_f64" -> runtime(i, "memprintr8", VoidT, DoubleT)
                "strlen" -> runtime(i, "memstrlen", IntT(64), PtrT)
                "strcmp" -> runtime(i, "memcstrcmp", IntT(32), PtrT, PtrT)
                "rt_str_from_c" -> runtime(i, "memstrfromc", PtrT, PtrT)
                "rt_str_release" -> runtime(i, "memstrrelease", VoidT, PtrT)
                "rt_str_eq" -> runtime(i, "memstreq", IntT(32), PtrT, PtrT)
                "rt_str_cmp" -> runtime(i, "memstrcmp", IntT(32), PtrT, PtrT)
                "rt_str_hash" -> runtime(i, "memstrhash", IntT(32), PtrT)
                "rt_retain" -> runtime(i, "memretainplain", VoidT, PtrT)
                "rt_list_new" -> {
                    if (i.ty !== PtrT || i.ops.size != 1 || i.ops[0].t !== PtrT)
                        err(i, "bad List allocation signature")
                    mem(when (elementRelease(i.ops[0].v, i)) {
                        "scalar" -> "memlistnewscalar"
                        "string" -> "memlistnewstring"
                        "object" -> "memlistnewobject"
                        "list" -> "memlistnewlist"
                        "map" -> "memlistnewmap"
                        else -> err(i, "unsupported List element release callback")
                    })
                }
                "rt_list_add" -> runtime(i, if (localName(i.ops.getOrNull(1)?.v ?: err(i, "bad List add signature")) in listPacks)
                    "memlistaddstring" else "memlistaddscalar", VoidT, PtrT, IntT(64))
                "rt_list_get" -> runtime(i, if (i.res in listUnpacks) "memlistgetstring" else "memlistgetscalar",
                    IntT(64), PtrT, IntT(64))
                "rt_list_set" -> runtime(i, if (i.res in listUnpacks) "memlistsetstring" else "memlistsetscalar",
                    IntT(64), PtrT, IntT(64), IntT(64))
                "rt_list_remove_at" -> runtime(i, "memlistremoveat", IntT(64), PtrT, IntT(64))
                "rt_list_size" -> runtime(i, "memlistsize", IntT(64), PtrT)
                "rt_list_release" -> runtime(i, "memlistrelease", VoidT, PtrT)
                "rt_map_new" -> runtime(i, "memmapnew", PtrT)
                "rt_smap_new" -> runtime(i, "memsmapnew", PtrT)
                "rt_map_with_vrel" -> {
                    if (i.ty !== PtrT || i.ops.size != 2 || i.ops.any { it.t !== PtrT })
                        err(i, "bad Map value release signature")
                    // Same codes as LogicalMemory.MapValuesString/Object/List/Map.
                    val kind = when (elementRelease(i.ops[1].v, i)) {
                        "string" -> 1
                        "object" -> 2
                        "list" -> 3
                        "map" -> 4
                        else -> err(i, "unsupported Map value release callback")
                    }
                    load(i.ops[0], i)
                    emit("ldc4 $kind")
                    mem("memmapvalues")
                }
                "rt_map_put" -> runtime(i, "memmapput", VoidT, PtrT, IntT(64), IntT(64))
                "rt_map_get" -> runtime(i, "memmapget", IntT(64), PtrT, IntT(64))
                "rt_map_get_or" -> runtime(i, "memmapgetor", IntT(64), PtrT, IntT(64), IntT(64))
                "rt_map_contains" -> runtime(i, "memmapcontains", IntT(32), PtrT, IntT(64))
                "rt_map_size" -> runtime(i, "memmapsize", IntT(64), PtrT)
                "rt_map_remove" -> runtime(i, "memmapremove", IntT(64), PtrT, IntT(64), IntT(64))
                "rt_map_clear" -> runtime(i, "memmapclear", VoidT, PtrT)
                "rt_map_end" -> runtime(i, "memmapend", IntT(64), PtrT)
                "rt_map_live" -> runtime(i, "memmaplive", IntT(32), PtrT, IntT(64))
                "rt_map_key_at" -> runtime(i, "memmapkeyat", IntT(64), PtrT, IntT(64))
                "rt_map_val_at" -> runtime(i, "memmapvalat", IntT(64), PtrT, IntT(64))
                "rt_map_release" -> runtime(i, "memmaprelease", VoidT, PtrT)
                "rt_list_trav", "rt_list_release_untraced", "rt_list_trav_owned", "rt_list_release_owned",
                "rt_list_retain_gc", "rt_list_own", "rt_list_hold", "rt_list_disown",
                "rt_map_trav", "rt_map_release_untraced", "rt_map_trav_owned", "rt_map_release_owned",
                "rt_map_retain_gc", "rt_map_own", "rt_map_hold", "rt_map_disown" ->
                    err(i, "dotnet: collection cycle collection is not supported")
                "rt_sb_new" -> runtime(i, "memsbnew", PtrT)
                "rt_sb_str" -> runtime(i, "memsbstr", VoidT, PtrT, PtrT)
                "rt_sb_i64" -> runtime(i, "memsbi64", VoidT, PtrT, IntT(64))
                "rt_sb_f32" -> runtime(i, "memsbr4", VoidT, PtrT, FloatT)
                "rt_sb_f64" -> runtime(i, "memsbr8", VoidT, PtrT, DoubleT)
                "rt_sb_u64" -> runtime(i, "memsbu64", VoidT, PtrT, IntT(64))
                "rt_sb_bool" -> runtime(i, "memsbbool", VoidT, PtrT, IntT(1))
                "rt_sb_char" -> runtime(i, "memsbchar", VoidT, PtrT, IntT(32))
                "rt_sb_len" -> runtime(i, "memsblen", IntT(64), PtrT)
                "rt_sb_byte" -> runtime(i, "memsbbyte", IntT(32), PtrT, IntT(64))
                "rt_sb_set_length" -> runtime(i, "memsbsetlen", VoidT, PtrT, IntT(64))
                "rt_sb_tostring" -> runtime(i, "memsbtostr", PtrT, PtrT)
                "rt_sb_done" -> runtime(i, "memsbdone", PtrT, PtrT)
                "rt_sb_release" -> runtime(i, "memsbrelease", VoidT, PtrT)
                "rt_print_i64" -> { if (i.ops.size != 1 || !same(i.ops[0].t, IntT(64)) || i.ty !== VoidT) err(i, "bad print signature"); load(i.ops[0], i); emit("printi8") }
                "rt_newline" -> { if (i.ops.isNotEmpty() || i.ty !== VoidT) err(i, "bad newline signature"); emit("newline") }
                "rt_arr_new" -> {
                    if (i.ty !== PtrT || i.ops.size != 2 || i.ops.any { !same(it.t, IntT(64)) })
                        err(i, "bad primitive array allocation signature")
                    i.ops.forEach { load(it, i) }; mem("memarraynew")
                }
                "rt_hdr_retain", "rt_arr_release" -> {
                    if (i.ty !== VoidT || i.ops.size != 1 || i.ops[0].t !== PtrT)
                        err(i, "bad array ownership signature")
                    load(i.ops[0], i)
                    mem(if (name == "rt_hdr_retain") "memretainheader" else "memarrayrelease")
                }
                "rt_oob" -> {
                    if (i.ty !== VoidT || i.ops.size != 2 || i.ops.any { !same(it.t, IntT(64)) })
                        err(i, "bad bounds guard signature")
                    i.ops.forEach { load(it, i) }; mem("memarrayoob")
                }
                "rt_alloc" -> {
                    if (i.ty !== PtrT || i.ops.size != 1 || !same(i.ops[0].t, IntT(64))) err(i, "bad allocation signature")
                    load(i.ops[0], i); mem("memalloc")
                }
                "rt_free" -> {
                    if (i.ty !== VoidT || i.ops.size != 2 || i.ops[0].t !== PtrT || !same(i.ops[1].t, IntT(64)))
                        err(i, "bad free signature")
                    i.ops.forEach { load(it, i) }; mem("memfree")
                }
                "rt_exc_new" -> {
                    if (i.ty !== PtrT || i.ops.size != 3 || !same(i.ops[0].t, IntT(64)) || i.ops[1].t !== PtrT || i.ops[2].t !== PtrT)
                        err(i, "bad exception record signature")
                    i.ops.forEach { load(it, i) }; mem("memexcnew")
                }
                "rt_exc_flow" -> {
                    if (i.ty !== PtrT || i.ops.size != 2 || i.ops.any { it.t !== PtrT })
                        err(i, "bad flow-abort signature")
                    i.ops.forEach { load(it, i) }; mem("memexcflow")
                }
                "rt_exc_retain" -> runtime(i, "memexcretain", VoidT, PtrT)
                "rt_exc_release" -> runtime(i, "memexcrelease", VoidT, PtrT)
                "rt_exc_is" -> runtime(i, "memexcis", IntT(1), IntT(64), IntT(64))
                "rt_exc_throw" -> runtime(i, "memexcthrow", VoidT, PtrT)
                "rt_throw" -> {
                    if (i.ty !== VoidT || i.ops.size != 2 || i.ops.any { it.t !== PtrT })
                        err(i, "unsupported throw signature/class")
                    val cls = literalText(i.ops[0])
                    if (cls == null || cls !in knownExceptions) err(i, "unsupported throw signature/class")
                    loadLiteral(cls)
                    load(i.ops[1], i); mem("memthrowknown")
                }
                "rt_panic" -> {
                    if (i.ops.size != 1 || i.ty !== VoidT || i.ops[0].t !== PtrT) err(i, "unsupported panic")
                    when (literalText(i.ops[0])) {
                        "ArithmeticException: / by zero" -> emit("divzero")
                        "NullPointerException" -> {
                            loadLiteral("java.lang.NullPointerException"); emit("ldnull"); mem("memthrowknown")
                        }
                        ClrObj.PANIC_DISPATCH, ClrObj.PANIC_RELEASE, "bad coroutine" -> {
                            loadLiteral(literalText(i.ops[0]) ?: err(i, "unsupported panic"))
                            mem("mempanictext")
                        }
                        else -> runtime(i, "mempanic", VoidT, PtrT)
                    }
                }
                "rt_bad_step" -> runtime(i, "membadstep", VoidT, IntT(64))
                else -> {
                    if (name.startsWith("llvm.fptosi.sat.") || name.startsWith("llvm.fptoui.sat.")) {
                        saturate(i, name)
                        return
                    }
                    // A C `declare` is an import. Only the explicit BCL allowlist becomes a MemberRef.
                    if (module.funcs[name]?.isDecl == true) {
                        val token = approvedBcl(name, i) ?: err(i, "external fun $name is not an approved .NET API")
                        i.ops.forEach { load(it, i) }
                        emit("bcl $token")
                        if (i.ty !== VoidT) save(i)
                        return
                    }
                    val callee = fn(name)
                    if (!isProgramFun(name) || callee.varargs || callee.params.size != i.ops.size ||
                        !same(callee.ret, i.ty) || !callee.params.zip(i.ops).all { same(it.first, it.second.t) })
                        err(i, "unsupported call @$name")
                    i.ops.forEach { load(it, i) }
                    emit("call ${id(name)}")
                }
            }
            if (i.ty !== VoidT) save(i)
        }
        private fun generateInst(i: Inst, block: Block) {
            mark(i)
            // The scheduler is single-threaded, so an atomic or volatile load/store is the plain
            // access. atomicrmw, cmpxchg and fence are rejected before slot layout.
            if ((i.atomicAccess || i.volatileAccess) && i.op != "load" && i.op != "store")
                err(i, "atomic/volatile memory access is not supported")
            when (i.op) {
                "alloca" -> stackAlloca(i) // direct scalar slots allocated in advance
                "phi" -> Unit // copied on predecessor edges
                "store" -> {
                    val v = i.ops[0]; val ptr = i.ops[1]
                    val g = field(ptr, v.t, i, write = true)
                    if (g != null) { load(v, i); emit("stglob $g") }
                    else if (directAlloca(ptr)) {
                        val a = address(ptr, v.t, i); load(v, i); emit("stloc $a")
                    } else {
                        load(ptr, i); load(v, i); mem("memwrite_${memoryType(v.t, i)}")
                    }
                }
                "load" -> {
                    val ptr = i.ops[0]
                    val g = field(ptr, i.ty, i, write = false)
                    if (g != null) emit("ldglob $g")
                    else if (directAlloca(ptr)) emit("ldloc ${address(ptr, i.ty, i)}")
                    else {
                        load(ptr, i); mem("memread_${memoryType(i.ty, i)}")
                        if (i.ty is IntT) normalize(bits(i.ty))
                    }
                    save(i)
                }
                "getelementptr" -> gep(i)
                "add", "sub", "mul", "and", "or", "xor" -> {
                    val n = bits(i.ty)
                    i.ops.forEach { load(it, i) }; emit(i.op); normalize(n); save(i)
                }
                "shl", "lshr", "ashr" -> {
                    val n = bits(i.ty)
                    load(i.ops[0], i); if (i.op == "ashr") signed(n)
                    load(i.ops[1], i); if (n == 64) emit("conv_i4")
                    emit(when (i.op) { "shl" -> "shl"; "ashr" -> "shr"; else -> "shr_un" })
                    normalize(n); save(i)
                }
                "sdiv", "udiv", "srem", "urem" -> {
                    val n = bits(i.ty)
                    if (n == 1) err(i, "i1 division unsupported")
                    i.ops.forEach { load(it, i); if (i.op.startsWith("s")) signed(n) }
                    emit(when (i.op) { "sdiv" -> "div"; "udiv" -> "div_un"; "srem" -> "rem"; else -> "rem_un" })
                    normalize(n); save(i)
                }
                "fadd", "fsub", "fmul", "fdiv", "frem", "fneg" -> {
                    val t = fp(i.ty, i)
                    i.ops.forEach { load(it, i) }
                    emit(i.op)
                    emit("conv_$t"); save(i)
                }
                "fcmp" -> compareFloat(i)
                "sitofp", "uitofp" -> {
                    val v = i.ops.single()
                    val n = bits(v.t)
                    load(v, i)
                    if (i.op == "sitofp") signed(n) else emit("conv_r_un")
                    emit("conv_${fp(i.ty, i)}"); save(i)
                }
                "fpext", "fptrunc" -> {
                    fp(i.ops.single().t, i); load(i.ops.single(), i)
                    emit("conv_${fp(i.ty, i)}"); save(i)
                }
                // List and map slots hold a floating-point number by its bits.
                "bitcast" -> {
                    val src = i.ops.single().t
                    val op = when {
                        src === DoubleT && same(i.ty, IntT(64)) -> "membitsofr8"
                        src === FloatT && same(i.ty, IntT(32)) -> "membitsofr4"
                        i.ty === DoubleT && same(src, IntT(64)) -> "memr8ofbits"
                        i.ty === FloatT && same(src, IntT(32)) -> "memr4ofbits"
                        else -> err(i, "unsupported instruction 'bitcast'")
                    }
                    load(i.ops.single(), i); mem(op); save(i)
                }
                "icmp" -> {
                    if (i.ops.any { it.t === PtrT }) {
                        if (i.ops.any { it.t !== PtrT } || i.pred !in listOf("eq", "ne"))
                            err(i, "unsupported logical pointer comparison")
                        i.ops.forEach { load(it, i) }; emit("ptr_eq")
                        if (i.pred == "ne") boolNot()
                        save(i)
                        return
                    }
                    i.ops.forEach { load(it, i); if (i.pred.startsWith("s")) signed(bits(it.t)) }
                    val op = when (i.pred) {
                        "eq", "ne" -> "ceq"
                        "slt", "sge" -> "clt"
                        "sgt", "sle" -> "cgt"
                        "ult", "uge" -> "clt_un"
                        "ugt", "ule" -> "cgt_un"
                        else -> err(i, "unsupported icmp ${i.pred}")
                    }
                    emit(op)
                    if (i.pred in listOf("ne", "sge", "sle", "uge", "ule")) { emit("ldc4 0"); emit("ceq") }
                    save(i)
                }
                "sext", "zext", "trunc" -> {
                    val src = bits(i.ops[0].t); val dst = bits(i.ty); ty(i.ops[0].t); ty(i.ty)
                    if (i.op == "trunc" && src <= dst || i.op != "trunc" && src >= dst) err(i, "invalid integer cast")
                    load(i.ops[0], i)
                    if (i.op == "sext") signed(src)
                    if (dst == 64) emit(if (i.op == "zext") "conv_u8" else "conv_i8")
                    else if (src == 64) emit("conv_i4")
                    normalize(dst); save(i)
                }
                "ptrtoint" -> {
                    if (i.res !in listPacks) err(i, "unsupported instruction 'ptrtoint'")
                    load(i.ops.single(), i); mem("mempackref"); save(i)
                }
                "inttoptr" -> {
                    if (localName(i.ops.single().v) !in listUnpacks) err(i, "unsupported instruction 'inttoptr'")
                    load(i.ops.single(), i); mem("memunpackref"); save(i)
                }
                "call" -> call(i)
                "select" -> {
                    val (cond, yes, no) = i.ops
                    if (bits(cond.t) != 1 || !same(yes.t, i.ty) || !same(no.t, i.ty)) err(i, "invalid select")
                    val chooseYes = freshLabel(); val done = freshLabel()
                    load(cond, i); emit("brtrue $chooseYes")
                    load(no, i); save(i); emit("br $done")
                    emit("label $chooseYes"); load(yes, i); save(i)
                    emit("label $done")
                }
                "br" -> if (i.ops.isEmpty()) edge(block, i.labels.single(), i)
                    else {
                        if (bits(i.ops[0].t) != 1) err(i, "branch condition is not i1")
                        val yes = freshLabel()
                        load(i.ops[0], i); emit("brtrue $yes")
                        edge(block, i.labels[1], i)
                        emit("label $yes"); edge(block, i.labels[0], i)
                    }
                "switch" -> {
                    val key = i.ops.single()
                    bits(key.t)
                    // Comparison chain preserves sparse and 64-bit case values without
                    // truncating switch indices. Each transfer has its own phi edge.
                    val edges = i.cases.map { (value, target) ->
                        val next = freshLabel()
                        load(key, i); load(TV(key.t, CInt(value)), i); emit("ceq")
                        emit("brtrue $next")
                        target to next
                    }
                    edge(block, i.labels.single(), i)
                    for ((target, next) in edges) {
                        emit("label $next"); edge(block, target, i)
                    }
                }
                "unreachable" -> {
                    val previous = block.insts.getOrNull(block.insts.indexOf(i) - 1)
                    val terminating = previous?.op == "call" && (previous.callee as? GlobalRef)?.name in
                        listOf("rt_panic", "rt_oob", "rt_throw", "rt_bad_step", "rt_exc_throw")
                    // A throw already terminated. A bare unreachable is the exit of a loop the
                    // frontend proved does not finish, such as the scheduler's while (true).
                    if (!terminating) { loadLiteral("unreachable"); mem("mempanictext") }
                }
                "ret" -> {
                    if (i.ops.isEmpty()) { if (f.ret !== VoidT) err(i, "missing return") }
                    else {
                        if (!same(i.ops[0].t, f.ret)) err(i, "wrong return type")
                        load(i.ops[0], i)
                        returnSlot?.let { emit("stloc $it") }
                    }
                    val target = returnLabel
                    if (target == null) emit("ret") else emit("leave $target")
                }
                else -> err(i, "unsupported instruction '${i.op}'")
            }
        }
        fun generate(): String {
            if (f.varargs || f.params.any { ty(it) == "void" }) fail("unsupported signature @${f.name}")
            ty(f.ret)
            classifyAllocas()
            classifyListBridges()
            for (block in f.blocks) for (i in block.insts) {
                // cmpxchg's { value, i1 } result is not a scalar slot. Reject it here, before layout.
                if (i.op in listOf("atomicrmw", "cmpxchg", "fence"))
                    err(i, "atomic/volatile memory access is not supported")
                val r = i.res ?: continue
                located(i) {
                    if (i.op == "alloca") {
                        if (r in logicalAllocas) {
                            layoutSize(i.srcElem ?: err(i, "missing alloca type"), i)
                            slots[r] = local(PtrT)
                        } else allocations[r] = local(i.srcElem ?: err(i, "missing alloca type"))
                    } else slots[r] = local(i.ty)
                }
            }
            // Private finally region covers every LLVM block with a logical
            // frame. Return values are saved before leave; exceptional unwind
            // runs the same cleanup. This is not general Kotlin EH lowering.
            var tryStart: Int? = null
            var tryEnd: Int? = null
            var handlerStart: Int? = null
            var handlerEnd: Int? = null
            if (logicalAllocas.isNotEmpty()) {
                frameSlot = local(IntT(64))
                if (f.ret !== VoidT) returnSlot = local(f.ret)
                tryStart = freshLabel(); tryEnd = freshLabel()
                handlerStart = freshLabel(); handlerEnd = freshLabel()
                returnLabel = handlerEnd
                mem("membeginframe"); emit("stloc $frameSlot")
                emit("label $tryStart")
            }
            // Validate phi placement and incoming predecessor sets independently of
            // emission, including blocks with no predecessor and duplicate edges.
            val preds = f.blocks.associate { it.name to mutableSetOf<String>() }
            for (block in f.blocks) {
                val term = block.insts.lastOrNull() ?: fail("empty block @${f.name}:${block.name}")
                if (term.op !in listOf("br", "switch", "ret", "unreachable")) err(term, "unsupported terminator")
                if (block.insts.dropLast(1).any { it.op in listOf("br", "switch", "ret", "unreachable") }) err(term, "instruction after terminator")
                for (target in term.labels + term.cases.map { it.second }) {
                    branch(target, term)
                    preds.getValue(target).add(block.name)
                }
            }
            val live = reachableNames()
            for ((b, block) in f.blocks.withIndex()) {
                val phis = block.insts.takeWhile { it.op == "phi" }
                if (block.insts.drop(phis.size).any { it.op == "phi" }) fail("misplaced phi @${f.name}:${block.name}")
                for (phi in phis) {
                    val actual = phi.incoming.map { it.second }
                    if (b == 0 || actual.isEmpty() || actual.size != actual.toSet().size || actual.toSet() != preds.getValue(block.name))
                        err(phi, "phi inputs do not match predecessors")
                }
                // A block nothing can reach is a frontend join left after every path returned or threw.
                // Reachable blocks, including ones that throw, are still lowered.
                if (block.name !in live) continue
                emit("label $b")
                for (i in block.insts) located(i) { generateInst(i, block) }
            }
            if (tryStart != null) {
                emit("label $tryEnd")
                emit("label $handlerStart")
                emit("ldloc $frameSlot"); mem("memendframe")
                emit("endfinally")
                emit("label $handlerEnd")
                returnSlot?.let { emit("ldloc $it") }
                emit("ret")
                emit("finally $tryStart $tryEnd $handlerStart $handlerEnd")
            }
            fun types(ts: List<LType>) = ts.joinToString(",") { ty(it) }.ifEmpty { "-" }
            // Public exports keep the Kotlin name (overloads share it). Everything else is assembly-only
            // and named so it cannot collide with an export: `zk.` is not a Kotlin identifier.
            val cli = cliExport(f.name)
            val vis = if (cli == null) "assembly" else "public"
            val meta = cli ?: "zk.$methodId"
            // Handles are Int64 in metadata. C# cannot disambiguate by return type.
            if (cli != null) noteExport(cli, types(f.params).replace("ptr", "i8"))
            val names = StringBuilder()
            if (source != null) {
                val params = f.paramNames.map { sourceParam(it) }
                // A receiver and a receiver-lambda parameter can both be named this. The CLI name list
                // has to be complete and unique, so a collision keeps the parameters unnamed.
                if (params.isNotEmpty() && params.all { it != null } && params.distinct().size == params.size)
                    params.forEachIndexed { i, n -> names.append("param $i $n\n") }
                val seen = HashSet<String>()
                for ((alloca, slot) in allocations.entries.sortedBy { it.value }) {
                    val n = sourceLocal(alloca) ?: continue
                    // Nested blocks may reuse a Kotlin name. One method-wide scope can show the first slot only.
                    if (!seen.add(n)) continue
                    names.append("local $slot $n\n")
                }
            }
            return "method $methodId $vis $meta ${ty(f.ret)} ${types(f.params)} ${types(locals)}\n$names$code" + "end\n"
        }
    }
}

private val sourceIdent = Regex("[A-Za-z_][A-Za-z0-9_]*")

private fun sourceParam(name: String): String? = when {
    name == "this" -> name
    name.startsWith("a.") && sourceIdent.matches(name.removePrefix("a.")) -> name.removePrefix("a.")
    else -> null
}

/** `%l.<name>.<n>` is a source local. Numbered and synthetic slots stay out of the PDB. */
private fun sourceLocal(name: String): String? {
    val parts = name.split('.')
    if (parts.size != 3 || parts[0] != "l" || parts[2].isEmpty() || !parts[2].all { it.isDigit() }) return null
    return parts[1].takeIf { sourceIdent.matches(it) }
}

private fun hexUtf8(s: String): String =
    s.encodeToByteArray().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
