// s[i] past the end used to load past the NUL (undefined). It throws, like an array index.
fun main() {
    try { println("ab"[5]) } catch (e: IndexOutOfBoundsException) { println(e.message) }
    try { println("ab"[-1]) } catch (e: IndexOutOfBoundsException) { println(e.message) }
    println("ab"[0])
    println("ab"[1])
}
