// UTF-8 C-string compatibility lane for the existing ZKotlin frontend.
// Length/indexing use bytes, hash follows its UTF-16-code-unit contract.
using System;
using System.Buffers.Binary;
using System.Globalization;
using System.IO;
using System.Text;

namespace ZKotlin.Runtime;

public sealed partial class LogicalMemory
{
    const long ImmortalRefcount = 1L << 62;

    public void MarkStringLiteral(long root)
    {
        var a = Find(root);
        if (Index(root) != 0 || a.Kind != AllocationKind.Global || a.Bytes.Length < 9 ||
            BinaryPrimitives.ReadInt64LittleEndian(a.Bytes) != ImmortalRefcount || a.Bytes[^1] != 0)
            throw new InvalidOperationException("invalid logical string literal");
        a.ImmortalString = true;
        a.ReadOnly = true;
    }

    ReadOnlySpan<byte> CString(long pointer)
    {
        var a = Find(pointer);
        uint index = Index(pointer);
        if (index >= a.Bytes.Length) throw new IndexOutOfRangeException("logical C-string offset");
        var rest = a.Bytes.AsSpan((int)index);
        int end = rest.IndexOf((byte)0);
        if (end < 0) throw new InvalidOperationException("logical C string is not terminated inside its allocation");
        return rest[..end];
    }

