// CLR03 experimental checked LLVM memory model. No native memory, Unsafe,
// pinning, P/Invoke, or managed reference encoded as a machine address.
using System;
using System.Buffers.Binary;
using System.Collections.Generic;

namespace ZKotlin.Runtime;

public sealed partial class LogicalMemory
{
    enum AllocationKind { Heap, Stack, Global, PrimitiveArray, String, Builder, ScalarList, StringList, ObjectList, ListList, MapList, Map, Exception }
    sealed class Allocation(byte[] bytes, AllocationKind kind)
    {
        public byte[] Bytes { get; } = bytes;
        public AllocationKind Kind { get; } = kind;
        public bool ReadOnly { get; set; }
        public bool ImmortalString { get; set; }
        public System.IO.MemoryStream? Builder { get; set; }
        public List<long>? Slots { get; set; }
        public MapState? Map { get; set; }
    }
    sealed record Frame(long Id, List<uint> Allocations);
    readonly Dictionary<uint, Allocation> live = new();
    readonly Stack<Frame> frames = new();
    ulong nextAllocation = 1;
    long nextFrame = 1;

    public int LiveAllocations => live.Count;
    public int LiveFrames => frames.Count;

    static uint Id(long pointer) => (uint)((ulong)pointer >> 32);
    static uint Index(long pointer) => (uint)pointer;
    static long Pointer(uint id, uint index = 0) => unchecked((long)(((ulong)id << 32) | index));

    uint New(long size, AllocationKind kind)
    {
        if (size < 0 || size > Array.MaxLength)
            throw new ArgumentOutOfRangeException(nameof(size), "logical allocation exceeds managed byte-array limit");
        if (nextAllocation > uint.MaxValue) throw new OutOfMemoryException("logical allocation identities exhausted");
        uint id = (uint)nextAllocation++;
        live.Add(id, new Allocation(new byte[(int)size], kind));
        return id;
    }

    public long Allocate(long size) => Pointer(New(size, AllocationKind.Heap));

    public long AllocateGlobal(long size) => Pointer(New(size, AllocationKind.Global));

    // Native frontend ABI: allocation { i64 rc; i64 length; elements... },
    // returned pointer is the length, with the refcount eight bytes before it.
    public long AllocateArray(long length, long elementSize)
    {
        if (length < 0) throw new ArgumentException("Negative array size");
        if (elementSize is not (1 or 2 or 4 or 8)) throw new ArgumentOutOfRangeException(nameof(elementSize));
        if (length > (Array.MaxLength - 16L) / elementSize)
            throw new OutOfMemoryException("primitive array exceeds managed byte-array limit");
        long size = 16 + length * elementSize;
        long root = Pointer(New(size, AllocationKind.PrimitiveArray));
        WriteI64(root, 1);
        long payload = Offset(root, 8);
        WriteI64(payload, length);
        return payload;
    }

    Allocation HeaderOwner(long pointer, AllocationKind kind)
    {
        var a = Find(pointer);
        if (Index(pointer) != 8 || a.Kind != kind)
            throw new InvalidOperationException("logical reference has wrong allocation kind or interior offset");
        return a;
    }

