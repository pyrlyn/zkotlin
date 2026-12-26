fun bad(): Int = throw IllegalStateException("i")
fun text(n: Int) = "abc$n"
fun f(): Int = try { listOf(text(1), text(2))[bad()].length } catch (e: IllegalStateException) { 1 }
fun g(): Int = try { listOf(text(1))[4].length } catch (e: IndexOutOfBoundsException) { 2 }
fun h(): Int = try { text(1)[9].code } catch (e: IndexOutOfBoundsException) { 3 }
fun i(): Int = try { arrayOf(text(1), text(2))[2].length } catch (e: IndexOutOfBoundsException) { 4 }
fun j(): Int = try { mapOf(1 to text(1))[bad()]!!.length } catch (e: IllegalStateException) { 5 }
fun k(): Int = try { mutableListOf(1).set(bad(), 2) } catch (e: IllegalStateException) { 6 }
fun l(): Int = try { val x = mutableListOf(1); x[3] = 2; 0 } catch (e: IndexOutOfBoundsException) { 7 }
fun m(): Int = try { mutableListOf(1).removeAt(4) } catch (e: IndexOutOfBoundsException) { 8 }
fun main() { println(listOf(f(), g(), h(), i(), j(), k(), l(), m())); println(runCatching { listOf(1)[3] }.isFailure) }
