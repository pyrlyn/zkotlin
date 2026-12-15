// Narrow native frontend List-slot ABI. Scalar slots are raw i64. Reference
// slots are nullable Strings, class records, nested lists, or maps. The
// allocation kind selects the check. No pointer erasure outside this boundary.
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

    // List and Map slots erase a String, object, nested list, or map to i64.
    // The collection's own kind checks the value again on add, set, and release.
    public long PackReference(long value) { ValidateReferenceSlot(value); return value; }
    public long UnpackReference(long value) { ValidateReferenceSlot(value); return value; }

    void ValidateReferenceSlot(long value)
    {
        if (value == 0) return;
        var a = Find(value);
        uint index = Index(value);
        bool text = index == 8 && (a.Kind == AllocationKind.String || a.ImmortalString);
        bool plain = index == 0 && a.Kind is AllocationKind.Heap or AllocationKind.ScalarList or AllocationKind.StringList
            or AllocationKind.ObjectList or AllocationKind.ListList or AllocationKind.MapList or AllocationKind.Map;
        if (!text && !plain)
            throw new InvalidOperationException("logical reference slot is not a String, object, List, or Map");
    }

    public long NewList(bool strings) => NewList(strings ? AllocationKind.StringList : AllocationKind.ScalarList);

    public long NewObjectList() => NewList(AllocationKind.ObjectList);
    public long NewNestedList() => NewList(AllocationKind.ListList);
    public long NewMapList() => NewList(AllocationKind.MapList);

    long NewList(AllocationKind kind)
    {
        if (kind is not (AllocationKind.ScalarList or AllocationKind.StringList or AllocationKind.ObjectList
            or AllocationKind.ListList or AllocationKind.MapList))
            throw new ArgumentOutOfRangeException(nameof(kind));
        uint id = New(8, kind);
        var a = live[id];
        try {
            a.Slots = new List<long>();
            BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, 1);
            return Pointer(id);
        } catch { live.Remove(id); throw; }
    }

    static bool IsList(AllocationKind kind) => kind is AllocationKind.ScalarList or AllocationKind.StringList
        or AllocationKind.ObjectList or AllocationKind.ListList or AllocationKind.MapList;

    Allocation ListOwner(long list)
    {
        var a = Find(list);
        if (Index(list) != 0 || !IsList(a.Kind) || a.Slots == null)
            throw new InvalidOperationException("invalid logical List reference");
        return a;
    }

    void ValidateObjectSlot(long value)
    {
        if (value == 0) return;
        var a = Find(value);
        if (Index(value) != 0 || a.Kind != AllocationKind.Heap)
            throw new InvalidOperationException("logical List slot is not an object reference");
    }

    void ValidateRefSlot(AllocationKind kind, long value)
    {
        switch (kind) {
            case AllocationKind.StringList: ValidateStringSlot(value); break;
            case AllocationKind.ObjectList: ValidateObjectSlot(value); break;
            case AllocationKind.ListList: if (value != 0) ListOwner(value); break;
            case AllocationKind.MapList: if (value != 0) MapOwner(value); break;
            default: throw new InvalidOperationException("logical List element type mismatch");
        }
    }

    void ReleaseRefSlot(AllocationKind kind, long value)
    {
        switch (kind) {
            case AllocationKind.StringList: ReleaseString(value); break;
            case AllocationKind.ObjectList:
                if (value == 0) return;
                (Memory.ReleaseObject ?? throw new InvalidOperationException("object releaser is not installed"))(value);
                break;
            case AllocationKind.ListList: ListRelease(value); break;
            case AllocationKind.MapList: MapRelease(value); break;
        }
    }

    List<long> TypedList(long list, bool strings)
    {
        var a = ListOwner(list);
        if (a.Kind != (strings ? AllocationKind.StringList : AllocationKind.ScalarList))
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

    // Reference-slot add. The list's kind, not the caller, selects string, object, list, or map.
    public void ListAddRef(long list, long value)
    {
        var a = ListOwner(list);
        ValidateRefSlot(a.Kind, value);
        a.Slots!.Add(value);
    }

    public long ListGet(long list, long index, bool strings)
    {
        var slots = TypedList(list, strings);
        long value = slots[ListIndex(slots, index)];
        if (strings) ValidateStringSlot(value);
        return value;
    }

    public long ListGetRef(long list, long index)
    {
        var a = ListOwner(list);
        long value = a.Slots![ListIndex(a.Slots, index)];
        ValidateRefSlot(a.Kind, value);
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

    public long ListSetRef(long list, long index, long value)
    {
        var a = ListOwner(list);
        var slots = a.Slots!;
        int i = ListIndex(slots, index);
        long old = slots[i];
        ValidateRefSlot(a.Kind, old);
        ValidateRefSlot(a.Kind, value);
        slots[i] = value;
        return old;
    }

    public long ListRemoveAt(long list, long index)
    {
        var slots = ListOwner(list).Slots!;
        int i = ListIndex(slots, index);
        long old = slots[i];
        slots.RemoveAt(i);
        return old;
    }

    public long ListSize(long list) => ListOwner(list).Slots!.Count;

    public void ListRelease(long list)
    {
        if (list == 0) return;
        var a = ListOwner(list);
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid logical List refcount");
        // A shared list only drops its own count. Elements stay until the final release.
        if (count != 1) { BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, count - 1); return; }
        if (a.Kind != AllocationKind.ScalarList)
            foreach (long value in a.Slots!) ReleaseRefSlot(a.Kind, value);
        live.Remove(Id(list));
    }
}

public static partial class Memory
{
    public static long PackString(long value) => State.PackString(value);
    public static long UnpackString(long value) => State.UnpackString(value);
    public static long PackReference(long value) => State.PackReference(value);
    public static long UnpackReference(long value) => State.UnpackReference(value);
    public static long ListNewScalar() => State.NewList(false);
    public static long ListNewString() => State.NewList(true);
    public static long ListNewObject() => State.NewObjectList();
    public static long ListNewList() => State.NewNestedList();
    public static long ListNewMap() => State.NewMapList();
    public static void ListAddScalar(long list, long value) => State.ListAdd(list, value, false);
    public static void ListAddString(long list, long value) => State.ListAddRef(list, value);
    public static long ListGetScalar(long list, long index) => State.ListGet(list, index, false);
    public static long ListGetString(long list, long index) => State.ListGetRef(list, index);
    public static long ListSetScalar(long list, long index, long value) => State.ListSet(list, index, value, false);
    public static long ListSetString(long list, long index, long value) => State.ListSetRef(list, index, value);
    public static long ListRemoveAt(long list, long index) => State.ListRemoveAt(list, index);
    public static long ListSize(long list) => State.ListSize(list);
    public static void ListRelease(long list) => State.ListRelease(list);

    // Installed by the program entry before global init. Object-element lists and
    // maps call it only when their own refcount drops to zero.
    public static ObjectRelease? ReleaseObject;
    public static void SetObjectReleaser(ObjectRelease release) => ReleaseObject = release;
}

public delegate void ObjectRelease(long handle);
