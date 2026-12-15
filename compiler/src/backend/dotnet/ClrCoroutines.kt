package zkotlin.dotnet

import zkotlin.CompileError
import zkotlin.jvm.*

/**
 * Presplit LLVM coroutines become explicit heap frames before CIL lowering.
 *
 * The frontend still emits `llvm.coro.*` (see NativeBackend.genCoroutine). This pass does not run
 * LLVM's CoroSplit and it does not build a `System.Threading.Tasks.Task`. A coroutine handle is a
 * logical heap allocation: id, resume state, done flag, the arguments, alloca slots, and scalar
 * values live across a suspend. `k.coro.resume` runs the body until the next suspend and returns.
 * The caller, the single-threaded kotlinx scheduler, decides what runs next. Destroy frees the
 * frame. Cancellation still resumes the coroutine so its own `catch` / `finally` run; this pass
 * does not map that to a CLR exception filter.
 *
 * The frame is not a tracing-GC root table. Handles in it are ordinary logical pointers, and the
 * frontend's retain and release calls still run when the body does.
 */
internal fun lowerClrCoroutines(module: LModule): Set<String> {
    // resume/done/destroy are calls on a handle. Only id/begin/suspend mark the coroutine function itself.
    val coros = module.funcs.values.filter { f ->
        f.blocks.any { b -> b.insts.any { coroIntrinsic(it) in setOf("id", "begin", "suspend") } }
    }
    if (coros.isEmpty()) return emptySet()
    val resumes = ArrayList<LFunc>()
    val sizes = LinkedHashMap<String, Long>()
    coros.forEachIndexed { index, f ->
        val built = splitCoroutine(f, index + 1)
        resumes += built.resume
        sizes[f.name] = built.size
    }
    for (f in module.funcs.values) for (b in f.blocks) for (i in b.insts) rewriteCoroCall(i)
    val panic = panicString(module)
    resumes.forEach { module.funcs[it.name] = it }
    module.funcs["k.coro.resume"] = dispatcher("k.coro.resume", coros.indices.map { it + 1 }, panic) { id ->
        call(null, VoidT, "k.coro.r.$id", listOf(TV(PtrT, Local("zk.frame"))))
    }
    module.funcs["k.coro.destroy"] = dispatcher("k.coro.destroy", coros.indices.map { it + 1 }, panic) { id ->
        call(null, VoidT, "rt_free", listOf(TV(PtrT, Local("zk.frame")), TV(IntT(64), CInt(sizes.getValue(coros[id - 1].name)))))
    }
    module.funcs["k.coro.done"] = doneFunction()
    return coros.map { it.name }.toSet()
}

private class Split(val resume: LFunc, val size: Long)

