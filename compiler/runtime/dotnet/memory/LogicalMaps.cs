// Insertion-ordered map for the native frontend's rt_map / rt_smap ABI.
// Scalar keys compare by bits. String keys compare by C-string bytes and are
// retained for the map. Value release follows the kind set after allocation.
// There is no cycle collector: trav/hold/own stay rejected by the CIL lowering.
using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.Globalization;

namespace ZKotlin.Runtime;

public sealed partial class LogicalMemory
{
    public const int MapValuesString = 1;
    public const int MapValuesObject = 2;
    public const int MapValuesList = 3;
    public const int MapValuesMap = 4;

    enum ValueKind { Scalar, String, Object, List, Map }

    sealed class MapState
    {
        public bool StringKeys;
        public ValueKind Values;
        public List<long> Keys = new();
        public List<long> Vals = new();
        public List<byte> Used = new();
        public int Live;
        public Dictionary<long, int> Index = null!;
    }

    sealed class MapKeyComparer(LogicalMemory memory, MapState map) : IEqualityComparer<long>
    {
        public bool Equals(long x, long y) => map.StringKeys ? memory.StringEquals(x, y) == 1 : x == y;
        public int GetHashCode(long key) => map.StringKeys ? memory.StringKeyHash(key) : key.GetHashCode();
    }

    int StringKeyHash(long pointer)
    {
        ulong h = 1469598103934665603UL;
        foreach (byte b in CString(pointer)) { h ^= b; h *= 1099511628211UL; }
        h ^= h >> 32;
        return unchecked((int)h);
    }

