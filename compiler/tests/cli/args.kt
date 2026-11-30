// `main(args)` indexing. Not in tests/*.kt: the golden loop does not pass argv, and the JVM
// target of that loop would compile this file without the arguments the output depends on.
fun main(args: Array<String>) {
    println(args.size)
    var i = 0
    while (i < args.size) {
        val s = args[i]
        println(s)
        i++
    }
}
