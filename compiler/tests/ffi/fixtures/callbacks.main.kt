var total = 0

fun main() {
    val k = 10
    println(cb_apply({ v -> v * k }, 2))
    println(cb_fold({ acc, i -> acc + i }, 5))
    cb_each({ v -> total += v }, 4)
    println(total)
    println(cb_twice({ d -> d * 1.5 }, 2.0))
    println(cb_compose({ v -> v + 1 }, { v -> v * 3 }, 5))
    println(cb_apply({ v -> cb_apply({ w -> w + v }, 0) }, 1))
}
