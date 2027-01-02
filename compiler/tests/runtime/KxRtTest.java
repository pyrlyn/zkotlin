// Unit tests of the --target jvm runtime (compiler/runtime/jvm/KxRt.java): the libc functions that C sources
// linked with --link reach directly. Run by compiler/tests/runtime/run.sh when java 21+ is on PATH.
public final class KxRtTest {
    private static int failures;

    private static void check(boolean ok, String what) {
        if (!ok) { failures++; System.out.println("FAIL " + what); }
    }

    private static long strtoull(String s, long end) { return KxRt.strtoull(KxRt.cstr(s), end, 10); }
    private static long strtoll(String s, long end) { return KxRt.strtoll(KxRt.cstr(s), end, 10); }

    /** The value of strtod of [s], or NaN when it did not stop after [used] bytes. */
    private static double strtod(String s, int used) {
        long p = KxRt.cstr(s), end = KxRt.malloc(8);
        double d = KxRt.strtod(p, end);
        return KxRt.U.getLong(end) == p + used ? d : Double.NaN;
    }

    private static String printf(String fmt, double d) {
        KxRt.Buf b = KxRt.format(KxRt.cstr(fmt), new long[] { Double.doubleToRawLongBits(d) });
        return new String(b.a, 0, b.n, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    /** The text of the file [path] after writing [first], seeking to [at] and writing [second]. */
    private static String written(long path, String mode, String first, long at, String second) throws java.io.IOException {
        long f = KxRt.fopen(path, KxRt.cstr(mode));
        KxRt.fwrite(KxRt.cstr(first), 1, first.length(), f);
        KxRt.fseek(f, at, 0);
        KxRt.fwrite(KxRt.cstr(second), 1, second.length(), f);
        KxRt.fclose(f);
        return java.nio.file.Files.readString(java.nio.file.Path.of(KxRt.jstr(path)));
    }

    public static void main(String[] args) throws java.io.IOException {
        // aligned_alloc / posix_memalign blocks go back through free and realloc (free used to release an address
        // inside the block, which glibc aborts on).
        for (long align : new long[] { 16, 32, 64, 128, 256, 4096 }) {
            for (int n = 1; n < 200; n += 37) {
                long p = KxRt.aligned_alloc(align, n);
                check((p & (align - 1)) == 0, "aligned_alloc(" + align + ", " + n + ") is aligned");
                for (int i = 0; i < n; i++) KxRt.U.putByte(p + i, (byte) i);
                long q = KxRt.realloc(p, n + 3000);
                boolean same = true;
                for (int i = 0; i < n; i++) same &= KxRt.U.getByte(q + i) == (byte) i;
                check(same, "realloc of an aligned_alloc(" + align + ", " + n + ") block keeps its bytes");
                KxRt.free(q);
                KxRt.free(KxRt.aligned_alloc(align, n));
            }
        }
        long out = KxRt.malloc(8);
        check(KxRt.posix_memalign(out, 64, 40) == 0, "posix_memalign succeeds");
        KxRt.free(KxRt.U.getLong(out));
        KxRt.free(out);

        // strtoull / strtoul take the whole unsigned range; out of range is ULLONG_MAX.
        check(strtoull("18446744073709551615", 0) == -1L, "strtoull(ULLONG_MAX)");
        check(strtoull("9223372036854775808", 0) == Long.MIN_VALUE, "strtoull(2^63)");
        check(strtoull("18446744073709551616", 0) == -1L, "strtoull(2^64) saturates");
        check(strtoull("-1", 0) == -1L, "strtoull(-1) is ULLONG_MAX");
        check(KxRt.strtoul(KxRt.cstr("ffffffffffffffff"), 0, 16) == -1L, "strtoul of 16 hex f");
        // strtoll keeps its signed limits.
        check(strtoll("9223372036854775807", 0) == Long.MAX_VALUE, "strtoll(LLONG_MAX)");
        check(strtoll("9223372036854775808", 0) == Long.MAX_VALUE, "strtoll(2^63) saturates");
        check(strtoll("-9223372036854775808", 0) == Long.MIN_VALUE, "strtoll(LLONG_MIN)");
        check(strtoll("-9223372036854775809", 0) == Long.MIN_VALUE, "strtoll below LLONG_MIN saturates");
        check(strtoll("99999999999999999999999", 0) == Long.MAX_VALUE, "strtoll of 23 digits saturates");
        check(KxRt.strtoll(KxRt.cstr("0x7f"), 0, 0) == 127, "strtoll base 0 hex");
        check(KxRt.strtoll(KxRt.cstr("017"), 0, 0) == 15, "strtoll base 0 octal");
        // C white space before the number, and the end pointer after it.
        long end = KxRt.malloc(8), s = KxRt.cstr("\r\f\u000b 42x");
        check(KxRt.strtoll(s, end, 10) == 42 && KxRt.U.getLong(end) == s + 6, "strtoll skips C white space");
        s = KxRt.cstr("abc");
        check(KxRt.strtoll(s, end, 10) == 0 && KxRt.U.getLong(end) == s, "strtoll without digits");

        // calloc whose size does not fit a size_t gives NULL instead of a small block.
        check(KxRt.calloc(1L << 33, 1L << 33) == 0, "calloc with an overflowing size is NULL");
        long z = KxRt.calloc(3, 5);
        boolean zero = true;
        for (int i = 0; i < 15; i++) zero &= KxRt.U.getByte(z + i) == 0;
        check(z != 0 && zero, "calloc clears its block");

        // A size_t from 2^63 arrives as a negative long: no block is that large (it used to index the free lists).
        check(KxRt.malloc(-1L) == 0, "malloc(SIZE_MAX) is NULL");
        check(KxRt.malloc(Long.MIN_VALUE) == 0, "malloc(2^63) is NULL");
        check(KxRt.malloc(Long.MAX_VALUE) == 0, "malloc(2^63 - 1) is NULL");
        check(KxRt.calloc(1, Long.MIN_VALUE) == 0, "calloc(1, 2^63) is NULL");
        for (int n : new int[] { 8, 5000 }) { // a pooled and a system block
            long p = KxRt.malloc(n);
            KxRt.U.putLong(p, 0x1122334455667788L);
            check(KxRt.realloc(p, -1L) == 0 && KxRt.realloc(p, Long.MAX_VALUE) == 0, "realloc of " + n + " bytes to SIZE_MAX is NULL");
            check(KxRt.U.getLong(p) == 0x1122334455667788L, "a failed realloc keeps the block of " + n + " bytes");
            KxRt.free(p);
        }

        // Append mode writes at the end of the file, also after an fseek; other modes write where fseek went.
        long path = KxRt.cstr(java.nio.file.Files.createTempFile("kxrt", ".txt").toString());
        check(written(path, "w", "abc", 0, "X").equals("Xbc"), "fopen w writes at the position");
        check(written(path, "a", "de", 0, "f").equals("Xbcdef"), "fopen a writes at the end after fseek");
        check(written(path, "r+", "A", 2, "C").equals("AbCdef"), "fopen r+ writes at the position");
        java.nio.file.Files.delete(java.nio.file.Path.of(KxRt.jstr(path)));

        // Hexadecimal floating point: strtod reads it, %a writes it as glibc does.
        check(strtod("0x1p3", 5) == 8.0 && strtod("-0X1.8P+1x", 9) == -3.0, "strtod of 0x1p3 and -0x1.8p+1");
        check(strtod("0xff.8", 6) == 255.5 && strtod("0x.8p1", 6) == 1.0, "strtod of hex digits without an exponent or integer part");
        check(strtod("0x", 1) == 0.0 && strtod("0xg", 1) == 0.0 && strtod("0x1p+", 3) == 1.0, "strtod stops before an incomplete hex number");
        check(KxRt.strtof(KxRt.cstr("0x1.000001p0"), 0) == 1f && KxRt.strtof(KxRt.cstr("0x1.000003p0"), 0) == 1.0000002f, "strtof rounds hex ties to even");
        check(printf("%a", 1.0).equals("0x1p+0") && printf("%a", 1.5).equals("0x1.8p+0"), "%a of 1.0 and 1.5");
        check(printf("%a", -0.1).equals("-0x1.999999999999ap-4") && printf("%A", 255.5).equals("0X1.FFP+7"), "%a of -0.1, %A");
        check(printf("%a", 0.0).equals("0x0p+0") && printf("%a", Double.MIN_VALUE).equals("0x0.0000000000001p-1022"), "%a of 0 and a subnormal");
        check(printf("%.1a", 1.03125).equals("0x1.0p+0") && printf("%.1a", 1.09375).equals("0x1.2p+0") && printf("%.0a", 1.75).equals("0x2p+0"), "%.1a rounds ties to even");
        check(printf("%#a", 1.0).equals("0x1.p+0") && printf("%.15a", 1.5).equals("0x1.800000000000000p+0"), "%#a and a precision beyond the digits");
        check(printf("%012a", -1.5).equals("-0x0001.8p+0") && printf("%-9a|", 2.0).equals("0x1p+1   |"), "%a padded");
        check(printf("%5a", Double.POSITIVE_INFINITY).equals("  inf"), "%a of infinity");

        // strtod stops at digits of other scripts (it used to throw NumberFormatException out of the program).
        s = KxRt.cstr("12\u0663");
        check(KxRt.strtod(s, end) == 12.0 && KxRt.U.getLong(end) == s + 2, "strtod stops before an Arabic-Indic digit");
        s = KxRt.cstr("\u0661.5");
        check(KxRt.strtod(s, end) == 0.0 && KxRt.U.getLong(end) == s, "strtod of an Arabic-Indic digit reads nothing");
        s = KxRt.cstr("1e\u0663");
        check(KxRt.strtod(s, end) == 1.0 && KxRt.U.getLong(end) == s + 1, "strtod ignores an exponent of other digits");

        // gettimeofday: tv_usec is a whole 8-byte word on LP64 Linux.
        long tv = KxRt.malloc(16);
        KxRt.U.putLong(tv + 8, -1L);
        KxRt.gettimeofday(tv, 0);
        long usec = KxRt.U.getLong(tv + 8);
        check(usec >= 0 && usec < 1_000_000, "gettimeofday writes all of tv_usec (got " + usec + ")");

        if (failures != 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("KxRt tests passed");
    }
}
