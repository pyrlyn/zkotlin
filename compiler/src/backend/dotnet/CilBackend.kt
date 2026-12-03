package zkotlin.dotnet

import zkotlin.CompileError
import zkotlin.jvm.*

/**
 * First CLR lane: the shared LLVM program IR, without the native C runtime or collector.
 * Only reachable scalar methods are lowered. Every LLVM SSA value and nonescaping scalar
 * alloca has a CLI local; the evaluation stack is empty at instruction/block boundaries.
 * The textual protocol is an internal CIL instruction stream, not C# source.
 */
class CilBackend(ir: String) {
    private val module = try { IrParser(ir).parse() } catch (e: CompileError) {
        throw CompileError("dotnet: ${e.message}")
    }
    private val methods = linkedMapOf<String, Int>()
    private val lowered = ArrayList<String>()
    private fun fail(message: String): Nothing = throw CompileError("dotnet: $message")
    private fun ty(t: LType): String = when (t) {
        is IntT -> when (t.bits) { 1, 32 -> "i4"; 64 -> "i8"; else -> fail("unsupported integer width ${t.bits}") }
        VoidT -> "void"
        else -> fail("unsupported scalar type $t")
    }
    private fun bits(t: LType): Int = (t as? IntT)?.bits ?: fail("expected integer, got $t")
    private fun same(a: LType, b: LType) = a.toString() == b.toString()
    private fun fn(name: String): LFunc = module.funcs[name]?.takeUnless { it.isDecl }
        ?: fail("no definition for @$name")
    private fun id(name: String): Int = methods.getOrPut(name) { methods.size + 1 }

    fun generate(): String {
        for (name in listOf("k.init.globals", "k.main")) {
            val f = fn(name)
            if (f.ret !== VoidT || f.params.isNotEmpty()) fail("unsupported entry signature @$name")
            id(name)
        }
        // The CLR entry calls the same initializer then source-level main as the native entry.
        // Rust-style argv/leak-check/native cleanup is not part of the scalar CLR ABI.
        lowered += "method 0 Main void - -\ncall ${id("k.init.globals")}\ncall ${id("k.main")}\nret\nend\n"
        var n = 0
        while (n < methods.size) {
            val name = methods.keys.elementAt(n++)
            lowered += Lower(fn(name), methods.getValue(name)).generate()
        }
        return "zkotlin-cil-v1\n" + lowered.joinToString("")
    }

