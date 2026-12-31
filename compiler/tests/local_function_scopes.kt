class Scopes {
    fun run(flag: Boolean) {
        fun value(): Int = 1
        println(value())
        if (flag) {
            println(value())
            fun value(): Int = 2
            println(value())
        } else {
            fun value(): Int = 3
            println(value())
        }
        println(value())
    }
}

fun main() {
    Scopes().run(true)
    Scopes().run(false)
}