private fun splitCoroutine(f: LFunc, id: Int): Split {
    val suspends = ArrayList<Suspend>()
    for (b in f.blocks) {
        val calls = b.insts.filter { coroIntrinsic(it) == "suspend" }
        if (calls.isEmpty()) continue
        if (calls.size != 1) fail(f, "more than one suspend in block ${b.name}")
        val call = calls.single()
        val term = b.insts.lastOrNull() ?: fail(f, "suspend without a switch")
        if (term.op != "switch" || (term.ops.singleOrNull()?.v as? Local)?.name != call.res)
            fail(f, "suspend in block ${b.name} is not switched")
        val cont = term.cases.firstOrNull { it.first == 0L }?.second ?: fail(f, "suspend in ${b.name} has no resume edge")
        val final = (call.ops.getOrNull(1)?.v as? CInt)?.v == 1L
        suspends += Suspend(b, call, final, cont)
    }
    if (suspends.isEmpty()) fail(f, "coroutine intrinsic without a suspend")
    val initial = suspends.firstOrNull { s -> s.block.insts.any { coroIntrinsic(it) == "id" } }
        ?: fail(f, "missing initial suspend")
    if (initial.final) fail(f, "initial suspend is final")
    val dropped = HashSet<String>()
    dropped += initial.block.name
    f.blocks.firstOrNull { b -> b.insts.any { coroIntrinsic(it) == "free" } }?.let { dropped += it.name }
    f.blocks.firstOrNull { b -> b.insts.any { coroIntrinsic(it) == "end" } }?.let { dropped += it.name }
    val states = LinkedHashMap<String, Long>()
    states[initial.cont] = 0L
    var next = 1L
    for (s in suspends) if (!s.final && s !== initial) states.getOrPut(s.cont) { next++ }
    val allocas = f.blocks.flatMap { it.insts }.filter { it.op == "alloca" }
    if (allocas.any { it.ops.isNotEmpty() || it.res == null || it.srcElem == null }) fail(f, "dynamic alloca in a coroutine")
    var offset = HEADER
    val paramAt = LinkedHashMap<String, Long>()
    for ((i, name) in f.paramNames.withIndex()) {
        offset = alignUp(offset, 8)
        paramAt[name] = offset
        offset += alignUp(slotBytes(f.params[i]), 8)
    }
    val allocaAt = LinkedHashMap<String, Long>()
    for (a in allocas) {
        offset = alignUp(offset, 8)
        allocaAt[a.res!!] = offset
        offset += alignUp(slotBytes(a.srcElem!!), 8)
    }
    val kept = ArrayList<Block>()
    val entryName = initial.cont
    val entry = Block(entryName)
    val prelude = initial.block.insts.filter { keepPrelude(it) }
    // The initial block's stores run once, when resume enters the body. Allocas live in the frame.
    val copied = LinkedHashMap<String, Block>()
    for (b in f.blocks) {
        if (b.name in dropped) continue
        val nb = if (b.name == entryName) entry else Block(b.name)
        val sus = suspends.firstOrNull { it.block === b }
        val body = ArrayList<Inst>()
        for (i in b.insts) {
            if (i.op == "alloca" || i === sus?.call) continue
            if (sus != null && i === b.insts.last()) continue
            if (droppedCall(i)) continue
            rewriteCoroCall(i)
            body += i
        }
        val phis = body.takeWhile { it.op == "phi" }
        nb.insts += phis
        if (b.name == entryName) nb.insts += prelude
        nb.insts += body.drop(phis.size)
        if (sus != null) {
            if (sus.final) {
                nb.insts += store(IntT(64), CInt(1), Local("zk.done"))
                nb.insts += store(IntT(64), CInt(-1), Local("zk.state"))
            } else {
                nb.insts += store(IntT(64), CInt(states.getValue(sus.cont)), Local("zk.state"))
            }
            nb.insts += Inst(null, "ret").also { it.line = 1 }
        }
        if (nb.insts.isEmpty() || nb.insts.last().op !in listOf("br", "switch", "ret", "unreachable"))
            fail(f, "coroutine block ${b.name} has no terminator after the split")
        copied[b.name] = nb
        if (b.name != entryName) kept += nb
    }
    if (entry.insts.isEmpty()) fail(f, "coroutine body is empty")
    for ((label, _) in states) if (label !in copied) fail(f, "resume state %$label is missing")
    for (b in copied.values) {
        val term = b.insts.last()
        for (target in term.labels + term.cases.map { it.second })
            if (target !in copied) fail(f, "block %${b.name} still branches to %$target")
    }
    // Values used in a block other than the one that defined them are stored into the frame.
    // The resume prologue redefines arguments and alloca addresses on every entry, so those names
    // stay in CLI locals. Everything else would die at the suspend `ret`.
    val defBlock = HashMap<String, String>()
    for ((name, _) in paramAt) defBlock[name] = PROLOGUE
    for ((name, _) in allocaAt) defBlock[name] = PROLOGUE
    for ((bn, b) in copied) for (i in b.insts) i.res?.let { defBlock[it] = bn }
    val uses = HashMap<String, MutableSet<String>>()
    fun recordUses(names: Set<String>, block: String) {
        for (n in names) if (defBlock[n] != null && defBlock[n] != block)
            uses.getOrPut(n) { HashSet() }.add(block)
    }
    val phisOnEdges = ArrayList<Inst>()
    for ((bn, b) in copied) for (i in b.insts) {
        if (i.op == "phi") {
            // CIL copies incoming values in the predecessor, not in the destination block.
            phisOnEdges += i
            for ((value, from) in i.incoming) {
                if (from in copied) recordUses(HashSet<String>().also { eachLocal(value, it) }, from)
            }
        } else {
            val names = HashSet<String>()
            i.ops.forEach { eachLocal(it.v, names) }
            i.callee?.let { eachLocal(it, names) }
            recordUses(names, bn)
        }
    }
    val spillAt = LinkedHashMap<String, Long>()
    val spillTy = HashMap<String, LType>()
    for ((name, _) in uses) {
        if (defBlock[name] == PROLOGUE) continue
        val ty = typeOf(copied, name) ?: fail(f, "spilled value %$name has no type")
        offset = alignUp(offset, 8)
        spillAt[name] = offset
        spillTy[name] = ty
        offset += alignUp(slotBytes(ty), 8)
    }
    val reloadsByBlock = HashMap<String, Map<String, String>>()
    for ((bn, b) in copied) if (spillAt.keys.any { defBlock[it] != bn && uses[it]?.contains(bn) == true }) {
        val phis = b.insts.takeWhile { it.op == "phi" }
        val rest = b.insts.drop(phis.size).toList()
        val map = LinkedHashMap<String, String>()
        b.insts.clear()
        b.insts += phis
        for ((name, users) in uses) {
            if (bn !in users || defBlock[name] == PROLOGUE) continue
            val fresh = "zk.ld.$bn.$name"
            map[name] = fresh
            b.insts += load(fresh, spillTy.getValue(name), Local("zk.slot.$name"))
        }
        reloadsByBlock[bn] = map
        for (i in rest) {
            if (map.isNotEmpty()) replaceLocals(i, map)
            b.insts += i
            val res = i.res
            if (res != null && res in spillAt) b.insts += store(spillTy.getValue(res), Local(res), Local("zk.slot.$res"))
        }
        for (phi in phis) {
            val res = phi.res
            if (res != null && res in spillAt)
                b.insts.add(phis.size, store(spillTy.getValue(res), Local(res), Local("zk.slot.$res")))
        }
    } else {
        val phis = b.insts.takeWhile { it.op == "phi" }
        val extra = ArrayList<Inst>()
        for (phi in phis) {
            val res = phi.res
            if (res != null && res in spillAt)
                extra += store(spillTy.getValue(res), Local(res), Local("zk.slot.$res"))
        }
        if (extra.isNotEmpty()) b.insts.addAll(phis.size, extra)
        val rest = b.insts.drop(phis.size + extra.size).toList()
        // Stores of instruction results must follow the instruction, and must not split the phi group.
        if (rest.any { it.res in spillAt }) {
            b.insts.subList(phis.size + extra.size, b.insts.size).clear()
            for (i in rest) {
                b.insts += i
                val res = i.res
                if (res != null && res in spillAt)
                    b.insts += store(spillTy.getValue(res), Local(res), Local("zk.slot.$res"))
            }
        }
    }
    for (phi in phisOnEdges) for (n in phi.incoming.indices) {
        val (value, from) = phi.incoming[n]
        val reloads = reloadsByBlock[from] ?: continue
        phi.incoming[n] = replaceLocalValue(value, reloads) to from
    }
    val size = offset
    val prologue = Block(PROLOGUE)
    prologue.insts += gep("zk.state", "zk.frame", OFF_STATE)
    prologue.insts += gep("zk.done", "zk.frame", OFF_DONE)
    for ((name, at) in paramAt) {
        prologue.insts += gep("zk.arg.$name", "zk.frame", at)
        prologue.insts += load(name, f.params[f.paramNames.indexOf(name)], Local("zk.arg.$name"))
    }
    for ((name, at) in allocaAt) prologue.insts += gep(name, "zk.frame", at)
    for ((name, at) in spillAt) prologue.insts += gep("zk.slot.$name", "zk.frame", at)
    val state = load("zk.cur", IntT(64), Local("zk.state"))
    prologue.insts += state
    val sw = Inst(null, "switch")
    sw.line = 1
    sw.ty = IntT(64)
    sw.ops += TV(IntT(64), Local("zk.cur"))
    sw.labels += "zk.bad"
    for ((label, n) in states) sw.cases += n to label
    prologue.insts += sw
    val bad = Block("zk.bad")
    bad.insts += call(null, VoidT, "rt_panic", listOf(TV(PtrT, panicGep())))
    bad.insts += Inst(null, "unreachable").also { it.line = 1 }
    val resume = LFunc("k.coro.r.$id", VoidT, listOf(PtrT), listOf("zk.frame"), false)
    resume.blocks += prologue
    resume.blocks += entry
    resume.blocks += kept
    resume.blocks += bad
    f.blocks.clear()
    f.blocks += initBlock(f, id, size, paramAt)
    return Split(resume, size)
}

