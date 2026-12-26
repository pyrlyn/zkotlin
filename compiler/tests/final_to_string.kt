// A data object keeps the final `toString` of its superclass and replaces an open one.
open class Final { final override fun toString() = "final" }
open class Open { override fun toString() = "open" }
abstract class Between : Final()

data object FinalObject : Final()
data object BetweenObject : Between()
data object OpenObject : Open()

fun main() {
    println(FinalObject)
    println(BetweenObject)
    println("$OpenObject")
}