    public long MapNew(bool stringKeys)
    {
        uint id = New(8, AllocationKind.Map);
        var a = live[id];
        try {
            var map = new MapState { StringKeys = stringKeys };
            map.Index = new Dictionary<long, int>(new MapKeyComparer(this, map));
            a.Map = map;
            BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, 1);
            return Pointer(id);
        } catch { live.Remove(id); throw; }
    }

    MapState MapOwner(long map)
    {
        var a = Find(map);
        if (Index(map) != 0 || a.Kind != AllocationKind.Map || a.Map == null)
            throw new InvalidOperationException("invalid logical Map reference");
        return a.Map;
    }

    static ValueKind ValueKindOf(int kind) => kind switch {
        MapValuesString => ValueKind.String,
        MapValuesObject => ValueKind.Object,
        MapValuesList => ValueKind.List,
        MapValuesMap => ValueKind.Map,
        _ => throw new ArgumentOutOfRangeException(nameof(kind), "invalid logical Map value kind")
    };

    public long MapSetValues(long map, int kind)
    {
        var state = MapOwner(map);
        if (state.Values != ValueKind.Scalar || state.Keys.Count != 0)
            throw new InvalidOperationException("logical Map value kind is already fixed");
        state.Values = ValueKindOf(kind);
        return map;
    }

    void ValidateMapValue(MapState map, long value)
    {
        switch (map.Values) {
            case ValueKind.String: ValidateStringSlot(value); break;
            case ValueKind.Object: ValidateObjectSlot(value); break;
            case ValueKind.List: if (value != 0) ListOwner(value); break;
            case ValueKind.Map: if (value != 0) MapOwner(value); break;
        }
    }

    void ReleaseMapValue(MapState map, long value)
    {
        switch (map.Values) {
            case ValueKind.String: ReleaseString(value); break;
            case ValueKind.Object:
                if (value == 0) return;
                (Memory.ReleaseObject ?? throw new InvalidOperationException("object releaser is not installed"))(value);
                break;
            case ValueKind.List: ListRelease(value); break;
            case ValueKind.Map: MapRelease(value); break;
        }
    }

    void RequireStringKey(MapState map, long key)
    {
        if (!map.StringKeys) return;
        if (key == 0) throw new NullReferenceException("key null not in map");
        ValidateStringSlot(key);
    }

    public void MapPut(long map, long key, long value)
    {
        var state = MapOwner(map);
        RequireStringKey(state, key);
        ValidateMapValue(state, value);
        if (state.Index.TryGetValue(key, out int existing)) {
            long old = state.Vals[existing];
            state.Vals[existing] = value;
            ReleaseMapValue(state, old);
            return;
        }
        state.Index.Add(key, state.Keys.Count);
        state.Keys.Add(key);
        state.Vals.Add(value);
        state.Used.Add(1);
        state.Live++;
        if (state.StringKeys) RetainString(key);
    }

    int MapSlot(MapState state, long key)
    {
        RequireStringKey(state, key);
        return state.Index.TryGetValue(key, out int index) ? index : -1;
    }

    string KeyText(MapState state, long key) =>
        state.StringKeys ? System.Text.Encoding.UTF8.GetString(CString(key)) : key.ToString(CultureInfo.InvariantCulture);

    public long MapGet(long map, long key)
    {
        var state = MapOwner(map);
        int index = MapSlot(state, key);
        if (index < 0) throw new NullReferenceException("key " + KeyText(state, key) + " not in map");
        long value = state.Vals[index];
        ValidateMapValue(state, value);
        return value;
    }

    public long MapGetOr(long map, long key, long fallback)
    {
        var state = MapOwner(map);
        int index = MapSlot(state, key);
        if (index < 0) return fallback;
        long value = state.Vals[index];
        ValidateMapValue(state, value);
        return value;
    }

    public int MapContains(long map, long key) => MapSlot(MapOwner(map), key) >= 0 ? 1 : 0;

    public long MapRemove(long map, long key, long fallback)
    {
        var state = MapOwner(map);
        int index = MapSlot(state, key);
        if (index < 0) return fallback;
        state.Index.Remove(state.Keys[index]);
        state.Used[index] = 0;
        state.Live--;
        if (state.StringKeys) ReleaseString(state.Keys[index]);
        return state.Vals[index];
    }

    public void MapClear(long map)
    {
        var state = MapOwner(map);
        for (int i = 0; i < state.Keys.Count; i++) if (state.Used[i] != 0) {
            if (state.StringKeys) ReleaseString(state.Keys[i]);
            ReleaseMapValue(state, state.Vals[i]);
        }
        state.Keys.Clear();
        state.Vals.Clear();
        state.Used.Clear();
        state.Index.Clear();
        state.Live = 0;
    }

    public long MapSize(long map) => MapOwner(map).Live;

    public long MapEnd(long map) => MapOwner(map).Keys.Count;

    int MapEntry(MapState state, long index)
    {
        if (index < 0 || index >= state.Keys.Count)
            throw new IndexOutOfRangeException(FormattableString.Invariant(
                $"Index {index} out of bounds for length {state.Keys.Count}"));
        return (int)index;
    }

    public int MapLive(long map, long index)
    {
        var state = MapOwner(map);
        return state.Used[MapEntry(state, index)];
    }

    public long MapKeyAt(long map, long index)
    {
        var state = MapOwner(map);
        return state.Keys[MapEntry(state, index)];
    }

    public long MapValAt(long map, long index)
    {
        var state = MapOwner(map);
        int i = MapEntry(state, index);
        long value = state.Vals[i];
        ValidateMapValue(state, value);
        return value;
    }

    public void MapRelease(long map)
    {
        if (map == 0) return;
        var a = Find(map);
        if (Index(map) != 0 || a.Kind != AllocationKind.Map || a.Map == null)
            throw new InvalidOperationException("invalid logical Map reference");
        long count = BinaryPrimitives.ReadInt64LittleEndian(a.Bytes);
        if (count <= 0) throw new InvalidOperationException("invalid logical Map refcount");
        if (count != 1) { BinaryPrimitives.WriteInt64LittleEndian(a.Bytes, count - 1); return; }
        var state = a.Map;
        for (int i = 0; i < state.Keys.Count; i++) if (state.Used[i] != 0) {
            ReleaseMapValue(state, state.Vals[i]);
            if (state.StringKeys) ReleaseString(state.Keys[i]);
        }
        live.Remove(Id(map));
    }
}

public static partial class Memory
{
    public static long MapNew() => State.MapNew(false);
    public static long MapNewString() => State.MapNew(true);
    public static long MapSetValues(long map, int kind) => State.MapSetValues(map, kind);
    public static void MapPut(long map, long key, long value) => State.MapPut(map, key, value);
    public static long MapGet(long map, long key) => State.MapGet(map, key);
    public static long MapGetOr(long map, long key, long fallback) => State.MapGetOr(map, key, fallback);
    public static int MapContains(long map, long key) => State.MapContains(map, key);
    public static long MapRemove(long map, long key, long fallback) => State.MapRemove(map, key, fallback);
    public static void MapClear(long map) => State.MapClear(map);
    public static long MapSize(long map) => State.MapSize(map);
    public static long MapEnd(long map) => State.MapEnd(map);
    public static int MapLive(long map, long index) => State.MapLive(map, index);
    public static long MapKeyAt(long map, long index) => State.MapKeyAt(map, index);
    public static long MapValAt(long map, long index) => State.MapValAt(map, index);
    public static void MapRelease(long map) => State.MapRelease(map);
}
