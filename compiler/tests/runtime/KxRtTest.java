// Unit tests of the --target jvm runtime (compiler/runtime/jvm/KxRt.java): the libc functions that C sources
// linked with --link reach directly. Run by compiler/tests/runtime/run.sh when java 21+ is on PATH.
public final class KxRtTest {
    private static int failures;

    private static void check(boolean ok, String what) {
        if (!ok) { failures++; System.out.println("FAIL " + what); }
    }

    private static long strtoull(String s, long end) { return KxRt.strtoull(KxRt.cstr(s), end, 10); }
    private static long strtoll(String s, long end) { return KxRt.strtoll(KxRt.cstr(s), end, 10); }

    public static void main(String[] args) {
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
