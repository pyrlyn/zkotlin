// Destructuring a value whose expression has lambdas.


fun t0() {
    val (p, q) = listOf(1, 2, 3).partition { it > 1 }
    println(p)
    println(q)
}

fun t1() {
    val r = listOf(1, 2, 3).partition { it > 1 }
    println(r.first)
}

fun t2() {
    val (p, q) = Pair(1, 2)
    println("$p $q")
}

fun t3() {
    val (a, b) = listOf(1, 2, 3).partition { it > 1 }
    println("$a $b")
}

fun t4() {
    val (a, b) = listOf(1, 2)
    println("$a $b")
}

fun t5() {
    val pr = listOf(1, 2, 3).partition { it > 1 }
    val (a, b) = pr
    println("$a $b")
}

fun t6() {
    val (a, b) = run { val (c, d) = Pair(1, 2); listOf(c + d).map { val (e, f) = Pair(it, 4); e * f } to "s" }
    println("$a $b")
}

fun t7() {
    var (a, b) = listOf(3, 4).map { it * 2 }
    a++
    println("$a $b")
    val (c, _) = listOf(1, 2).partition { x -> x == 1 }
    println(c)
}

fun t8() {
    for (i in 1..2) { val (l, m) = listOf(i, 5).partition { it < 3 }; println("$l $m") }
}

fun main() {
    t0()
    t1()
    t2()
    t3()
    t4()
    t5()
    t6()
    t7()
    t8()
}