    private inner class Lower(val f: LFunc, val methodId: Int) {
        val code = StringBuilder()
        val locals = ArrayList<LType>()
        val slots = HashMap<String, Int>()
        val allocations = HashMap<String, Int>()
        val args = f.paramNames.withIndex().associate { it.value to it.index }
        val labels = f.blocks.withIndex().associate { it.value.name to it.index }
        private fun err(i: Inst, why: String): Nothing = fail("@${f.name} IR line ${i.line}: $why")
        private fun emit(op: String) { code.append(op).append('\n') }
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
                    else { if (bits(v.t) == 1 && x.v !in 0..1) err(i, "invalid i1"); emit("ldc4 ${x.v.toInt()}") }
                // Null/undef/poison collapse in the LLVM parser, so reject rather than interpret them.
                else -> err(i, "unsupported operand $v")
            }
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
        private fun branch(name: String, i: Inst): Int = labels[name] ?: err(i, "unknown branch target $name")
        private fun printLiteral(v: TV, i: Inst) {
            val e = v.v as? CExpr ?: err(i, "only static string literals supported")
            val name = (e.args.firstOrNull()?.v as? GlobalRef)?.name ?: err(i, "unsupported literal pointer")
            if (e.op != "getelementptr" || e.args.size != 3 || e.args[0].t !== PtrT ||
                (e.args[1].v as? CInt)?.v != 0L || (e.args[2].v as? CInt)?.v != 1L) err(i, "unsupported literal projection")
            val g = module.globals[name] ?: err(i, "unknown literal")
            val s = g.ty as? StructT ?: err(i, "unsupported string layout")
            val a = (g.init as? CAgg)?.elems ?: err(i, "unsupported string initializer")
            val b = (a.getOrNull(1)?.v as? CBytes)?.bytes ?: err(i, "unsupported string bytes")
            val arr = s.fields.getOrNull(1) as? ArrayT ?: err(i, "unsupported string array")
            // Native string literals carry a mutable-header representation with a static refcount.
            // This lane has no global stores; recognize only the compiler's exact literal form.
            if (!name.matches(Regex("\\.s[0-9]+")) || (a.getOrNull(0)?.v as? CInt)?.v != 4611686018427387904L ||
                s.fields.size != 2 || !same(s, e.srcElem ?: VoidT) ||
                !same(s.fields[0], IntT(64)) || !same(arr.elem, IntT(8)) || arr.n != b.size.toLong() ||
                b.isEmpty() || b.last() != 0.toByte() || b.dropLast(1).contains(0.toByte())) err(i, "unsupported literal representation")
            val str = try { b.copyOf(b.size - 1).decodeToString(throwOnInvalidSequence = true) }
                catch (_: Exception) { err(i, "invalid UTF-8 literal") }
            val hex = str.encodeToByteArray().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            emit("ldstr ${hex.ifEmpty { "-" }}")
            emit("printstr")
        }
        private fun call(i: Inst) {
            val name = (i.callee as? GlobalRef)?.name ?: err(i, "indirect call unsupported")
            when (name) {
                "rt_print_str" -> { if (i.ops.size != 1 || i.ty !== VoidT || i.ops[0].t !== PtrT) err(i, "bad print signature"); printLiteral(i.ops[0], i) }
                "rt_print_i64" -> { if (i.ops.size != 1 || !same(i.ops[0].t, IntT(64)) || i.ty !== VoidT) err(i, "bad print signature"); load(i.ops[0], i); emit("printi8") }
                "rt_newline" -> { if (i.ops.isNotEmpty() || i.ty !== VoidT) err(i, "bad newline signature"); emit("newline") }
                else -> {
                    val callee = fn(name)
                    if (!name.startsWith("k.") || callee.varargs || callee.params.size != i.ops.size ||
                        !same(callee.ret, i.ty) || !callee.params.zip(i.ops).all { same(it.first, it.second.t) })
                        err(i, "unsupported call @$name")
                    i.ops.forEach { load(it, i) }
                    emit("call ${id(name)}")
                }
            }
            if (i.ty !== VoidT) save(i)
        }
        private fun generateInst(i: Inst) {
            when (i.op) {
                "alloca" -> Unit // direct scalar local already allocated
                "store" -> {
                    val v = i.ops[0]; val a = address(i.ops[1], v.t, i); load(v, i); emit("stloc $a")
                }
                "load" -> { emit("ldloc ${address(i.ops[0], i.ty, i)}"); save(i) }
                "add", "sub", "mul", "and", "or", "xor" -> {
                    if (bits(i.ty) == 1 && i.op !in listOf("and", "or", "xor")) err(i, "unsupported i1 arithmetic")
                    i.ops.forEach { load(it, i) }; emit(i.op); save(i)
                }
                "icmp" -> {
                    i.ops.forEach { load(it, i) }
                    val op = when (i.pred) {
                        "eq", "ne" -> "ceq"
                        "slt", "sge" -> "clt"
                        "sgt", "sle" -> "cgt"
                        "ult", "uge" -> "clt_un"
                        "ugt", "ule" -> "cgt_un"
                        else -> err(i, "unsupported icmp ${i.pred}")
                    }
                    if (bits(i.ops[0].t) == 1 && i.pred.startsWith("s")) err(i, "signed i1 comparison unsupported")
                    emit(op)
                    if (i.pred in listOf("ne", "sge", "sle", "uge", "ule")) { emit("ldc4 0"); emit("ceq") }
                    save(i)
                }
                "sext", "zext", "trunc" -> {
                    val src = bits(i.ops[0].t); val dst = bits(i.ty); ty(i.ops[0].t); ty(i.ty)
                    if (i.op == "trunc" && src <= dst || i.op != "trunc" && src >= dst) err(i, "invalid integer cast")
                    load(i.ops[0], i)
                    if (dst == 64) emit(if (i.op == "zext") "conv_u8" else "conv_i8")
                    else if (src == 64) emit("conv_i4")
                    if (src == 1 && i.op == "sext") emit("neg")
                    if (dst == 1) { emit("ldc4 1"); emit("and") }
                    save(i)
                }
                "call" -> call(i)
                "br" -> if (i.ops.isEmpty()) emit("br ${branch(i.labels.single(), i)}")
                    else { if (bits(i.ops[0].t) != 1) err(i, "branch condition is not i1"); load(i.ops[0], i); emit("brtrue ${branch(i.labels[0], i)}"); emit("br ${branch(i.labels[1], i)}") }
                "ret" -> { if (i.ops.isEmpty()) { if (f.ret !== VoidT) err(i, "missing return") }
                    else { if (!same(i.ops[0].t, f.ret)) err(i, "wrong return type"); load(i.ops[0], i) }; emit("ret") }
                else -> err(i, "unsupported instruction '${i.op}'")
            }
        }
        fun generate(): String {
            if (f.varargs || f.params.any { ty(it) == "void" }) fail("unsupported signature @${f.name}")
            ty(f.ret)
            for ((b, block) in f.blocks.withIndex()) for (i in block.insts) {
                val r = i.res ?: continue
                if (i.op == "alloca") {
                    if (b != 0 || i.ops.isNotEmpty()) err(i, "dynamic/non-entry alloca unsupported")
                    allocations[r] = local(i.srcElem ?: err(i, "missing alloca type"))
                } else slots[r] = local(i.ty)
            }
            for ((b, block) in f.blocks.withIndex()) {
                emit("label $b")
                for (i in block.insts) generateInst(i)
                if (block.insts.lastOrNull()?.op !in listOf("br", "ret")) fail("unterminated block @${f.name}:${block.name}")
            }
            fun types(ts: List<LType>) = ts.joinToString(",") { ty(it) }.ifEmpty { "-" }
            // Numeric generated private method identifiers avoid collisions/escaping in the wire protocol.
            return "method $methodId k$methodId ${ty(f.ret)} ${types(f.params)} ${types(locals)}\n$code" + "end\n"
        }
    }
}
