// Standard Kotlin exceptions as checked logical records, plus the terminal
// projection used when a record leaves the program. Source catch selection
// stays in the frontend CFG (@rt_exc). This file does not install a CLI catch
// handler, so a host runtime failure is not a Kotlin catch.
//
// Record layout is four little-endian 64-bit words. Ids and offsets match
// compiler/src/backend/native/ClrExceptionAbi.kt.
using System;
using System.Buffers.Binary;
using System.Text;

namespace ZKotlin.Runtime;

public sealed partial class LogicalMemory
{
    public const int ExcWord = 8;
    public const int ExcRc = 0;
    public const int ExcClass = ExcWord;
    public const int ExcMessage = ExcWord * 2;
    public const int ExcCause = ExcWord * 3;
    public const int ExcBytes = ExcWord * 4;

    public const int ExcThrowable = 1;
    public const int ExcException = 2;
    public const int ExcError = 3;
    public const int ExcRuntime = 4;
    public const int ExcIllegalState = 5;
    public const int ExcIllegalArgument = 6;
    public const int ExcUnsupported = 7;
    public const int ExcArithmetic = 8;
    public const int ExcIndex = 9;
    public const int ExcArrayIndex = 10;
    public const int ExcNoSuch = 11;
    public const int ExcUninitialized = 12;
    public const int ExcNullPointer = 13;
    public const int ExcClassCast = 14;
    public const int ExcNumberFormat = 15;
    public const int ExcConcurrent = 16;
    public const int ExcAssertion = 17;
    public const int ExcNotImplemented = 18;
    public const int ExcCancellation = 19;
    public const int ExcTimeoutCancellation = 20;
    public const int ExcFlowAbort = 21;
    public const int ExcClosedReceive = 22;
    public const int ExcOwner = ExcWord * 4;
    public const int ExcFlowBytes = ExcWord * 5;
    public const int ExcCount = ExcClosedReceive;

    static readonly int[] ExcParent = new int[ExcCount + 1];
    static readonly string?[] ExcNames = new string?[ExcCount + 1];

    static LogicalMemory()
    {
        ExcParent[ExcException] = ExcThrowable;
        ExcParent[ExcError] = ExcThrowable;
        ExcParent[ExcRuntime] = ExcException;
        ExcParent[ExcIllegalState] = ExcRuntime;
        ExcParent[ExcIllegalArgument] = ExcRuntime;
        ExcParent[ExcUnsupported] = ExcRuntime;
        ExcParent[ExcArithmetic] = ExcRuntime;
        ExcParent[ExcIndex] = ExcRuntime;
        ExcParent[ExcArrayIndex] = ExcIndex;
        ExcParent[ExcNoSuch] = ExcRuntime;
        ExcParent[ExcUninitialized] = ExcRuntime;
        ExcParent[ExcNullPointer] = ExcRuntime;
        ExcParent[ExcClassCast] = ExcRuntime;
        ExcParent[ExcNumberFormat] = ExcIllegalArgument;
        ExcParent[ExcConcurrent] = ExcRuntime;
        ExcParent[ExcAssertion] = ExcError;
        ExcParent[ExcNotImplemented] = ExcError;
        ExcParent[ExcCancellation] = ExcIllegalState;
        ExcParent[ExcTimeoutCancellation] = ExcCancellation;
        ExcParent[ExcFlowAbort] = ExcCancellation;
        ExcParent[ExcClosedReceive] = ExcIllegalState;

        ExcNames[ExcThrowable] = "kotlin.Throwable";
        ExcNames[ExcException] = "java.lang.Exception";
        ExcNames[ExcError] = "java.lang.Error";
        ExcNames[ExcRuntime] = "java.lang.RuntimeException";
        ExcNames[ExcIllegalState] = "java.lang.IllegalStateException";
        ExcNames[ExcIllegalArgument] = "java.lang.IllegalArgumentException";
        ExcNames[ExcUnsupported] = "java.lang.UnsupportedOperationException";
        ExcNames[ExcArithmetic] = "java.lang.ArithmeticException";
        ExcNames[ExcIndex] = "java.lang.IndexOutOfBoundsException";
        ExcNames[ExcArrayIndex] = "kotlin.ArrayIndexOutOfBoundsException";
        ExcNames[ExcNoSuch] = "java.util.NoSuchElementException";
        ExcNames[ExcUninitialized] = "java.lang.UninitializedPropertyAccessException";
        ExcNames[ExcNullPointer] = "java.lang.NullPointerException";
        ExcNames[ExcClassCast] = "java.lang.ClassCastException";
        ExcNames[ExcNumberFormat] = "java.lang.NumberFormatException";
        ExcNames[ExcConcurrent] = "java.lang.ConcurrentModificationException";
        ExcNames[ExcAssertion] = "java.lang.AssertionError";
        ExcNames[ExcNotImplemented] = "kotlin.NotImplementedError";
        ExcNames[ExcCancellation] = "kotlin.CancellationException";
        ExcNames[ExcTimeoutCancellation] = "kotlin.TimeoutCancellationException";
        ExcNames[ExcFlowAbort] = "kotlin.KxFlowAbort";
        ExcNames[ExcClosedReceive] = "kotlin.ClosedReceiveChannelException";
    }

