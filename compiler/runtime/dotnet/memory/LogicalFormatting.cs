// Direct managed counterpart of compiler/runtime/kxfmt.h. The native
// contract selects the first half-even rounded decimal precision that
// round-trips within the target float/double's midpoint interval.
using System;
using System.Globalization;
using System.Numerics;
using System.Text;

namespace ZKotlin.Runtime;

public static class LogicalFormatting
{
    readonly record struct DecimalValue(string Digits, int Exponent);

    static DecimalValue Exact(ulong mantissa, int binaryExponent)
    {
        BigInteger n = mantissa;
        if (binaryExponent >= 0) n <<= binaryExponent;
        else n *= BigInteger.Pow(5, -binaryExponent);
        string digits = n.ToString(CultureInfo.InvariantCulture);
        return new(digits, digits.Length - 1 - Math.Max(0, -binaryExponent));
    }

    static int Compare(string digits, int exponent, DecimalValue other)
    {
        if (exponent != other.Exponent) return exponent.CompareTo(other.Exponent);
        for (int i = 0; i < Math.Max(digits.Length, other.Digits.Length); i++) {
            char a = i < digits.Length ? digits[i] : '0';
            char b = i < other.Digits.Length ? other.Digits[i] : '0';
            if (a != b) return a.CompareTo(b);
        }
        return 0;
    }

    public static string Float(float value) => Format(value, single: true);
    public static string Double(double value) => Format(value, single: false);

    static string Format(double value, bool single)
    {
        if (double.IsNaN(value)) return "NaN";
        ulong bits = unchecked((ulong)BitConverter.DoubleToInt64Bits(value));
        bool negative = (bits >> 63) != 0;
        if (double.IsInfinity(value)) return negative ? "-Infinity" : "Infinity";
        // MIN_VALUE: Kotlin prints the nearer two digits, not the shortest form.
        if (single && Math.Abs((float)value) == float.Epsilon) return negative ? "-1.4E-45" : "1.4E-45";
        if (!single && (bits << 1) == 2) return negative ? "-4.9E-324" : "4.9E-324";
        if (value == 0) return negative ? "-0.0" : "0.0";

        ulong m;
        int e;
        bool lowerTight;
        if (single) {
            uint fb = unchecked((uint)BitConverter.SingleToInt32Bits((float)value));
            int be = (int)((fb >> 23) & 0xff);
            m = fb & 0x7fffff;
            if (be != 0) { m |= 0x800000; e = be - 150; }
            else e = -149;
            lowerTight = m == 0x800000 && be > 1;
        } else {
            int be = (int)((bits >> 52) & 0x7ff);
            m = bits & 0xfffffffffffffUL;
            if (be != 0) { m |= 1UL << 52; e = be - 1075; }
            else e = -1074;
            lowerTight = m == 1UL << 52 && be > 1;
        }
        var exact = Exact(m, e);
        var lo = lowerTight ? Exact(4 * m - 1, e - 2) : Exact(2 * m - 1, e - 1);
        var hi = Exact(2 * m + 1, e - 1);
        bool even = (m & 1) == 0;
        string rounded = "";
        int exponent = exact.Exponent;

        for (int keep = 1; keep <= 17; ++keep) {
            exponent = exact.Exponent;
            string v = exact.Digits;
            if (keep >= v.Length) rounded = v.PadRight(keep, '0');
            else {
                var digits = v[..keep].ToCharArray();
                bool up = v[keep] > '5';
                if (v[keep] == '5') {
                    up = false;
                    for (int i = keep + 1; i < v.Length; i++) if (v[i] != '0') { up = true; break; }
                    if (!up) up = ((digits[^1] - '0') & 1) != 0;
                }
                if (up) {
                    int i = keep - 1;
                    while (i >= 0 && digits[i] == '9') digits[i--] = '0';
                    if (i >= 0) digits[i]++;
                    else { digits[0] = '1'; exponent++; }
                }
                rounded = new string(digits);
            }
            int cl = Compare(rounded, exponent, lo), ch = Compare(rounded, exponent, hi);
            if ((cl > 0 || cl == 0 && even) && (ch < 0 || ch == 0 && even)) break;
        }
        rounded = rounded.TrimEnd('0');
        // Positive finite input never rounds to an empty coefficient.
        if (rounded.Length == 0) throw new InvalidOperationException("invalid decimal coefficient");
        var output = new StringBuilder();
        if (negative) output.Append('-');
        double magnitude = Math.Abs(value);
        if (magnitude >= 1e-3 && magnitude < 1e7) {
            if (exponent >= 0) {
                int whole = exponent + 1;
                if (rounded.Length >= whole) output.Append(rounded.AsSpan(0, whole));
                else output.Append(rounded).Append('0', whole - rounded.Length);
                output.Append('.');
                if (rounded.Length > whole) output.Append(rounded.AsSpan(whole));
                else output.Append('0');
            } else output.Append("0.").Append('0', -exponent - 1).Append(rounded);
        } else {
            output.Append(rounded[0]).Append('.');
            if (rounded.Length > 1) output.Append(rounded.AsSpan(1));
            else output.Append('0');
            output.Append('E').Append(exponent.ToString(CultureInfo.InvariantCulture));
        }
        return output.ToString();
    }
}

public sealed partial class LogicalMemory
{
    public void BuilderR4(long builder, float value) => AppendFormatted(builder, LogicalFormatting.Float(value));
    public void BuilderR8(long builder, double value) => AppendFormatted(builder, LogicalFormatting.Double(value));
    void AppendFormatted(long builder, string text) => Append(builder, Encoding.UTF8.GetBytes(text));
    public static void PrintR4(float value) => Console.Write(LogicalFormatting.Float(value));
    public static void PrintR8(double value) => Console.Write(LogicalFormatting.Double(value));
}
public static partial class Memory
{
    public static void BuilderR4(long builder, float value) => State.BuilderR4(builder, value);
    public static void BuilderR8(long builder, double value) => State.BuilderR8(builder, value);
    public static int BitsOfR4(float value) => BitConverter.SingleToInt32Bits(value);
    public static long BitsOfR8(double value) => BitConverter.DoubleToInt64Bits(value);
    public static float R4OfBits(int bits) => BitConverter.Int32BitsToSingle(bits);
    public static double R8OfBits(long bits) => BitConverter.Int64BitsToDouble(bits);
    public static void PrintR4(float value) => LogicalMemory.PrintR4(value);
    public static void PrintR8(double value) => LogicalMemory.PrintR8(value);
}
