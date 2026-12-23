fun main() {
 val c = mutableMapOf("a" to 1)
 c["b"] = (c["b"] ?: 0) + 5
 println(c["a"].toString() + c["b"])
 val d = HashMap<String, Int>()
 println(d["x"] ?: 7)
}
