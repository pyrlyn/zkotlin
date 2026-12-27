fun main() = listOf(1, 2).forEach { val x by lazy { it * 2 }; lateinit var s: String; s = "s$x"; println(s) }