    long NewString(ReadOnlySpan<byte> bytes)
    {
        if (bytes.Length > Array.MaxLength - 9) throw new OutOfMemoryException("logical string too large");
        uint id = New(9L + bytes.Length, AllocationKind.String);
        var a = live[id];
        BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, 1);
        bytes.CopyTo(a.Bytes.AsSpan(8));
        a.ReadOnly = true;
        return Pointer(id, 8);
    }

    public long StringFromC(long pointer) => pointer == 0 ? 0 : NewString(CString(pointer));

    public void ReleaseString(long pointer)
    {
        if (pointer == 0) return;
        var a = Find(pointer);
        if (Index(pointer) != 8 || !(a.Kind == AllocationKind.String || a.ImmortalString))
            throw new InvalidOperationException("logical string reference has wrong allocation kind or offset");
        if (a.ImmortalString) return;
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid logical string refcount");
        if (count == 1) live.Remove(Id(pointer));
        else BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, count - 1);
    }

    // Inverse of ReleaseString. Immortal literals stay at their fixed count.
    public void RetainString(long pointer)
    {
        if (pointer == 0) throw new InvalidOperationException("logical string retain of null");
        var a = Find(pointer);
        if (Index(pointer) != 8 || !(a.Kind == AllocationKind.String || a.ImmortalString))
            throw new InvalidOperationException("logical string reference has wrong allocation kind or offset");
        if (a.ImmortalString) return;
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid logical string refcount");
        BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, checked(count + 1));
    }

    public long StringLength(long pointer) => CString(pointer).Length;

    public int StringEquals(long a, long b) =>
        a == b || a != 0 && b != 0 && CString(a).SequenceEqual(CString(b)) ? 1 : 0;

    public int StringCompare(long a, long b)
    {
        var x = a == 0 ? ReadOnlySpan<byte>.Empty : CString(a);
        var y = b == 0 ? ReadOnlySpan<byte>.Empty : CString(b);
        int n = Math.Min(x.Length, y.Length);
        for (int i = 0; i < n; ++i)
            if (x[i] != y[i]) return x[i] - y[i];
        return x.Length - y.Length;
    }

    public int CStringCompare(long a, long b)
    {
        // Unlike the Kotlin helper, libc strcmp does not accept null.
        _ = CString(a); _ = CString(b);
        return StringCompare(a, b);
    }

    // The native runtime hashes UTF-16 code units, while its C-string payload
    // is UTF-8. Match its exact byte-decoding loop, including partial bytes.
    public int StringHash(long pointer)
    {
        if (pointer == 0) return 0;
        var bytes = CString(pointer);
        uint h = 0;
        int p = 0;
        while (p < bytes.Length) {
            uint c = bytes[p++];
            if (c >= 0xf0 && p + 2 < bytes.Length) {
                c = ((c & 7) << 18) | ((uint)(bytes[p] & 63) << 12) |
                    ((uint)(bytes[p + 1] & 63) << 6) | (uint)(bytes[p + 2] & 63);
                p += 3;
            } else if (c >= 0xe0 && p + 1 < bytes.Length) {
                c = ((c & 15) << 12) | ((uint)(bytes[p] & 63) << 6) | (uint)(bytes[p + 1] & 63);
                p += 2;
            } else if (c >= 0xc0 && p < bytes.Length) {
                c = ((c & 31) << 6) | (uint)(bytes[p] & 63);
                p++;
            }
            unchecked {
                if (c >= 0x10000) {
                    c -= 0x10000;
                    h = h * 31 + (0xd800 + (c >> 10));
                    h = h * 31 + (0xdc00 + (c & 0x3ff));
                } else h = h * 31 + c;
            }
        }
        return unchecked((int)h);
    }

    static int EncodeChar(int c, Span<byte> bytes)
    {
        if (c < 0 || c > 0xffff) throw new ArgumentOutOfRangeException(nameof(c));
        // 0xDC80..0xDCFF is one byte of a character, as indexing a string gives it.
        if (c < 0x80 || (c & 0xff80) == 0xdc80) { bytes[0] = (byte)c; return 1; }
        if (c < 0x800) {
            bytes[0] = (byte)(0xc0 | c >> 6); bytes[1] = (byte)(0x80 | (c & 63)); return 2;
        }
        // Preserve native UTF-8 byte encoding of a UTF-16 surrogate code unit
        // rather than silently substituting a CLR replacement character.
        bytes[0] = (byte)(0xe0 | c >> 12); bytes[1] = (byte)(0x80 | ((c >> 6) & 63));
        bytes[2] = (byte)(0x80 | (c & 63)); return 3;
    }

    public long BuilderNew()
    {
        uint id = New(8, AllocationKind.Builder);
        var a = live[id];
        try {
            a.Builder = new MemoryStream();
            BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, 1);
            return Pointer(id);
        } catch { live.Remove(id); throw; }
    }

    Allocation BuilderOwner(long pointer)
    {
        var a = Find(pointer);
        if (a.Kind != AllocationKind.Builder || Index(pointer) != 0 || a.Builder == null)
            throw new InvalidOperationException("invalid logical string builder");
        return a;
    }

    public void RetainPlain(long pointer)
    {
        if (pointer == 0) return;
        var a = Find(pointer);
        // Class records are heap allocations whose refcount lives at the base pointer.
        // Lists and builders keep the same plain retain; strings and arrays use the header at offset 8.
        if (Index(pointer) != 0 || a.Kind is not (AllocationKind.Builder or AllocationKind.ScalarList or AllocationKind.StringList
            or AllocationKind.ObjectList or AllocationKind.ListList or AllocationKind.MapList or AllocationKind.Map or AllocationKind.Heap))
            throw new InvalidOperationException("invalid logical plain reference");
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid logical plain refcount");
        BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, checked(count + 1));
    }

    public void BuilderRelease(long pointer)
    {
        if (pointer == 0) return;
        var a = BuilderOwner(pointer);
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid builder refcount");
        if (count == 1) { a.Builder!.Dispose(); live.Remove(Id(pointer)); }
        else BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, count - 1);
    }

    void Append(long pointer, ReadOnlySpan<byte> bytes)
    {
        var buffer = BuilderOwner(pointer).Builder!;
        if (buffer.Length > Array.MaxLength - 9L - bytes.Length) throw new OutOfMemoryException("logical builder too large");
        buffer.Position = buffer.Length;
        buffer.Write(bytes);
    }

    public void BuilderString(long builder, long text) =>
        Append(builder, text == 0 ? "null"u8 : CString(text));
    public void BuilderInt(long builder, long value) =>
        Append(builder, Encoding.UTF8.GetBytes(value.ToString(CultureInfo.InvariantCulture)));
    public void BuilderUInt(long builder, long value) =>
        Append(builder, Encoding.UTF8.GetBytes(unchecked((ulong)value).ToString(CultureInfo.InvariantCulture)));
    public void BuilderBool(long builder, int value)
    {
        if (value is not (0 or 1)) throw new ArgumentOutOfRangeException(nameof(value));
        Append(builder, value == 0 ? "false"u8 : "true"u8);
    }
    public void BuilderChar(long builder, int value)
    {
        Span<byte> bytes = stackalloc byte[3];
        Append(builder, bytes[..EncodeChar(value, bytes)]);
    }
    public long BuilderLength(long pointer) => BuilderOwner(pointer).Builder!.Length;
    public int BuilderByte(long pointer, long index)
    {
        var b = BuilderOwner(pointer).Builder!;
        return (sbyte)b.GetBuffer().AsSpan(0, (int)b.Length)[checked((int)index)];
    }
    public void BuilderSetLength(long pointer, long length)
    {
        if (length < 0) throw new IndexOutOfRangeException(FormattableString.Invariant($"length {length}"));
        if (length > Array.MaxLength - 9L) throw new OutOfMemoryException("logical builder too large");
        var b = BuilderOwner(pointer).Builder!;
        b.SetLength(length); b.Position = length;
    }
    public long BuilderToString(long pointer)
    {
        var b = BuilderOwner(pointer).Builder!;
        return NewString(b.GetBuffer().AsSpan(0, (int)b.Length));
    }
    public long BuilderDone(long pointer)
    {
        var a = BuilderOwner(pointer);
        if (BinaryPrimitives.ReadInt64LittleEndian(a.Bytes) != 1)
            throw new InvalidOperationException("logical builder done requires unique ownership");
        long result = BuilderToString(pointer);
        a.Builder!.Dispose();
        live.Remove(Id(pointer));
        return result;
    }

    // Native fputs prints raw bytes to stdout. Keep the ordering relative to
    // existing Console.Write scalar operations, and don't transcode invalid
    // UTF-8 or embedded C-string terminators through CLR string semantics.
    static readonly Stream RawOutput = Console.OpenStandardOutput();
    static void WriteOutput(ReadOnlySpan<byte> bytes)
    {
        Console.Out.Flush();
        RawOutput.Write(bytes);
        RawOutput.Flush();
    }
    public void PrintString(long pointer) => WriteOutput(pointer == 0 ? "null"u8 : CString(pointer));
    public static void PrintChar(int value)
    {
        Span<byte> bytes = stackalloc byte[3];
        WriteOutput(bytes[..EncodeChar(value, bytes)]);
    }
    public static void PrintBool(int value)
    {
        if (value is not (0 or 1)) throw new ArgumentOutOfRangeException(nameof(value));
        WriteOutput(value == 0 ? "false"u8 : "true"u8);
    }
    public static void PrintUInt(long value) =>
        Console.Write(unchecked((ulong)value).ToString(CultureInfo.InvariantCulture));
}

