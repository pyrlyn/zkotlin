interface Tx { fun <T> run(block: () -> T): T }
class Log : Tx { val l = mutableListOf<String>(); override fun <T> run(block: () -> T): T { l += "begin"; l.add("x"); return block() } }
interface Ty { fun run(block: () -> Int): Int }
class Log2 : Ty { val l = mutableListOf<String>(); override fun run(block: () -> Int): Int { l += "begin"; try { return block() } finally { l += "end" } } }
class Log3 { val l = mutableListOf<String>(); fun <T> run(block: () -> T): T { l += "begin"; try { return block() } finally { l += "end" } } }
fun main() { val a = Log(); a.run { 1 }; println(a.l); val t: Tx = a; t.run { 2 }; println(a.l); val b = Log2(); b.run { 1 }; println(b.l); val c = Log3(); c.run { 1 }; println(c.l) }
