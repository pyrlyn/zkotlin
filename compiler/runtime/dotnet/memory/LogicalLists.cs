// Narrow native frontend List-slot ABI for scalar arrays, nullable Strings,
// and vararg/spread helpers. No pointer erasure outside this checked boundary.
using System;
using System.Buffers.Binary;
using System.Collections.Generic;

namespace ZKotlin.Runtime;

public sealed partial class LogicalMemory
{
    void ValidateStringSlot(long value)
    {
        if (value == 0) return;
        var a = Find(value);
        if (Index(value) != 8 || !(a.Kind == AllocationKind.String || a.ImmortalString))
            throw new InvalidOperationException("logical List slot is not a String reference");
    }

    public long PackString(long value) { ValidateStringSlot(value); return value; }
    public long UnpackString(long value) { ValidateStringSlot(value); return value; }

    public long NewList(bool strings)
    {
        uint id = New(8, strings ? AllocationKind.StringList : AllocationKind.ScalarList);
        var a = live[id];
        try {
            a.Slots = new List<long>();
            BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, 1);
            return Pointer(id);
        } catch { live.Remove(id); throw; }
    }

    Allocation ListOwner(long list)
    {
        var a = Find(list);
        if (Index(list) != 0 || a.Kind is not (AllocationKind.StringList or AllocationKind.ScalarList) || a.Slots == null)
            throw new InvalidOperationException("invalid logical List reference");
        return a;
    }

    List<long> TypedList(long list, bool strings)
    {
        var a = ListOwner(list);
        if ((a.Kind == AllocationKind.StringList) != strings)
            throw new InvalidOperationException("logical List element type mismatch");
        return a.Slots!;
    }

    static int ListIndex(List<long> slots, long index)
    {
        if (index < 0 || index >= slots.Count)
            throw new IndexOutOfRangeException(FormattableString.Invariant($"Index {index} out of bounds for length {slots.Count}"));
        return (int)index;
    }

    // Add and set transfer the caller-owned reference to the list. Get is
    // borrowed; set returns the old owned reference for the caller to release.
    public void ListAdd(long list, long value, bool strings)
    {
        var slots = TypedList(list, strings);
        if (strings) ValidateStringSlot(value);
        slots.Add(value);
    }

    public long ListGet(long list, long index, bool strings)
    {
        var slots = TypedList(list, strings);
        long value = slots[ListIndex(slots, index)];
        if (strings) ValidateStringSlot(value);
        return value;
    }

    public long ListSet(long list, long index, long value, bool strings)
    {
        var slots = TypedList(list, strings);
        int i = ListIndex(slots, index);
        long old = slots[i];
        if (strings) { ValidateStringSlot(old); ValidateStringSlot(value); }
        slots[i] = value;
        return old;
    }

    public long ListSize(long list) => ListOwner(list).Slots!.Count;

    public void ListRelease(long list)
    {
        if (list == 0) return;
        var a = ListOwner(list);
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid logical List refcount");
        if (count != 1) { BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, count - 1); return; }
        if (a.Kind == AllocationKind.StringList)
            foreach (long value in a.Slots!) ReleaseString(value);
        live.Remove(Id(list));
    }
}

public static partial class Memory
{
    public static long PackString(long value) => State.PackString(value);
    public static long UnpackString(long value) => State.UnpackString(value);
    public static long ListNewScalar() => State.NewList(false);
    public static long ListNewString() => State.NewList(true);
    public static void ListAddScalar(long list, long value) => State.ListAdd(list, value, false);
    public static void ListAddString(long list, long value) => State.ListAdd(list, value, true);
    public static long ListGetScalar(long list, long index) => State.ListGet(list, index, false);
    public static long ListGetString(long list, long index) => State.ListGet(list, index, true);
    public static long ListSetScalar(long list, long index, long value) => State.ListSet(list, index, value, false);
    public static long ListSetString(long list, long index, long value) => State.ListSet(list, index, value, true);
    public static long ListSize(long list) => State.ListSize(list);
    public static void ListRelease(long list) => State.ListRelease(list);
}
