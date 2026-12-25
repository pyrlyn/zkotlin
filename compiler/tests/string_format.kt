data class P(val i: Int)
fun bad(f: () -> String) { try { println(f()) } catch (e: IllegalArgumentException) { println("error: " + e.message) } }
fun main() {
    val s = "banana"
    val c = 'n'
    println("${s.indexOf('n')} ${s.indexOf('z')} ${s.indexOf(c, 3)} ${s.lastIndexOf('n')} ${s.lastIndexOf(c, 3)} ${s.lastIndexOf("an", 2)} ${s.lastIndexOf("an", -1)}")
    println("${s.contains('b')} ${s.contains('q')} ${s.startsWith('b')} ${s.endsWith('b')} ${s.replace('a', 'o')} ${"a,b,,c".split(',')}")
    println("%d items".format(3))
    println("%5d|%-5d|%05d|%x|%X|%,d|%o".format(42, 42, 42, 255, 255, 1234567, 8))
    println("%x %x %+d % d %(d %(d %08d %,d".format(-1, -1L, 5, 5, -5, 5, -42, -1234567890123L))
    println("%d %d".format(Int.MIN_VALUE, Long.MIN_VALUE))
    println("%.2f|%8.3f|%-8.1f|%f|%.0f|%.0f|%08.2f".format(3.14159, 2.5, 1.25, 1.0, 2.5, 0.5, -3.14159))
    println("%.2f %.2f %.1f %.3f %.0f %.2f %.1f".format(1.005, 0.005, 0.05, 9.9996, 99.5, 0.001, 0.04))
    println("%f %.3f %.1f %,.2f %f %f".format(1.0E10, 1.5E-5, 123456789.987, 1234567.891, 0.0, -0.0))
    println("%e %.2e %.0e %e %e %E".format(12345.678, 0.00012345, 9.5, 0.0, 1.0E100, 9.9999999e-10))
    println("%f %5.1f| %f".format(Double.NaN, Double.POSITIVE_INFINITY, 1.1f))
    println("%s and %10s|%-6s|%b|%c|%%|%S|%.3s|%B".format("a", "b", "c", true, 'z', "up", "abcdef", false))
    println("%s %s %s %s %d".format(P(3), null, 1.5, 7L, null))
    println(String.format("%s=%d", "k", 7L))
    println("%2\$s %1\$s %s".format("a", "b"))
    println("line%nend %5%|%-5%|".format())
    bad { "%d".format("x") }; bad { "%.2f".format(1) }; bad { "%s %s".format(1) }; bad { "%q".format(1) }; bad { "%c".format("s") }
}
