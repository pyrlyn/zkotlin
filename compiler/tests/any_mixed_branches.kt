fun main(args: Array<String>) { val n = args.size
 val x = if (n > 0) 1 else "s"; println(x); println(if (n > 0) 2 else "t"); if (n > 0) n + 1 else println("u"); val y = when (n) { 0 -> 1.5; else -> "z" }; println(y) }
