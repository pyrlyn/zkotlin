// Terminal managed projection of the existing frontend's named errors.
// Source catch selection/cleanup remains the explicit frontend control-flow
// contract; this helper is only for errors leaving that contract.
using System;
using System.Text;

namespace ZKotlin.Runtime;

public sealed partial class LogicalMemory
{
    string? ExceptionMessage(long message) => message == 0 ? null : Encoding.UTF8.GetString(CString(message));

    public void ThrowKnown(string cls, long message)
    {
        string? text = ExceptionMessage(message);
        throw cls switch {
            "java.lang.Throwable" or "kotlin.Throwable" or "java.lang.Exception" or "java.lang.RuntimeException" or "java.lang.Error" => new Exception(text),
            "java.lang.AssertionError" => new Exception(text),
            "java.lang.IllegalStateException" or "java.lang.ConcurrentModificationException" or "java.util.NoSuchElementException" or
                "java.lang.UninitializedPropertyAccessException" or "kotlin.UninitializedPropertyAccessException" => new InvalidOperationException(text),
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

    public void Panic(long message) => throw new InvalidOperationException(ExceptionMessage(message));
    public static void BadStep(long step) =>
        throw new ArgumentException(FormattableString.Invariant($"Step must be positive, was: {step}."));
}

public static partial class Memory
{
    public static void ThrowKnown(string cls, long message) => State.ThrowKnown(cls, message);
    public static void Panic(long message) => State.Panic(message);
    public static void BadStep(long step) => LogicalMemory.BadStep(step);
}
