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
if (args.Length == 1 && args[0] == "--format") {
    FormatOracle.Run();
    return;
}
if (args.Length == 1 && args[0] == "--bench") {
    MemoryBenchmark.Run();
    return;
}
MemoryBenchmark.Check();
Check(LogicalFormatting.Double(-0.0) == "-0.0", "negative zero formatting");
Check(LogicalFormatting.Double(double.NaN) == "NaN", "NaN formatting");
Check(LogicalFormatting.Double(1e7) == "1.0E7", "scientific threshold");
Check(LogicalFormatting.Double(0.001) == "0.001", "plain threshold");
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
long literalRoot = m.AllocateGlobal(16);
m.WriteI64(literalRoot, 1L << 62);
long literal = m.Offset(literalRoot, 8);
m.InitBytes(literal, "41D096F09F988000");
m.MarkStringLiteral(literalRoot);
Check(m.StringLength(literal) == 7 && m.StringHash(literal) == 4714520, "UTF8 length/UTF16 hash");
m.RetainHeader(literal); m.ReleaseString(literal);
Check(m.ReadI64(literalRoot) == 1L << 62, "immortal refcount is stable");
Throws<InvalidOperationException>(() => m.WriteI8(literal, 0), "immutable literal");
var listMemory = new LogicalMemory();
long scalar = listMemory.NewList(false);
listMemory.ListAdd(scalar, long.MinValue, false);
Check(listMemory.ListSet(scalar, 0, 42, false) == long.MinValue, "scalar slot assignment");
Check(listMemory.ListGet(scalar, 0, false) == 42 && listMemory.ListSize(scalar) == 1, "scalar slot load");
Throws<IndexOutOfRangeException>(() => listMemory.ListGet(scalar, -1, false), "negative list index");
Throws<IndexOutOfRangeException>(() => listMemory.ListSet(scalar, 1, 0, false), "list end");
Throws<InvalidOperationException>(() => listMemory.ListGet(scalar, 0, true), "scalar as reference list");
Throws<InvalidOperationException>(() => listMemory.PackString(scalar), "list as String");
listMemory.ListRelease(scalar);
Throws<InvalidOperationException>(() => listMemory.ListSize(scalar), "stale list");
long listInput = listMemory.Allocate(4);
listMemory.InitBytes(listInput, "61626300");
long item = listMemory.StringFromC(listInput);
long replacement = listMemory.StringFromC(listInput);
listMemory.Free(listInput);
long refs = listMemory.NewList(true);
listMemory.ListAdd(refs, listMemory.PackString(item), true);
listMemory.ListAdd(refs, 0, true);
listMemory.RetainPlain(refs);
listMemory.ListRelease(refs);
Check(listMemory.ListGet(refs, 1, true) == 0, "nullable slot");
Check(listMemory.UnpackString(listMemory.ListGet(refs, 0, true)) == item, "borrowed slot");
Throws<InvalidOperationException>(() => listMemory.ListAdd(refs, 123, true), "numeric slot as reference");
Throws<InvalidOperationException>(() => listMemory.ListSet(refs, 0, 0, false), "reference as scalar list");
long old = listMemory.ListSet(refs, 0, replacement, true);
Check(old == item, "set transfers old reference");
listMemory.ReleaseString(old);
Throws<InvalidOperationException>(() => listMemory.UnpackString(old), "stale released slot");
listMemory.ListRelease(refs);
Throws<InvalidOperationException>(() => listMemory.UnpackString(replacement), "final release owns replacement");
Check(listMemory.LiveAllocations == 0, "list roots and transferred strings released");
long obj = listMemory.Allocate(8);
int drops = 0;
var previous = Memory.ReleaseObject;
Memory.ReleaseObject = handle => { if (handle != 0) { drops++; listMemory.Free(handle); } };
long objects = listMemory.NewObjectList();
listMemory.ListAddRef(objects, obj);
listMemory.ListAddRef(objects, 0);
Throws<InvalidOperationException>(() => listMemory.ListGet(objects, 0, false), "object as scalar");
Throws<InvalidOperationException>(() => listMemory.ListSet(objects, 0, 42, false), "overwrite object with scalar");
Throws<InvalidOperationException>(() => listMemory.ListAdd(objects, 42, false), "append scalar to object list");
listMemory.RetainPlain(objects);
listMemory.ListRelease(objects);
Check(drops == 0 && listMemory.ListGetRef(objects, 0) == obj, "shared object list keeps elements");
listMemory.ListRelease(objects);
Check(drops == 1, "final object list releases elements");
long map = listMemory.MapNew(false);
listMemory.MapPut(map, 1, 10);
listMemory.MapPut(map, 2, 20);
listMemory.MapPut(map, 1, 11);
Check(listMemory.MapGet(map, 1) == 11 && listMemory.MapSize(map) == 2, "map overwrite");
Check(listMemory.MapRemove(map, 2, -1) == 20, "map remove returns value");
Check(listMemory.MapSize(map) == 1 && listMemory.MapEnd(map) == 2 && listMemory.MapLive(map, 1) == 0, "map hole");
Throws<NullReferenceException>(() => listMemory.MapGet(map, 9), "missing map key");
listMemory.MapRelease(map);
long ownedObject = listMemory.Allocate(8);
long objectsMap = listMemory.MapNew(false);
listMemory.MapSetValues(objectsMap, LogicalMemory.MapValuesObject);
listMemory.MapPut(objectsMap, 1, ownedObject);
long replaced = listMemory.Allocate(8);
listMemory.MapPut(objectsMap, 1, replaced);
Check(drops == 2 && listMemory.MapGet(objectsMap, 1) == replaced, "map releases overwritten object");
listMemory.MapRelease(objectsMap);
Check(drops == 3 && listMemory.LiveAllocations == 0, "map release drops the last object");
Memory.ReleaseObject = previous;
Throws<ArgumentException>(() => m.ThrowKnown("java.lang.IllegalArgumentException", literal), "known argument exception");
Throws<NullReferenceException>(() => m.ThrowKnown("java.lang.NullPointerException", 0), "known null exception");
Throws<ArithmeticException>(() => m.ThrowKnown("java.lang.ArithmeticException", literal), "known arithmetic exception");
Throws<FormatException>(() => m.ThrowKnown("java.lang.NumberFormatException", literal), "known number format exception");
Throws<InvalidOperationException>(() => m.ThrowKnown("Custom", 0), "unknown class");
Throws<InvalidOperationException>(() => m.Panic(literal), "dynamic panic");
Throws<ArgumentException>(() => LogicalMemory.BadStep(-2), "invalid step");
long owned = m.StringFromC(literal);
m.RetainHeader(owned);
m.ReleaseString(owned);
Check(m.StringEquals(owned, literal) == 1, "owned string alias");
m.ReleaseString(owned);
Throws<InvalidOperationException>(() => m.StringLength(owned), "released string stale");
Check(m.StringEquals(0, 0) == 1 && m.StringEquals(literal, 0) == 0 && m.StringHash(0) == 0, "null string semantics");
long unterminated = m.Allocate(2);
m.WriteI16(unterminated, 0x4142);
Throws<InvalidOperationException>(() => m.StringLength(unterminated), "unterminated C string");
m.Free(unterminated);
long builder = m.BuilderNew();
m.BuilderString(builder, literal);
m.BuilderInt(builder, -42);
m.BuilderBool(builder, 1);
Check(m.BuilderLength(builder) == 14, "builder byte length");
Check(m.BuilderByte(builder, 0) == m.ReadI8(literal) && m.BuilderByte(builder, 13) == 'e', "builder byte read");
Throws<IndexOutOfRangeException>(() => m.BuilderByte(builder, 14), "builder byte bound");
m.BuilderSetLength(builder, 1);
m.BuilderSetLength(builder, 4);
long padded = m.BuilderToString(builder);
Check(m.BuilderLength(builder) == 4 && m.StringLength(padded) == 1, "builder NUL padding and C length");
m.ReleaseString(padded);
m.BuilderSetLength(builder, 0);
m.BuilderChar(builder, 0xd800);
long invalid = m.BuilderDone(builder);
Check(m.StringLength(invalid) == 3 && m.StringHash(invalid) == 55296, "surrogate byte contract");
Check(m.ReadI8(invalid) == 0xed && m.ReadI8(m.Offset(invalid, 1)) == 0xa0 &&
    m.ReadI8(m.Offset(invalid, 2)) == 0x80, "native raw surrogate bytes");
