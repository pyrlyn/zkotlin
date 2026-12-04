using System.Buffers.Binary;
using System.Diagnostics;
using ZKotlin.Runtime;

// Comparison candidate only. The production runtime uses independent managed
// arrays; this bounded arena has an allocation table and checked identities,
// rather than comparing against an unchecked bump pointer.
static class MemoryBenchmark
{
    interface IHeap
    {
        long Allocate(int size);
        void Free(long pointer);
        long Offset(long pointer, int offset);
        void Write(long pointer, long value);
        long Read(long pointer);
        int Live { get; }
    }

    sealed class ObjectHeap : IHeap
    {
        readonly LogicalMemory memory = new();
        public long Allocate(int size) => memory.Allocate(size);
        public void Free(long p) => memory.Free(p);
        public long Offset(long p, int n) => memory.Offset(p, n);
        public void Write(long p, long value) => memory.WriteI64(p, value);
        public long Read(long p) => memory.ReadI64(p);
        public int Live => memory.LiveAllocations;
    }

    sealed class ArenaHeap : IHeap
    {
        readonly byte[] data;
        readonly Dictionary<uint, (int Start, int Length)> live = new();
        readonly List<(int Start, int Length)> free = new();
        ulong next = 1;
        public int Live => live.Count;

        public ArenaHeap(int capacity)
        {
            data = new byte[capacity];
            free.Add((0, capacity));
        }

        static uint Id(long p) => (uint)((ulong)p >> 32);
        static uint Index(long p) => (uint)p;
        static long Pointer(uint id, uint index = 0) => unchecked((long)(((ulong)id << 32) | index));

        public long Allocate(int size)
        {
            if (size <= 0 || next > uint.MaxValue) throw new ArgumentOutOfRangeException(nameof(size));
            for (int i = 0; i < free.Count; ++i) {
                var range = free[i];
                if (range.Length < size) continue;
                if (range.Length == size) free.RemoveAt(i);
                else free[i] = (range.Start + size, range.Length - size);
                Array.Clear(data, range.Start, size);
                uint id = (uint)next++;
                live.Add(id, (range.Start, size));
                return Pointer(id);
            }
            throw new OutOfMemoryException("bounded arena exhausted");
        }

        (int Start, int Length) Find(long p)
        {
            if (!live.TryGetValue(Id(p), out var entry)) throw new InvalidOperationException("stale arena identity");
            return entry;
        }

        public void Free(long p)
        {
            if (Index(p) != 0) throw new InvalidOperationException("interior arena free");
            var entry = Find(p);
            live.Remove(Id(p));
            int i = 0;
            while (i < free.Count && free[i].Start < entry.Start) i++;
            free.Insert(i, entry);
            if (i > 0 && free[i-1].Start + free[i-1].Length == free[i].Start) {
                free[i-1] = (free[i-1].Start, free[i-1].Length + free[i].Length);
                free.RemoveAt(i--);
            }
            if (i + 1 < free.Count && free[i].Start + free[i].Length == free[i+1].Start) {
                free[i] = (free[i].Start, free[i].Length + free[i+1].Length);
                free.RemoveAt(i+1);
            }
        }

        public long Offset(long p, int delta)
        {
            var entry = Find(p);
            long result = (long)Index(p) + delta;
            if (result < 0 || result > entry.Length) throw new IndexOutOfRangeException("arena offset");
            return Pointer(Id(p), (uint)result);
        }

        Span<byte> Range(long p)
        {
            var entry = Find(p);
            long index = Index(p);
            if (index > entry.Length - 8) throw new IndexOutOfRangeException("arena access");
            return data.AsSpan(entry.Start + (int)index, 8);
        }

        public void Write(long p, long value) => BinaryPrimitives.WriteInt64LittleEndian(Range(p), value);
        public long Read(long p) => BinaryPrimitives.ReadInt64LittleEndian(Range(p));
    }

    record Scenario(string Name, int Slots, int[] Sizes, int ArenaCapacity);
    record Result(double Milliseconds, long Allocated, long RetainedLive, long RetainedEmpty,
        int Gen0, int Gen1, int Gen2, ulong Checksum);
    static readonly Scenario[] Scenarios = [
        new("tiny", 64, [8, 16, 24, 32, 64, 128], 64 << 10),
        new("mixed", 256, [8, 32, 128, 512, 1024, 4096, 16384], 8 << 20)
    ];

    static uint Next(ref uint state)
    {
        state ^= state << 13;
        state ^= state >> 17;
        state ^= state << 5;
        return state;
    }