private class Suspend(val block: Block, val call: Inst, val final: Boolean, val cont: String)

private fun initBlock(f: LFunc, id: Int, size: Long, paramAt: Map<String, Long>): Block {
    val b = Block("zk.init")
    b.insts += call("zk.mem", PtrT, "rt_alloc", listOf(TV(IntT(64), CInt(size))))
    b.insts += store(IntT(64), CInt(id.toLong()), Local("zk.mem"))
    b.insts += gep("zk.st", "zk.mem", OFF_STATE)
    b.insts += store(IntT(64), CInt(0), Local("zk.st"))
    b.insts += gep("zk.dn", "zk.mem", OFF_DONE)
    b.insts += store(IntT(64), CInt(0), Local("zk.dn"))
    for ((name, at) in paramAt) {
        val pty = f.params[f.paramNames.indexOf(name)]
        b.insts += gep("zk.p.$name", "zk.mem", at)
        b.insts += store(pty, Local(name), Local("zk.p.$name"))
    }
    val ret = Inst(null, "ret")
    ret.line = 1
    ret.ops += TV(PtrT, Local("zk.mem"))
    b.insts += ret
    return b
}

private fun dispatcher(name: String, ids: List<Int>, panic: TV, arm: (Int) -> Inst): LFunc {
    val f = LFunc(name, VoidT, listOf(PtrT), listOf("zk.frame"), false)
    val entry = Block("zk.d")
    entry.insts += load("zk.id", IntT(64), Local("zk.frame"))
    val sw = Inst(null, "switch")
    sw.line = 1
    sw.ops += TV(IntT(64), Local("zk.id"))
    sw.labels += "zk.bad"
    for (id in ids) sw.cases += id.toLong() to "zk.c$id"
    entry.insts += sw
    f.blocks += entry
    for (id in ids) {
        val b = Block("zk.c$id")
        b.insts += arm(id)
        b.insts += Inst(null, "ret").also { it.line = 1 }
        f.blocks += b
    }
    val bad = Block("zk.bad")
    bad.insts += call(null, VoidT, "rt_panic", listOf(panic))
    bad.insts += Inst(null, "unreachable").also { it.line = 1 }
    f.blocks += bad
    return f
}

