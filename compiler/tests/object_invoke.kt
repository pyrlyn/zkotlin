object Registry { private val m = mutableMapOf<String, Int>(); operator fun set(n: String, v: Int) { m[n] = v }; operator fun invoke() = m.keys.sorted(); operator fun invoke(n: String) = m[n] ?: -1 }
fun main() {
    Registry["b"] = 1; Registry["a"] = 2; println(Registry()); println(Registry("b")); val r = Registry; println(r("z"))
}
