var trace = ""
class Target {
    companion {
        val value = run { trace += "C"; 7 }
    }
}
companion fun Target.answer() = 42
companion val Target.tag: String = "X"
companion fun Target.read() = value

fun main() {
    println(Target.answer())
    println(Target.tag + trace)
    println(Target.read())
    println(trace)
}
