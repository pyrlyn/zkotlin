fun f(): Int { val r = try { listOf(1)[3] } catch (e: IndexOutOfBoundsException) { 7 }; return r }
fun g(): Int = try { listOf(1, 2).get(3) } catch (e: IndexOutOfBoundsException) { 7 }
fun h(): Int = try { listOf(1, 2).first { it > 5 } } catch (e: NoSuchElementException) { 8 }
fun m(): Int = try { mapOf(1 to 2).getValue(3) } catch (e: NoSuchElementException) { 9 }
fun a(): Int = try { intArrayOf(1)[4] } catch (e: IndexOutOfBoundsException) { 10 }
fun main() { println(f()); println(g()); println(h()); println(m()); println(a()) }
