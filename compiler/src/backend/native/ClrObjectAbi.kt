package zkotlin

import zkotlin.jvm.DoubleT
import zkotlin.jvm.FloatT
import zkotlin.jvm.IntT
import zkotlin.jvm.PtrT
import zkotlin.jvm.StructT
import zkotlin.jvm.sizeOf

/**
 * Dotnet class identity. Native objects keep a vtable pointer in the second header word.
 * With [CompilationContext.clrObjects] that word is a class id and a virtual call is a
 * direct call chosen by comparing the id. Ids start at [ID_BASE] so they do not overlap
 * prelude exception ids. Layout uses the same 64-bit struct rules as the CLR lowerer.
 */
object ClrObj {
    const val WORD_BITS = 64
    const val WORD_BYTES = WORD_BITS / 8
    const val HEADER_WORDS = 2
    /** Byte offset of the class id (the second header word). */
    const val OFF_ID = WORD_BYTES.toLong()
    /** First id handed to a user or prelude class. Exception records use 1..18. */
    const val ID_BASE = 64L
    /** Immortal nullable Unit, outside both exception and class id ranges. */
    const val UNIT_ID = ID_BASE - 1L
    const val PANIC_DISPATCH = "bad class dispatch"
    const val PANIC_RELEASE = "bad class release"
}

internal fun NativeBackend.assignClrIds() {
    clrIds.clear()
    classes.keys.filter { it !in ClrExc.ids }.sorted().forEachIndexed { i, name ->
        clrIds[name] = ClrObj.ID_BASE + i
    }
}

internal fun NativeBackend.clrObjectId(name: String): Long =
    clrIds[name] ?: fail("dotnet class $name has no id")

internal fun clrLlvmType(llvm: String): zkotlin.jvm.LType = when (llvm) {
    "ptr" -> PtrT
    "float" -> FloatT
    "double" -> DoubleT
    else -> {
        if (!llvm.startsWith("i")) throw CompileError("dotnet class field type $llvm is not supported")
        IntT(llvm.removePrefix("i").toInt())
    }
}

/** Bytes of a class record: refcount, class id, then fields, with the CLR struct alignment. */
internal fun clrObjectSize(c: ClassInfo): Long {
    val fields = List(ClrObj.HEADER_WORDS) { IntT(ClrObj.WORD_BITS) } + c.fields.map { clrLlvmType(it.second.llvm) }
    return sizeOf(StructT(fields, false))
}

/** Integer or floating zero that the CLR lowerer accepts (not `zeroinitializer`). */
internal fun clrZero(llvm: String): String = when (llvm) {
    "float", "double" -> "0.0"
    else -> if (llvm.startsWith("i")) "0" else throw CompileError("dotnet class field type $llvm is not supported")
}