private fun doneFunction(): LFunc {
    val f = LFunc("k.coro.done", IntT(1), listOf(PtrT), listOf("zk.frame"), false)
    val b = Block("zk.d")
    b.insts += gep("zk.done", "zk.frame", OFF_DONE)
    b.insts += load("zk.v", IntT(64), Local("zk.done"))
    val cmp = Inst("zk.b", "icmp")
    cmp.line = 1
    cmp.pred = "ne"
    cmp.ty = IntT(1)
    cmp.ops += TV(IntT(64), Local("zk.v"))
    cmp.ops += TV(IntT(64), CInt(0))
    b.insts += cmp
    val ret = Inst(null, "ret")
    ret.line = 1
    ret.ops += TV(IntT(1), Local("zk.b"))
    b.insts += ret
    f.blocks += b
    return f
}

private fun keepPrelude(i: Inst): Boolean = i.op != "alloca" && i.op != "switch" && coroIntrinsic(i) == null && !droppedCall(i)

private fun droppedCall(i: Inst): Boolean {
    val name = (i.callee as? GlobalRef)?.name ?: return false
    return name == "malloc" || name == "free" || name.startsWith("llvm.coro.size")
}

private fun coroIntrinsic(i: Inst): String? {
    val name = (i.callee as? GlobalRef)?.name ?: return null
    return when {
        name == "llvm.coro.id" -> "id"
        name == "llvm.coro.suspend" -> "suspend"
        name == "llvm.coro.free" -> "free"
        name == "llvm.coro.end" -> "end"
        name == "llvm.coro.begin" -> "begin"
        name.startsWith("llvm.coro.") -> "other"
        else -> null
    }
}

private fun rewriteCoroCall(i: Inst) {
    val name = (i.callee as? GlobalRef)?.name ?: return
    val mapped = when (name) {
        "llvm.coro.resume" -> "k.coro.resume"
        "llvm.coro.destroy" -> "k.coro.destroy"
        "llvm.coro.done" -> "k.coro.done"
        else -> return
    }
    i.callee = GlobalRef(mapped)
}

