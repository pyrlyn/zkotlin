val m = mutableMapOf<String, Any>("a" to 1, "b" to "x")
@Suppress("UNCHECKED_CAST") fun <T : Any> get(k: String): T? = m[k] as T?
class R { @Suppress("UNCHECKED_CAST") fun <T : Any> get(k: String): T? = m[k] as T?; @Suppress("UNCHECKED_CAST") fun <T> req(k: String): T = m[k] as T }
fun f(s: String?) = println(s)
fun main() { val b: String? = get("b"); println(b); val c: String? = R().get("b"); println(c); f(R().get("b")); val i: Int = R().req("a"); println(i + 1); val j: Int? = R().get("a"); println(j) }