    static int ExceptionBytes(long classId) => classId == ExcFlowAbort ? ExcFlowBytes : ExcBytes;

    static bool KnownClass(long classId) => classId >= ExcThrowable && classId <= ExcCount && ExcNames[classId] != null;

    public static bool ExceptionIsA(long actual, long wanted)
    {
        if (!KnownClass(actual) || !KnownClass(wanted)) return false;
        int id = (int)actual;
        int target = (int)wanted;
        while (id != 0)
        {
            if (id == target) return true;
            id = ExcParent[id];
        }
        return false;
    }

    void RequireException(long pointer)
    {
        var allocation = Find(pointer);
        if (Index(pointer) != 0 || allocation.Kind != AllocationKind.Exception)
            throw new InvalidOperationException("logical exception reference has wrong allocation kind or offset");
    }

    void WriteExc(long pointer, int offset, long value) =>
        BinaryPrimitives.WriteInt64LittleEndian(live[Id(pointer)].Bytes.AsSpan(offset, ExcWord), value);

    public long ExceptionFlow(long message, long owner)
    {
        if (owner != 0) RetainPlain(owner);
        try
        {
            long pointer = ExceptionNew(ExcFlowAbort, message, 0);
            WriteExc(pointer, ExcOwner, owner);
            return pointer;
        }
        catch
        {
            if (owner != 0) (Memory.ReleaseObject ?? throw new InvalidOperationException("object releaser is not installed"))(owner);
            throw;
        }
    }

    public long ExceptionNew(long classId, long message, long cause)
    {
        if (!KnownClass(classId)) throw new InvalidOperationException("unsupported logical exception class");
        uint id = New(ExceptionBytes(classId), AllocationKind.Exception);
        try
        {
            if (message != 0) RetainHeader(message);
            try { if (cause != 0) ExceptionRetain(cause); }
            catch { if (message != 0) ReleaseString(message); throw; }
            long pointer = Pointer(id);
            WriteExc(pointer, ExcRc, 1);
            WriteExc(pointer, ExcClass, classId);
            WriteExc(pointer, ExcMessage, message);
            WriteExc(pointer, ExcCause, cause);
            return pointer;
        }
        catch
        {
            live.Remove(id);
            throw;
        }
    }

    public void ExceptionRetain(long pointer)
    {
        if (pointer == 0) return;
        RequireException(pointer);
        long count = ReadI64(Offset(pointer, ExcRc));
        if (count <= 0) throw new InvalidOperationException("invalid logical exception refcount");
        WriteI64(Offset(pointer, ExcRc), checked(count + 1));
    }