m.ReleaseString(invalid);
builder = m.BuilderNew();
m.BuilderChar(builder, 0xdcc3); m.BuilderChar(builder, 0xdca9);
long rejoined = m.BuilderDone(builder);
Check(m.StringLength(rejoined) == 2 && m.StringHash(rejoined) == 0xe9, "bytes of a character are written back as they were");
m.ReleaseString(rejoined);
Throws<InvalidOperationException>(() => m.BuilderLength(builder), "done consumed builder");
Check(m.LiveAllocations == 2, "string roots released except globals");

var exc = new LogicalMemory();
long raw = exc.Allocate(4);
exc.InitBytes(raw, "686900");
long ownedMessage = exc.StringFromC(raw);
exc.Free(raw);
long argument = exc.ExceptionNew(LogicalMemory.ExcIllegalArgument, ownedMessage, 0);
exc.ReleaseString(ownedMessage);
Check(exc.ReadI64(exc.Offset(argument, LogicalMemory.ExcClass)) == LogicalMemory.ExcIllegalArgument, "exception class id");
Check(exc.StringEquals(exc.ReadPointer(exc.Offset(argument, LogicalMemory.ExcMessage)), ownedMessage) == 1, "borrowed message");
Throws<InvalidOperationException>(() => exc.WriteI64(exc.Offset(argument, LogicalMemory.ExcMessage), 0), "immutable message");
Check(LogicalMemory.ExceptionIsA(LogicalMemory.ExcIllegalArgument, LogicalMemory.ExcRuntime), "argument is runtime");
Check(LogicalMemory.ExceptionIsA(LogicalMemory.ExcNumberFormat, LogicalMemory.ExcIllegalArgument), "format is argument");
Check(LogicalMemory.ExceptionIsA(LogicalMemory.ExcArrayIndex, LogicalMemory.ExcIndex), "array index is index");
Check(!LogicalMemory.ExceptionIsA(LogicalMemory.ExcAssertion, LogicalMemory.ExcException), "error is not exception");
Check(!LogicalMemory.ExceptionIsA(0, LogicalMemory.ExcThrowable), "unknown id is not throwable");
Check(LogicalMemory.ExceptionIsA(LogicalMemory.ExcCancellation, LogicalMemory.ExcIllegalState), "cancellation is illegal state");
Check(LogicalMemory.ExceptionIsA(LogicalMemory.ExcTimeoutCancellation, LogicalMemory.ExcCancellation), "timeout is cancellation");
Check(LogicalMemory.ExceptionIsA(LogicalMemory.ExcFlowAbort, LogicalMemory.ExcCancellation), "flow abort is cancellation");
Check(LogicalMemory.ExceptionIsA(LogicalMemory.ExcClosedReceive, LogicalMemory.ExcIllegalState), "closed receive is illegal state");
Check(!LogicalMemory.ExceptionIsA(LogicalMemory.ExcIllegalState, LogicalMemory.ExcCancellation), "illegal state is not cancellation");
Throws<InvalidOperationException>(() => exc.ExceptionNew(0, 0, 0), "unknown class");
long shared = exc.ExceptionNew(LogicalMemory.ExcIllegalState, 0, 0);
long left = exc.ExceptionNew(LogicalMemory.ExcThrowable, 0, shared);
long right = exc.ExceptionNew(LogicalMemory.ExcThrowable, 0, shared);
exc.ExceptionRelease(shared);
exc.ExceptionRelease(left);
Check(exc.ReadI64(exc.Offset(shared, LogicalMemory.ExcRc)) == 1, "shared cause survives one owner");
exc.ExceptionRelease(right);
Throws<InvalidOperationException>(() => exc.ReadI64(shared), "shared cause released with last owner");
int liveBeforeThrow = exc.LiveAllocations;
try { exc.ThrowException(argument); throw new Exception("throw returned"); }
catch (ArgumentException thrown) { Check(thrown.Message == "hi", "throw copies message then consumes the record"); }
catch (Exception thrown) { throw new Exception("throw kind " + thrown.GetType().Name + " " + thrown.Message); }
Check(exc.LiveAllocations == liveBeforeThrow - 2, "throw consumed record and owned message");
Check(exc.LiveAllocations == 0, "exception roots released");

var chain = new LogicalMemory();
const int CauseChainLength = 4096;
long tip = 0;
for (int link = 0; link < CauseChainLength; link++)
{
    long next = chain.ExceptionNew(LogicalMemory.ExcException, 0, tip);
    if (tip != 0) chain.ExceptionRelease(tip);
    tip = next;
}
chain.ExceptionRelease(tip);
Check(chain.LiveAllocations == 0, "iterative cause cleanup");

Console.WriteLine("PASS managed logical-memory ABI");