private fun typeOf(blocks: Map<String, Block>, name: String): LType? {
    for (b in blocks.values) for (i in b.insts) if (i.res == name) return i.ty
    return null
}

private fun eachLocal(v: LValue, out: MutableSet<String>) {
    when (v) {
        is Local -> out.add(v.name)
        is CExpr -> v.args.forEach { eachLocal(it.v, out) }
        is CAgg -> v.elems.forEach { eachLocal(it.v, out) }
        else -> Unit
    }
}

private fun replaceLocalValue(v: LValue, map: Map<String, String>): LValue = when (v) {
    is Local -> map[v.name]?.let { Local(it) } ?: v
    is CExpr -> CExpr(v.op, v.args.map { TV(it.t, replaceLocalValue(it.v, map)) }, v.to, v.srcElem, v.pred)
    is CAgg -> CAgg(v.elems.map { TV(it.t, replaceLocalValue(it.v, map)) })
    else -> v
}

private fun replaceLocals(i: Inst, map: Map<String, String>) {
    for (n in i.ops.indices) i.ops[n] = TV(i.ops[n].t, replaceLocalValue(i.ops[n].v, map))
    i.callee = i.callee?.let { replaceLocalValue(it, map) }
}

private fun slotBytes(t: LType): Long = when (val r = t.r()) {
    is IntT, PtrT, FloatT, DoubleT -> sizeOf(r)
    is ArrayT, is StructT -> sizeOf(r)
    else -> throw CompileError("dotnet: coroutine frame cannot store $t")
}

private fun gep(res: String, base: String, offset: Long): Inst {
    val i = Inst(res, "getelementptr")
    i.line = 1
    i.ty = PtrT
    i.srcElem = IntT(8)
    i.ops += TV(PtrT, Local(base))
    i.ops += TV(IntT(64), CInt(offset))
    return i
}

private fun load(res: String, ty: LType, ptr: LValue): Inst {
    val i = Inst(res, "load")
    i.line = 1
    i.ty = ty
    i.ops += TV(PtrT, ptr)
    return i
}

private fun store(ty: LType, value: LValue, ptr: LValue): Inst {
    val i = Inst(null, "store")
    i.line = 1
    i.ops += TV(ty, value)
    i.ops += TV(PtrT, ptr)
    return i
}

private fun call(res: String?, ret: LType, name: String, args: List<TV>): Inst {
    val i = Inst(res, "call")
    i.line = 1
    i.ty = ret
    i.callee = GlobalRef(name)
    i.fnTy = FuncT(ret, args.map { it.t }, false)
    i.ops += args
    return i
}

private fun panicGep(): CExpr {
    val bytes = "bad coroutine\u0000".encodeToByteArray()
    val arr = ArrayT(bytes.size.toLong(), IntT(8))
    val st = StructT(listOf(IntT(64), arr), false)
    return CExpr("getelementptr", listOf(
        TV(PtrT, GlobalRef(PANIC_GLOBAL)),
        TV(IntT(64), CInt(0)),
        TV(IntT(32), CInt(1))
    ), srcElem = st)
}

private fun panicString(module: LModule): TV {
    if (module.globals[PANIC_GLOBAL] != null) throw CompileError("dotnet: coroutine panic string name collision")
    val bytes = "bad coroutine\u0000".encodeToByteArray()
    val arr = ArrayT(bytes.size.toLong(), IntT(8))
    val st = StructT(listOf(IntT(64), arr), false)
    val init = CAgg(listOf(
        TV(IntT(64), CInt(4611686018427387904L)),
        TV(arr, CBytes(bytes))
    ))
    module.globals[PANIC_GLOBAL] = LGlobal(PANIC_GLOBAL, st, init, false, 8)
    return TV(PtrT, panicGep())
}

private fun fail(f: LFunc, why: String): Nothing = throw CompileError("dotnet: coroutine @${f.name}: $why")

private const val PROLOGUE = "zk.enter"
private const val OFF_STATE = 8L
private const val OFF_DONE = 16L
private const val HEADER = 24L
private const val PANIC_GLOBAL = ".s900001"
