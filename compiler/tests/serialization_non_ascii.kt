// Non-ASCII text in JSON.
import kotlinx.serialization.*
import kotlinx.serialization.json.*
@Serializable data class P(val name: String)
fun main() { val s = Json.encodeToString(P.serializer(), P("Zoë \"é\"")); println(s); println(Json.decodeFromString(P.serializer(), s)); println(Json.encodeToString(P.serializer(), P("日本"))) }