    // Walk the cause chain in a loop. A recursive release would grow one CLR
    // frame per link and overflow on a long chain the frontend can build.
    public void ExceptionRelease(long pointer)
    {
        long current = pointer;
        while (current != 0)
        {
            RequireException(current);
            long count = ReadI64(Offset(current, ExcRc));
            if (count <= 0) throw new InvalidOperationException("invalid logical exception refcount");
            if (count != 1)
            {
                WriteI64(Offset(current, ExcRc), count - 1);
                return;
            }
            long classId = ReadI64(Offset(current, ExcClass));
            long message = ReadI64(Offset(current, ExcMessage));
            long cause = ReadI64(Offset(current, ExcCause));
            long owner = classId == ExcFlowAbort ? ReadI64(Offset(current, ExcOwner)) : 0;
            live.Remove(Id(current));
            if (message != 0) ReleaseString(message);
            if (owner != 0) (Memory.ReleaseObject ?? throw new InvalidOperationException("object releaser is not installed"))(owner);
            current = cause;
        }
    }

    string? ExceptionMessage(long message) => message == 0 ? null : Encoding.UTF8.GetString(CString(message));

    public void ThrowText(string cls, string? text)
    {
        throw cls switch {
            "java.lang.Throwable" or "kotlin.Throwable" or "java.lang.Exception" or "java.lang.RuntimeException" or "java.lang.Error" => new Exception(text),
            "java.lang.AssertionError" => new Exception(text),
            "java.lang.IllegalStateException" or "java.lang.ConcurrentModificationException" or "java.util.NoSuchElementException" or
                "java.lang.UninitializedPropertyAccessException" or "kotlin.UninitializedPropertyAccessException" or
                "kotlin.CancellationException" or "kotlin.TimeoutCancellationException" or "kotlin.KxFlowAbort" or
                "kotlin.ClosedReceiveChannelException" => new InvalidOperationException(text),
            "java.lang.IllegalArgumentException" => new ArgumentException(text),
            "java.lang.UnsupportedOperationException" => new NotSupportedException(text),
            "java.lang.ArithmeticException" => new ArithmeticException(text),
            "java.lang.IndexOutOfBoundsException" or "java.lang.ArrayIndexOutOfBoundsException" or "kotlin.ArrayIndexOutOfBoundsException" => new IndexOutOfRangeException(text),
            "java.lang.NullPointerException" => new NullReferenceException(text),
            "java.lang.ClassCastException" => new InvalidCastException(text),
            "java.lang.NumberFormatException" => new FormatException(text),
            "kotlin.NotImplementedError" => new NotImplementedException(text),
            _ => new InvalidOperationException("unsupported logical exception class: " + cls)
        };
    }

    public void ThrowKnown(string cls, long message) => ThrowText(cls, ExceptionMessage(message));

    public void ThrowException(long exception)
    {
        RequireException(exception);
        long classId = ReadI64(Offset(exception, ExcClass));
        long message = ReadI64(Offset(exception, ExcMessage));
        string? text = message == 0 ? null : Encoding.UTF8.GetString(CString(message));
        string? name = KnownClass(classId) ? ExcNames[classId] : null;
        ExceptionRelease(exception);
        if (name == null) throw new InvalidOperationException("unsupported logical exception class");
        ThrowText(name, text);
    }

    public void Panic(long message) => throw new InvalidOperationException(ExceptionMessage(message));
    public void PanicText(string message) => throw new InvalidOperationException(message);
    public static void BadStep(long step) =>
        throw new ArgumentException(FormattableString.Invariant($"Step must be positive, was: {step}."));
}

public static partial class Memory
{
    public static void ThrowKnown(string cls, long message) => State.ThrowKnown(cls, message);
    public static void Panic(long message) => State.Panic(message);
    public static void PanicText(string message) => State.PanicText(message);
    public static void BadStep(long step) => LogicalMemory.BadStep(step);
    public static long ExceptionNew(long classId, long message, long cause) => State.ExceptionNew(classId, message, cause);
    public static long ExceptionFlow(long message, long owner) => State.ExceptionFlow(message, owner);
    public static void ExceptionRetain(long pointer) => State.ExceptionRetain(pointer);
    public static void ExceptionRelease(long pointer) => State.ExceptionRelease(pointer);
    public static int ExceptionIs(long actual, long wanted) => LogicalMemory.ExceptionIsA(actual, wanted) ? 1 : 0;
    public static void ThrowException(long exception) => State.ThrowException(exception);
}