    static Result Measure(Scenario s, bool arena, int iterations, bool retained)
    {
        long baseline = retained ? GC.GetTotalMemory(true) : 0;
        long before = GC.GetAllocatedBytesForCurrentThread();
        int g0 = GC.CollectionCount(0), g1 = GC.CollectionCount(1), g2 = GC.CollectionCount(2);
        long start = Stopwatch.GetTimestamp();
        IHeap heap = arena ? new ArenaHeap(s.ArenaCapacity) : new ObjectHeap();
        var slots = new (long Pointer, int Size, long Value)[s.Slots];
        uint random = 0x9e3779b9;
        ulong checksum = 0;
        for (int n = 0; n < iterations; ++n) {
            int slot = (int)(Next(ref random) % (uint)s.Slots);
            var old = slots[slot];
            if (old.Pointer != 0) {
                if (heap.Read(old.Pointer) != old.Value ||
                    heap.Read(heap.Offset(old.Pointer, old.Size - 8)) != old.Value)
                    throw new Exception("memory comparison lost an allocation");
                heap.Free(old.Pointer);
            }
            int size = s.Sizes[Next(ref random) % (uint)s.Sizes.Length];
            long p = heap.Allocate(size);
            if (heap.Read(p) != 0 || heap.Read(heap.Offset(p, size - 8)) != 0)
                throw new Exception("memory comparison violated zero initialization");
            long value = unchecked((long)((ulong)Next(ref random) << 32 | Next(ref random)));
            heap.Write(p, value);
            heap.Write(heap.Offset(p, size - 8), value);
            if (heap.Read(p) != value || heap.Read(heap.Offset(p, size - 8)) != value)
                throw new Exception("memory comparison returned wrong bytes");
            checksum = unchecked(checksum * 0x9e3779b185ebca87UL + (ulong)value + (uint)size);
            slots[slot] = (p, size, value);
        }
        double elapsed = Stopwatch.GetElapsedTime(start).TotalMilliseconds;
        long allocated = GC.GetAllocatedBytesForCurrentThread() - before;
        int gen0 = GC.CollectionCount(0) - g0, gen1 = GC.CollectionCount(1) - g1, gen2 = GC.CollectionCount(2) - g2;
        // Retained managed bytes are measured outside the timed loop, not RSS.
        long live = retained ? GC.GetTotalMemory(true) - baseline : 0;
        foreach (var slot in slots) if (slot.Pointer != 0) {
            if (heap.Read(slot.Pointer) != slot.Value) throw new Exception("wrong final value");
            heap.Free(slot.Pointer);
        }
        if (heap.Live != 0) throw new Exception("comparison leaked roots");
        long empty = retained ? GC.GetTotalMemory(true) - baseline : 0;
        GC.KeepAlive(heap);
        return new(elapsed, allocated, live, empty, gen0, gen1, gen2, checksum);
    }

    public static void Check()
    {
        foreach (var s in Scenarios) {
            var a = Measure(s, false, 2000, false);
            var b = Measure(s, true, 2000, false);
            if (a.Checksum != b.Checksum) throw new Exception("heap comparison checksum mismatch");
        }
    }

    static T Median<T>(IEnumerable<T> values) => values.Order().ElementAt(values.Count()/2);

    public static void Run()
    {
        Console.WriteLine("scenario,heap,operations,median_ms,min_ms,max_ms,allocated_bytes,retained_live_bytes,retained_empty_bytes,gen0,gen1,gen2,checksum");
        foreach (var s in Scenarios) {
            const int iterations = 100_000, repeats = 5;
            // Warm both implementations through several full workloads before
            // measuring; report range as well as median rather than hiding noise.
            for (int warm = 0; warm < 3; ++warm) {
                Measure(s, false, iterations, false);
                Measure(s, true, iterations, false);
            }
            var independent = new List<Result>();
            var arena = new List<Result>();
            for (int r = 0; r < repeats; ++r) {
                if ((r & 1) == 0) {
                    independent.Add(Measure(s, false, iterations, true));
                    arena.Add(Measure(s, true, iterations, true));
                } else {
                    arena.Add(Measure(s, true, iterations, true));
                    independent.Add(Measure(s, false, iterations, true));
                }
                if (independent[r].Checksum != arena[r].Checksum) throw new Exception("heap benchmark checksum mismatch");
            }
            void Print(string heap, List<Result> rs) => Console.WriteLine(FormattableString.Invariant(
                $"{s.Name},{heap},{iterations},{Median(rs.Select(x => x.Milliseconds)):F3},{rs.Min(x => x.Milliseconds):F3},{rs.Max(x => x.Milliseconds):F3},{Median(rs.Select(x => x.Allocated))},{Median(rs.Select(x => x.RetainedLive))},{Median(rs.Select(x => x.RetainedEmpty))},{Median(rs.Select(x => x.Gen0))},{Median(rs.Select(x => x.Gen1))},{Median(rs.Select(x => x.Gen2))},{rs[0].Checksum:x16}"));
            Print("objects", independent);
            Print("arena", arena);
        }
    }
}