public static partial class Memory
{
    public static void MarkStringLiteral(long root) => State.MarkStringLiteral(root);
    public static long StringFromC(long pointer) => State.StringFromC(pointer);
    public static void ReleaseString(long pointer) => State.ReleaseString(pointer);
    public static long StringLength(long pointer) => State.StringLength(pointer);
    public static int StringEquals(long a, long b) => State.StringEquals(a, b);
    public static int StringCompare(long a, long b) => State.StringCompare(a, b);
    public static int CStringCompare(long a, long b) => State.CStringCompare(a, b);
    public static int StringHash(long pointer) => State.StringHash(pointer);
    public static void RetainPlain(long pointer) => State.RetainPlain(pointer);
    public static long BuilderNew() => State.BuilderNew();
    public static void BuilderString(long builder, long text) => State.BuilderString(builder, text);
    public static void BuilderInt(long builder, long value) => State.BuilderInt(builder, value);
    public static void BuilderUInt(long builder, long value) => State.BuilderUInt(builder, value);
    public static void BuilderBool(long builder, int value) => State.BuilderBool(builder, value);
    public static void BuilderChar(long builder, int value) => State.BuilderChar(builder, value);
    public static long BuilderLength(long builder) => State.BuilderLength(builder);
    public static int BuilderByte(long builder, long index) => State.BuilderByte(builder, index);
    public static void BuilderSetLength(long builder, long length) => State.BuilderSetLength(builder, length);
    public static long BuilderToString(long builder) => State.BuilderToString(builder);
    public static long BuilderDone(long builder) => State.BuilderDone(builder);
    public static void BuilderRelease(long builder) => State.BuilderRelease(builder);
    public static void PrintString(long pointer) => State.PrintString(pointer);
    public static void PrintChar(int value) => LogicalMemory.PrintChar(value);
    public static void PrintBool(int value) => LogicalMemory.PrintBool(value);
    public static void PrintUInt(long value) => LogicalMemory.PrintUInt(value);
}
