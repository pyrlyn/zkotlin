using ZKotlin.Runtime;

static class FormatOracle
{
    static ulong Next(ref ulong state)
    {
        state ^= state << 13;
        state ^= state >> 7;
        state ^= state << 17;
        return state;
    }
    static void D(ulong bits) =>
        Console.WriteLine(FormattableString.Invariant($"d{bits:x16}:{LogicalFormatting.Double(BitConverter.Int64BitsToDouble(unchecked((long)bits)))}"));
    static void F(uint bits) =>
        Console.WriteLine(FormattableString.Invariant($"f{bits:x8}:{LogicalFormatting.Float(BitConverter.Int32BitsToSingle(unchecked((int)bits)))}"));

    public static void Run()
    {
        foreach (ulong b in new ulong[] {
            0, 0x8000000000000000, 1, 0x000fffffffffffff, 0x0010000000000000,
            0x3f50624dd2f1a9fb, 0x3f50624dd2f1a9fc, 0x416312cfffffffff,
            0x416312d000000000, 0x7fefffffffffffff, 0x7ff0000000000000,
            0xfff0000000000000, 0x7ff8000000000000 }) D(b);
        foreach (uint b in new uint[] {
            0, 0x80000000, 1, 0x007fffff, 0x00800000, 0x3a83126e,
            0x3a83126f, 0x4b18967f, 0x4b189680, 0x7f7fffff, 0x7f800000,
            0xff800000, 0x7fc00000 }) F(b);
        ulong state = 0x9e3779b97f4a7c15;
        for (int i = 0; i < 10_000; ++i) {
            D(Next(ref state));
            F((uint)Next(ref state));
        }
    }
}
