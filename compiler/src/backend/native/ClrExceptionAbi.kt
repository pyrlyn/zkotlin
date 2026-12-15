package zkotlin

/**
 * Dotnet-only standard exception records. Native `compileToIr` leaves [CompilationContext.clrExceptions]
 * false and keeps vtable objects. The dotnet driver opts in. Ids, word size and field offsets are the
 * ABI shared with `compiler/runtime/dotnet/memory/LogicalExceptions.cs`; change both together.
 *
 * Layout is four little-endian 64-bit words, independent of the host pointer width:
 * refcount, class id, owned message handle, owned cause handle.
 * `KxFlowAbort` adds a fifth word, the owned tag. A user-defined Throwable subclass stays rejected.
 */
internal object ClrExc {
    const val WORD = 8L
    const val OFF_RC = 0L
    const val OFF_CLASS = WORD
    const val OFF_MESSAGE = WORD * 2
    const val OFF_CAUSE = WORD * 3
    const val BYTES = WORD * 4

    const val THROWABLE = 1L
    const val EXCEPTION = 2L
    const val ERROR = 3L
    const val RUNTIME = 4L
    const val ILLEGAL_STATE = 5L
    const val ILLEGAL_ARGUMENT = 6L
    const val UNSUPPORTED = 7L
    const val ARITHMETIC = 8L
    const val INDEX = 9L
    const val ARRAY_INDEX = 10L
    const val NO_SUCH = 11L
    const val UNINITIALIZED = 12L
    const val NULL_POINTER = 13L
    const val CLASS_CAST = 14L
    const val NUMBER_FORMAT = 15L
    const val CONCURRENT = 16L
    const val ASSERTION = 17L
    const val NOT_IMPLEMENTED = 18L
    // kotlinx.coroutines. These are compiler-known classes, not user Throwable subclasses.
    const val CANCELLATION = 19L
    const val TIMEOUT_CANCELLATION = 20L
    const val FLOW_ABORT = 21L
    const val CLOSED_RECEIVE = 22L
    // KxFlowAbort keeps the tag that take/first compare with ===. Other records leave this word unused.
    const val OFF_OWNER = WORD * 4
    const val FLOW_BYTES = WORD * 5

    val ids = mapOf(
        "Throwable" to THROWABLE,
        "Exception" to EXCEPTION,
        "Error" to ERROR,
        "RuntimeException" to RUNTIME,
        "IllegalStateException" to ILLEGAL_STATE,
        "IllegalArgumentException" to ILLEGAL_ARGUMENT,
        "UnsupportedOperationException" to UNSUPPORTED,
        "ArithmeticException" to ARITHMETIC,
        "IndexOutOfBoundsException" to INDEX,
        "ArrayIndexOutOfBoundsException" to ARRAY_INDEX,
        "NoSuchElementException" to NO_SUCH,
        "UninitializedPropertyAccessException" to UNINITIALIZED,
        "NullPointerException" to NULL_POINTER,
        "ClassCastException" to CLASS_CAST,
        "NumberFormatException" to NUMBER_FORMAT,
        "ConcurrentModificationException" to CONCURRENT,
        "AssertionError" to ASSERTION,
        "NotImplementedError" to NOT_IMPLEMENTED,
        "CancellationException" to CANCELLATION,
        "TimeoutCancellationException" to TIMEOUT_CANCELLATION,
        "KxFlowAbort" to FLOW_ABORT,
        "ClosedReceiveChannelException" to CLOSED_RECEIVE,
    )

    init {
        // UninitializedPropertyAccessException is declared with the others but is omitted from
        // PRELUDE_EXCEPTIONS (that set only controls omitted constructor arguments).
        check(PRELUDE_EXCEPTIONS.all { it in ids }) { "CLR exception ids must cover the prelude exception set" }
        check(ids.keys.all {
            it in PRELUDE_EXCEPTIONS || it == "UninitializedPropertyAccessException" ||
                it == "CancellationException" || it == "TimeoutCancellationException" || it == "KxFlowAbort" ||
                it == "ClosedReceiveChannelException"
        }) { "CLR exception ids must stay within the known exception classes" }
    }

    const val DECLS = """
declare ptr @rt_exc_new(i64, ptr, ptr)
declare ptr @rt_exc_flow(ptr, ptr)
declare void @rt_exc_retain(ptr)
declare void @rt_exc_release(ptr)
declare i1 @rt_exc_is(i64, i64)
declare void @rt_exc_throw(ptr)

"""
}

internal fun clrExceptionId(name: String): Long =
    ClrExc.ids[name] ?: throw CompileError("dotnet: unsupported exception class $name")

/** `i1` for "the record at [pointer] is [cls] or a subtype". [pointer] is non-null. */
internal fun NativeBackend.clrExceptionIs(pointer: String, cls: String): String {
    val id = emitT("load i64, ptr ${emitT("getelementptr i8, ptr $pointer, i64 ${ClrExc.OFF_CLASS}")}")
    return emitT("call i1 @rt_exc_is(i64 $id, i64 ${clrExceptionId(cls)})")
}
