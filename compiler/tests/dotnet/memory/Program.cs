// Standalone package-free CLR03 memory contract tests, independent of the CIL translator.
using ZKotlin.Runtime;

static void Check(bool value, string description)
{
    if (!value) throw new Exception(description);
}
static void Throws<T>(Action action, string description) where T : Exception
{
    try { action(); }
    catch (T) { return; }
    throw new Exception("did not reject " + description);
}
if (args.Length == 1 && args[0] == "--bench") {
    MemoryBenchmark.Run();
    return;
}
MemoryBenchmark.Check();
var m = new LogicalMemory();
long a = m.Allocate(32), b = m.Allocate(32);
Check(a != 0 && b != 0 && a != b, "unique identity");
Check(m.ReadI64(a) == 0 && m.ReadI64(b) == 0, "zero initialized");
m.WriteI64(m.Offset(a, 1), unchecked((long)0xFEDCBA9876543210UL));
Check(m.ReadI8(m.Offset(a, 1)) == 0x10 && m.ReadI8(m.Offset(a, 8)) == 0xFE, "little endian");
Check(m.ReadI16(m.Offset(a, 1)) == 0x3210 && m.ReadI32(m.Offset(a, 1)) == 0x76543210, "unaligned narrow load");
Check(m.ReadI64(b) == 0, "independent allocation");
m.WriteI8(a, -1);
Check(m.ReadI8(a) == 255, "narrow bit pattern");
m.WriteI16(a, 0x12345);
Check(m.ReadI16(a) == 0x2345, "narrow truncation");
m.WriteR4(m.Offset(a, 8), -0.0f);
m.WriteR8(m.Offset(a, 16), double.PositiveInfinity);
Check(BitConverter.SingleToInt32Bits(m.ReadR4(m.Offset(a, 8))) == int.MinValue, "signed zero bits");
Check(double.IsPositiveInfinity(m.ReadR8(m.Offset(a, 16))), "float infinity");
m.WritePointer(m.Offset(b, 8), m.Offset(a, 24));
Check(m.ReadPointer(m.Offset(b, 8)) == m.Offset(a, 24), "pointer payload");
long onePast = m.Offset(a, 32);
Check(m.Offset(onePast, -32) == a, "valid one-past reverse");
Throws<IndexOutOfRangeException>(() => m.ReadI8(onePast), "one-past read");
Throws<IndexOutOfRangeException>(() => m.WriteI64(m.Offset(a, 25), 1), "oversized access");
Throws<IndexOutOfRangeException>(() => m.Offset(a, -1), "negative offset");
Throws<IndexOutOfRangeException>(() => m.Offset(a, 33), "past allocation");
Throws<OverflowException>(() => m.Offset(m.Offset(a, 1), long.MaxValue), "signed offset overflow");
Throws<InvalidOperationException>(() => m.ReadI8(0), "null read");
Throws<ArgumentOutOfRangeException>(() => m.Allocate(-1), "negative allocation");
Throws<ArgumentOutOfRangeException>(() => m.Allocate(long.MaxValue), "oversized allocation");
Throws<InvalidOperationException>(() => m.Free(m.Offset(a, 1)), "interior free");
m.Fill(b, 0x5A, 32);
m.Move(m.Offset(b, 1), b, 31);
Check(m.ReadI8(m.Offset(b, 31)) == 0x5A, "overlap move");
Throws<IndexOutOfRangeException>(() => m.Move(b, m.Offset(a, 31), 2), "out-of-bounds copy");
long outer = m.BeginFrame();
long s = m.AllocateStack(outer, 16);
long inner = m.BeginFrame();
long t = m.AllocateStack(inner, 8);
m.WriteI64(t, 42);
Throws<InvalidOperationException>(() => m.EndFrame(outer), "out-of-order frame end");
Throws<InvalidOperationException>(() => m.Free(s), "stack free");
try { throw new ArithmeticException("fixture"); }
catch (ArithmeticException) { }
finally { m.EndFrame(inner); }
Throws<InvalidOperationException>(() => m.ReadI8(t), "expired inner stack pointer");
m.WriteI64(s, 17);
Check(m.ReadI64(s) == 17, "outer stack still alive");
m.EndFrame(outer);
Throws<InvalidOperationException>(() => m.ReadI8(s), "expired outer stack pointer");
m.Free(a);
Throws<InvalidOperationException>(() => m.ReadI8(a), "read after free");
Throws<InvalidOperationException>(() => m.Free(a), "double free");
long c = m.Allocate(32);
Check(c != a, "identity not reused");
m.Free(0);
m.Free(b);
m.Free(c);
long empty = m.Allocate(0);
Throws<IndexOutOfRangeException>(() => m.ReadI8(empty), "zero-size dereference");
m.Free(empty);
Check(m.LiveAllocations == 0, "all roots released");
long global = m.AllocateGlobal(8);
m.WriteI64(global, 99);
m.FreezeGlobal(global);
Check(m.ReadI64(global) == 99, "frozen global value");
Throws<InvalidOperationException>(() => m.WriteI8(m.Offset(global, 1), 7), "frozen interior write");
Throws<InvalidOperationException>(() => m.Free(global), "global free");
Throws<InvalidOperationException>(() => m.Fill(global, 0, 8), "frozen fill");
Check(m.LiveAllocations == 1, "global root retained for program lifetime");
for (int width = 1; width <= 8; width *= 2) {
    long array = m.AllocateArray(3, width);
    Check(m.ReadI64(array) == 3, "array length");
    Check(m.ReadI64(m.Offset(array, -8)) == 1, "array initial refcount");
    long first = m.Offset(array, 8);
    Check(m.ReadI8(first) == 0, "array zero element");
    m.WriteI8(m.Offset(array, 8 + 2 * width), 91);
    m.RetainHeader(array);
    m.ReleaseArray(array);
    Check(m.ReadI8(m.Offset(array, 8 + 2 * width)) == 91, "retained alias survives release");
    m.ReleaseArray(array);
    Throws<InvalidOperationException>(() => m.ReadI64(array), "released array stale");
}
long emptyArray = m.AllocateArray(0, 8);
Check(m.ReadI64(emptyArray) == 0, "empty array length");
Throws<IndexOutOfRangeException>(() => m.ReadI8(m.Offset(emptyArray, 8)), "empty array element");
m.ReleaseArray(emptyArray);
Throws<ArgumentException>(() => m.AllocateArray(-1, 4), "negative array size");
Throws<OutOfMemoryException>(() => m.AllocateArray(long.MaxValue, 8), "oversized array");
m.ReleaseArray(0);
m.RetainHeader(0);
Check(m.LiveAllocations == 1, "array roots released");

Console.WriteLine("PASS managed logical-memory ABI");