    public void RetainHeader(long pointer)
    {
        if (pointer == 0) return;
        var a = Find(pointer);
        if (Index(pointer) != 8 || !(a.Kind is AllocationKind.PrimitiveArray or AllocationKind.String || a.ImmortalString))
            throw new InvalidOperationException("logical reference has wrong allocation kind or interior offset");
        if (a.ImmortalString) return;
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid logical reference count");
        // Runtime-owned prefix may be updated even for immutable string bytes.
        BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, checked(count + 1));
    }

    public void ReleaseArray(long pointer)
    {
        if (pointer == 0) return;
        HeaderOwner(pointer, AllocationKind.PrimitiveArray);
        long header = Offset(pointer, -8);
        long count = ReadI64(header);
        if (count <= 0) throw new InvalidOperationException("invalid logical array refcount");
        if (count == 1) live.Remove(Id(pointer));
        else WriteI64(header, count - 1);
    }


    public void FreezeGlobal(long pointer)
    {
        var a = Find(pointer);
        if (Index(pointer) != 0 || a.Kind != AllocationKind.Global)
            throw new InvalidOperationException("only the base of a logical global can be frozen");
        a.ReadOnly = true;
    }

    public long BeginFrame()
    {
        long id = nextFrame;
        nextFrame = checked(nextFrame + 1);
        frames.Push(new Frame(id, new List<uint>()));
        return id;
    }

    Frame CurrentFrame(long frame)
    {
        if (!frames.TryPeek(out var current) || current.Id != frame)
            throw new InvalidOperationException("logical stack frame is not current");
        return current;
    }

    public long AllocateStack(long frame, long size)
    {
        var current = CurrentFrame(frame);
        uint id = New(size, AllocationKind.Stack);
        try { current.Allocations.Add(id); }
        catch { live.Remove(id); throw; }
        return Pointer(id);
    }

    public void EndFrame(long frame)
    {
        var current = CurrentFrame(frame);
        foreach (uint id in current.Allocations) live.Remove(id);
        frames.Pop();
    }

    Allocation Find(long pointer)
    {
        if (!live.TryGetValue(Id(pointer), out var allocation))
            throw new InvalidOperationException("null, stale or unknown logical pointer");
        return allocation;
    }

    public void Free(long pointer)
    {
        if (pointer == 0) return; // free(null) is harmless in the native runtime model.
        var allocation = Find(pointer);
        if (Index(pointer) != 0) throw new InvalidOperationException("cannot free an interior pointer");
        if (allocation.Kind != AllocationKind.Heap)
            throw new InvalidOperationException("cannot free a stack, global or reference-counted allocation");
        live.Remove(Id(pointer));
    }

    public void FreeSized(long pointer, long size)
    {
        if (pointer == 0) return;
        if (Find(pointer).Bytes.LongLength != size)
            throw new InvalidOperationException("logical free size does not match allocation");
        Free(pointer);
    }

    public long Offset(long pointer, long delta)
    {
        var allocation = Find(pointer);
        long index = Index(pointer);
        if (index > allocation.Bytes.Length) throw new IndexOutOfRangeException("invalid logical pointer offset");
        long result = checked(index + delta);
        if (result < 0 || result > allocation.Bytes.Length)
            throw new IndexOutOfRangeException("logical pointer arithmetic leaves allocation");
        // The one-past pointer is representable, but Range rejects dereference.
        return Pointer(Id(pointer), (uint)result);
    }

    Span<byte> Range(long pointer, long size, bool write = false)
    {
        var allocation = Find(pointer);
        if (write && allocation.ReadOnly) throw new InvalidOperationException("cannot write to a read-only logical global");
        long index = Index(pointer);
        // Refcount updates are the only store into an exception record. Class, message and cause stay immutable.
        if (write && allocation.Kind == AllocationKind.Exception && !(index == ExcRc && size == ExcWord))
            throw new InvalidOperationException("exception class, message and cause are immutable");
        if (size < 0 || index > allocation.Bytes.Length || size > allocation.Bytes.Length - index)
            throw new IndexOutOfRangeException("logical memory read/write outside allocation");
        return allocation.Bytes.AsSpan((int)index, (int)size);
    }

    // Explicit little-endian ABI; unaligned reads/writes are supported.
    public int ReadI8(long pointer) => Range(pointer, 1)[0];
    public int ReadI16(long pointer) => BinaryPrimitives.ReadUInt16LittleEndian(Range(pointer, 2));
    public int ReadI32(long pointer) => BinaryPrimitives.ReadInt32LittleEndian(Range(pointer, 4));
    public long ReadI64(long pointer) => BinaryPrimitives.ReadInt64LittleEndian(Range(pointer, 8));
    public float ReadR4(long pointer) => BitConverter.Int32BitsToSingle(ReadI32(pointer));
    public double ReadR8(long pointer) => BitConverter.Int64BitsToDouble(ReadI64(pointer));
    public long ReadPointer(long pointer) => ReadI64(pointer);

    public void WriteI8(long pointer, int value) => Range(pointer, 1, true)[0] = unchecked((byte)value);
    public void WriteI16(long pointer, int value) => BinaryPrimitives.WriteUInt16LittleEndian(Range(pointer, 2, true), unchecked((ushort)value));
    public void WriteI32(long pointer, int value) => BinaryPrimitives.WriteInt32LittleEndian(Range(pointer, 4, true), value);
    public void WriteI64(long pointer, long value) => BinaryPrimitives.WriteInt64LittleEndian(Range(pointer, 8, true), value);
    public void WriteR4(long pointer, float value) => WriteI32(pointer, BitConverter.SingleToInt32Bits(value));
    public void WriteR8(long pointer, double value) => WriteI64(pointer, BitConverter.DoubleToInt64Bits(value));
    public void WritePointer(long pointer, long value) => WriteI64(pointer, value);

    public void Fill(long target, int value, long size) => Range(target, size, true).Fill(unchecked((byte)value));
    public void Move(long target, long source, long size) => Range(source, size).CopyTo(Range(target, size, true));
    public void InitBytes(long pointer, string hex)
    {
        byte[] bytes = Convert.FromHexString(hex);
        bytes.AsSpan().CopyTo(Range(pointer, bytes.Length, true));
    }
}


