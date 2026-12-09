package zkotlin

// --memory=arc: automatic reference counting without a collector (runtime: compiler/runtime/arc, contract:
// compiler/docs/arc.md). The ownership rules are the backend's usual ones (NativeRc.kt); this file holds what differs:
// the release path of a class, weak references and handles, and the report of possible reference cycles.

/**
 * Set by the driver for `--memory=arc`. Every class then counts references the plain way (no tracing region, no
 * collector hooks), an object with a control block asks the runtime before it is destroyed, and the classes that
 * can form a cycle are reported ([arcCycles]) instead of being handed to a collector.
 */
var arcMode = false

/** Classes that can form a reference cycle, grouped by cycle. [fields] are the mutable links, as `Class.field`. */
class ArcCycle(val classes: List<String>, val fields: List<String>, val line: Int, val library: Boolean)

/** The possible cycles of the last program compiled under [arcMode]. */
var arcCycles: List<ArcCycle> = emptyList()

/** `--memory=arc --leak-check`: the program registers its class names, so the exit report can name live objects. */
var arcLeakNames = false

/** Classes that got a vtable, in the order they were generated. */
internal val arcVtClasses = ArrayList<String>()

/**
 * Release of a class instance under ARC. The count is the low 32 bits of the header; bit 32 says the object has a
 * control block (a weak reference or a handle exists). The decremented word is always stored: an object kept alive
 * by a handle stays at count zero and may be retained again.
 */
internal const val ARC_REL_DEC = """dec:
  %c = load i64, ptr %p
  %c1 = sub i64 %c, 1
  store i64 %c1, ptr %p
  %cnt = trunc i64 %c1 to i32
  %z = icmp eq i32 %cnt, 0
  br i1 %z, label %zero, label %done
zero:
  call void @relz.%C%(ptr %p)
  br label %done
"""

/** Start of `@relz.C` under ARC: at count zero a non-zero header means a control block, and the runtime decides. */
internal const val ARC_ON_ZERO = """  %h = load i64, ptr %p
  %hascb = icmp ne i64 %h, 0
  br i1 %hascb, label %cb, label %destroy, !prof !1
cb:
  %live = call i32 @zk_arc_on_zero(ptr %p)
  %kept = icmp eq i32 %live, 0
  br i1 %kept, label %keep, label %destroy
keep:
  ret void
destroy:
"""

/** Runtime entry points (compiler/runtime/arc/include/zkarc.h) and the null-tolerant wrappers generated code calls. */
internal const val ARC_PRELUDE = """declare i32 @zk_arc_on_zero(ptr)
declare ptr @zk_arc_weak_new(ptr)
declare ptr @zk_arc_weak_get(ptr)
declare ptr @zk_arc_weak_retain(ptr)
declare void @zk_arc_weak_release(ptr)
declare void @zk_arc_init()
declare void @zk_arc_leak_classes(ptr, i64)
declare ptr @zk_arc_handle_new(ptr)
declare ptr @zk_arc_handle_get(ptr)
declare void @zk_arc_handle_release(ptr)
declare void @zk_arc_drain()

define internal void @rt_weak_retain(ptr %w) {
entry:
  %isnull = icmp eq ptr %w, null
  br i1 %isnull, label %done, label %go
go:
  %r = call ptr @zk_arc_weak_retain(ptr %w)
  br label %done
done:
  ret void
}

define internal void @rt_weak_release(ptr %w) {
entry:
  %isnull = icmp eq ptr %w, null
  br i1 %isnull, label %done, label %go
go:
  call void @zk_arc_weak_release(ptr %w)
  br label %done
done:
  ret void
}

define internal ptr @rt_weak_get(ptr %w) {
entry:
  %isnull = icmp eq ptr %w, null
  br i1 %isnull, label %done, label %go
go:
  %o = call ptr @zk_arc_weak_get(ptr %w)
  br label %done
done:
  %r = phi ptr [ null, %entry ], [ %o, %go ]
  ret ptr %r
}

"""

/** Compiler-known functions the prelude's `WeakReference` and `StableRef` are written with (Prelude.kt, ARC_REFS). */
internal val ARC_BUILTINS = setOf("arcWeakOf", "arcWeakGet", "arcHandleOf", "arcHandleGet", "arcHandleRelease", "arcDrain")

/** Only class instances have a header the runtime can mark: strings, arrays, lists and maps are counted by runtime.c. */
private fun NativeBackend.arcObject(v: Val, what: String): Val {
    if (v.t !is Ty.Cls && v.t !is Ty.Iface) fail("$what of ${v.t} is not supported: only class instances can be referenced this way")
    return v
}

