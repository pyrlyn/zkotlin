// enumValues / enumEntries / enumValueOf with a class written out and with a reified type parameter.
import kotlin.enums.enumEntries

enum class Color { RED, GREEN }
enum class Size(val cm: Int) { SMALL(10), LARGE(50) }

inline fun <reified T : Enum<T>> names(): List<String> = enumValues<T>().map { it.name }
inline fun <reified T : Enum<T>> parse(s: String): T? = try { enumValueOf<T>(s) } catch (e: IllegalArgumentException) { null }

fun main() {
    println(enumValues<Color>().size)
    println(enumValueOf<Color>("GREEN"))
    println("${names<Color>()} ${names<Size>()}")
    println("${parse<Size>("LARGE")?.cm} ${parse<Color>("LARGE")}")
    for (s in enumEntries<Size>()) println("$s ${s.ordinal} ${s.cm}")
}