// Static boundary used by generated CIL. The instance roots managed byte arrays,
// never raw host pointers; no helper object appears in the generated LLVM ABI.
public static partial class Memory
{
    static readonly LogicalMemory State = new();
    public static long Allocate(long size) => State.Allocate(size);
    public static long AllocateGlobal(long size) => State.AllocateGlobal(size);
    public static long AllocateArray(long length, long elementSize) => State.AllocateArray(length, elementSize);
    public static void RetainHeader(long pointer) => State.RetainHeader(pointer);
    public static void ReleaseArray(long pointer) => State.ReleaseArray(pointer);
    public static void ArrayBounds(long index, long length) =>
        throw new IndexOutOfRangeException(FormattableString.Invariant($"Index {index} out of bounds for length {length}"));

    public static long BeginFrame() => State.BeginFrame();
    public static long AllocateStack(long frame, long size) => State.AllocateStack(frame, size);
    public static void EndFrame(long frame) => State.EndFrame(frame);
    // Diagnostic counters useful for checking generated cleanup, not language ABI values.
    public static int LiveAllocations => State.LiveAllocations;
    public static int LiveFrames => State.LiveFrames;
    public static void FreezeGlobal(long pointer) => State.FreezeGlobal(pointer);
    public static void InitBytes(long pointer, string hex) => State.InitBytes(pointer, hex);
    public static void Free(long pointer, long size) => State.FreeSized(pointer, size);
    public static long Offset(long pointer, long delta) => State.Offset(pointer, delta);
    public static int ReadI8(long pointer) => State.ReadI8(pointer);
    public static int ReadI16(long pointer) => State.ReadI16(pointer);
    public static int ReadI32(long pointer) => State.ReadI32(pointer);
    public static long ReadI64(long pointer) => State.ReadI64(pointer);
    public static float ReadR4(long pointer) => State.ReadR4(pointer);
    public static double ReadR8(long pointer) => State.ReadR8(pointer);
    public static long ReadPointer(long pointer) => State.ReadPointer(pointer);
    public static void WriteI8(long pointer, int value) => State.WriteI8(pointer, value);
    public static void WriteI16(long pointer, int value) => State.WriteI16(pointer, value);
    public static void WriteI32(long pointer, int value) => State.WriteI32(pointer, value);
    public static void WriteI64(long pointer, long value) => State.WriteI64(pointer, value);
    public static void WriteR4(long pointer, float value) => State.WriteR4(pointer, value);
    public static void WriteR8(long pointer, double value) => State.WriteR8(pointer, value);
    public static void WritePointer(long pointer, long value) => State.WritePointer(pointer, value);
    public static void Fill(long pointer, int value, long size) => State.Fill(pointer, value, size);
    public static void Move(long target, long source, long size) => State.Move(target, source, size);
}
