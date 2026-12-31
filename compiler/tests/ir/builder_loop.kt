// A step of the loop reads one byte of the builder; a copy of the text per step makes the loop quadratic.
// IR count: call i32 @rt_sb_byte\(ptr
// IR-NOT count: @rt_sb_tostring
fun count(b: StringBuilder): Int {
    var n = 0
    for (c in b) if (c == 'e') n++
    return n
}

fun main() {
    println(count(StringBuilder("eve")))
}
