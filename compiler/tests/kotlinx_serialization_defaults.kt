// Default `Json` rules: properties equal to their defaults are not written, unknown keys are rejected, enum entries use @SerialName.
import kotlinx.serialization.*
import kotlinx.serialization.json.*
@Serializable sealed interface A
@Serializable @SerialName("b") data class B(val x: Int, val y: Int = x + 1) : A
@Serializable data object O : A
@Serializable enum class K { @SerialName("one") ONE, TWO }
@Serializable class Z(val k: K, val l: List<K> = listOf(K.TWO), val m: Map<String, Int> = mapOf("a" to 1), val d: Double = 1.5, val b: B = B(1))
fun t(f: () -> Any?) { try { println(f()) } catch (e: IllegalArgumentException) { println("rejected") } }
fun main() {
    t { Json.decodeFromString(B.serializer(), """{"x": 1, "z": 2}""") }
    t { Json.decodeFromString(B.serializer(), """{"x": 1, "type": "b"}""") }
    t { Json.decodeFromString(A.serializer(), """{"x": 1, "type": "b", "q": 1}""") }
    t { Json.decodeFromString(A.serializer(), """{"x": 1, "type": "O"}""") }
    t { Json.decodeFromString(O.serializer(), """{}""") }
    t { Json.encodeToString(O.serializer(), O) }
    t { Json.encodeToString(B.serializer(), B(1, 2)) }
    t { Json.encodeToString(B.serializer(), B(1, 3)) }
    t { Json.encodeToString(Z.serializer(), Z(K.ONE)) }
    t { Json.encodeToString(Z.serializer(), Z(K.ONE, listOf(K.ONE), mapOf("a" to 2), 1.0, B(2))) }
    t { Json.decodeFromString(Z.serializer(), """{"k": "one"}""").m["a"] }
    t { Json.decodeFromString(Z.serializer(), """{"k": "ONE"}""") }
}