internal fun NativeBackend.genArcBuiltin(n: String, e: CallE): Val {
    if (!arcMode) fail("WeakReference and StableRef need --memory=arc")
    fun arg(): Val = genExpr(e.args.singleOrNull() ?: fail("$n expects one argument"))
    fun typeArg(): Ty = resolve(e.typeArgs.singleOrNull() ?: fail("$n needs one type argument")).also {
        if (it !is Ty.Cls && it !is Ty.Iface) fail("WeakReference and StableRef hold class instances only, not $it")
    }
    return when (n) {
        "arcWeakOf" -> {
            val v = arcObject(arg(), "a weak reference")
            val w = emitT("call ptr @zk_arc_weak_new(ptr ${v.v})")
            releaseIfOwned(v)
            Val(w, Ty.Weak, true)
        }
        "arcWeakGet" -> {
            val t = typeArg()
            val w = arg()
            if (w.t != Ty.Weak) fail("arcWeakGet expects an ArcWeak, found ${w.t}")
            // +1 for the caller, or null once the object is destroyed.
            val r = emitT("call ptr @rt_weak_get(ptr ${w.v})")
            releaseIfOwned(w)
            Val(r, t, true)
        }
        "arcHandleOf" -> {
            val v = arcObject(arg(), "a stable reference")
            val h = emitT("call ptr @zk_arc_handle_new(ptr ${v.v})")
            releaseIfOwned(v)
            Val(h, Ty.RawPtr)
        }
        "arcHandleGet" -> {
            val t = typeArg()
            val h = arg()
            if (h.t != Ty.RawPtr) fail("arcHandleGet expects a CPointer, found ${h.t}")
            // The handle only lends the object: the caller gets its own reference, valid after a dispose.
            val o = emitT("call ptr @zk_arc_handle_get(ptr ${h.v})")
            retain(o, t)
            Val(o, t, true)
        }
        "arcHandleRelease" -> {
            val h = arg()
            if (h.t != Ty.RawPtr) fail("arcHandleRelease expects a CPointer, found ${h.t}")
            emit("call void @zk_arc_handle_release(ptr ${h.v})")
            Val("", Ty.Unit)
        }
        else -> {
            if (e.args.isNotEmpty()) fail("$n expects no arguments")
            emit("call void @zk_arc_drain()")
            Val("", Ty.Unit)
        }
    }
}

/** A closure class is shown as "lambda", a bound reference as "callable reference": their generated names mean nothing to the reader. */
private fun arcShown(cls: String) = if (cls.startsWith("\$Lam")) "lambda" else if (cls.startsWith("\$PRef") || cls.startsWith("\$FRef")) "callable reference" else cls

/**
 * The possible cycles among the [cyclic] classes: classes that reach each other form one cycle. [edges] maps a class
 * to (target class, mutable link, field name); [reach] is its transitive closure.
 */
internal fun arcCycleReport(cyclic: Set<String>, edges: Map<String, List<Triple<String, Boolean, String>>>, reach: Map<String, Set<String>>): List<ArcCycle> {
    val lib = compilationContext.libClasses
    val seen = HashSet<String>()
    val out = ArrayList<ArcCycle>()
    for (a in cyclic.sorted()) {
        // The boxes of `Any` values hold what the program put in them: a cycle through one is the program's own.
        if (a in seen || a.startsWith("AnyBox")) continue
        val group = cyclic.filter { !it.startsWith("AnyBox") && (it == a || (it in reach.getValue(a) && a in reach.getValue(it))) }.sorted()
        seen.addAll(group)
        val fields = group.flatMap { c -> edges[c].orEmpty().filter { (to, mutable, _) -> mutable && to in group }.map { "${arcShown(c)}.${it.third}" } }.distinct()
        if (fields.isEmpty()) continue // cyclic only through a superclass, which is reported itself
        val named = group.filter { !it.startsWith("\$Lam") }
        out.add(ArcCycle(group.map { arcShown(it) }.distinct(), fields, 0, named.isNotEmpty() && named.all { it.substringBefore('$') in lib }))
    }
    return out
}

/**
 * The table `zk_arc_leak_classes` takes: one (vtable, name) pair per class. Names are shared, so every closure
 * class points at one "lambda" and the runtime adds their counts up.
 */
internal fun arcLeakTable(): String {
    val sb = StringBuilder()
    val names = LinkedHashMap<String, String>()
    for (c in arcVtClasses) names.getOrPut(arcShown(c)) {
        val text = arcShown(c)
        val enc = text.encodeToByteArray().joinToString("") { b ->
            val v = b.toInt() and 0xFF
            if (v in 0x30..0x39 || v in 0x41..0x5A || v in 0x61..0x7A) v.toChar().toString() else "\\" + v.toString(16).uppercase().padStart(2, '0')
        }
        val g = "@zk.cn.${names.size}"
        sb.append("$g = private unnamed_addr constant [${text.encodeToByteArray().size + 1} x i8] c\"$enc\\00\"\n")
        g
    }
    sb.append("@zk.leak.classes = internal constant [${arcVtClasses.size} x { ptr, ptr }] [")
    sb.append(arcVtClasses.joinToString(", ") { "{ ptr, ptr } { ptr @vt.$it, ptr ${names[arcShown(it)]} }" })
    sb.append("]\n")
    return sb.toString()
}
