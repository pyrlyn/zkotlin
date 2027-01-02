// `contract { }` has no code; `returns...() implies ...` gives smart casts at the call.
@file:OptIn(kotlin.contracts.ExperimentalContracts::class)

import kotlin.contracts.*

fun once(block: () -> Unit) {
    contract {
        callsInPlace(block, InvocationKind.EXACTLY_ONCE)
    }
    block()
}

inline fun <R> twice(first: () -> R, second: (R) -> R): R {
    kotlin.contracts.contract {
        callsInPlace(first, InvocationKind.EXACTLY_ONCE); callsInPlace(second, InvocationKind.EXACTLY_ONCE)
    }
    return second(first())
}

open class Animal(val name: String)
class Dog(name: String, val tricks: Int) : Animal(name)
class Cat(name: String, val lives: Int) : Animal(name) {
    fun isOld(limit: Int?): Boolean {
        contract { returns(true) implies (limit != null) }
        return limit != null && lives < limit
    }
}

sealed class Outcome<out T : Any> {
    data class Done<out T : Any>(val value: T) : Outcome<T>()
    data class Failed(val why: String) : Outcome<Nothing>()
}

fun <T : Any> Outcome<T>.isDone(): Boolean {
    contract {
        returns(true) implies (this@isDone is Outcome.Done<T>)
        returns(false) implies (this@isDone is Outcome.Failed)
    }
    return this is Outcome.Done<T>
}

fun isDog(a: Animal?): Boolean {
    contract { returns(true) implies (a is Dog) }
    return a is Dog
}

// An overload without a contract gives no cast.
fun isDog(name: String): Boolean = name == "Rex"

fun notDog(a: Animal): Boolean {
    contract {
        returns(false) implies (a is Dog)
    }
    return a !is Dog
}

fun demand(condition: Boolean, message: String = "demand failed") {
    contract {
        // The condition itself is the argument.
        returns() implies condition
    }
    if (!condition) throw IllegalStateException(message)
}

fun demandCat(before: Int, a: Any?) {
    contract { returns() implies (a is Cat) }
    if (a !is Cat) throw IllegalStateException("$before: no cat")
}

fun tricksOrNull(a: Animal): Int? {
    contract {
        returnsNotNull() implies (a is Dog)
    }
    return (a as? Dog)?.tricks
}

fun present(x: Int?): Boolean {
    contract { returns(true) implies (x != null) }
    return x != null
}

fun both(a: Any, b: Any): Boolean {
    contract { returns(true) implies (a is String && b is Int) }
    return a is String && b is Int
}

inline fun <reified T> isOf(x: Any?): Boolean {
    contract { returns(true) implies (x is T) }
    return x is T
}

fun describe(a: Animal): String {
    if (isDog(a)) return "dog with ${a.tricks}"
    if (!notDog(a)) return "never ${a.tricks}"
    demandCat(a = a, before = 1)
    return "cat with ${a.lives}"
}

fun result(o: Outcome<String>): String = if (o.isDone()) "done ${o.value.length}" else "failed ${o.why}"

class Kennel {
    val log = ArrayList<String>()
    val first: Animal = Dog("Ada", 3)

    init {
        once { log += "open" }
    }

    fun tricks(): Int {
        val a = first
        demand(a is Dog, "no dog")
        return a.tricks
    }
}

fun main() {
    val x: Int
    once { x = 41 }
    println(x + 1)
    println(twice({ "a" }) { it + "b" })

    val animals = listOf(Dog("Rex", 2), Cat("Tom", 9))
    println(animals.map { describe(it) })
    println(animals.filter { isDog(it) && it.tricks > 1 }.map { it.name })
    println(isDog("Rex"))
    println(Cat("Kit", 1).isOld(3))

    println(result(Outcome.Done("four")))
    println(result(Outcome.Failed("late")))

    val rex = animals[0]
    if (tricksOrNull(rex) != null) println(rex.tricks + 1)
    val tom: Any = animals[1]
    demandCat(2, tom)
    println(tom.lives)
    try {
        demandCat(3, rex)
    } catch (e: IllegalStateException) {
        println(e.message)
    }
    try {
        demand(rex is Cat)
        println(rex.lives)
    } catch (e: IllegalStateException) {
        println(e.message)
    }

    val n: Int? = if (animals.size == 2) 5 else null
    if (present(n)) println(n * 2)
    val s: Any = "seven"
    val i: Any = 7
    if (both(s, i)) println(s.length + i)
    println(if (!both(i, s)) "no" else s)

    if (isOf<String>(s)) println(s.uppercase())
    if (isOf<Cat>(x = tom) && tom.lives == 9) println("nine")

    val kennel = Kennel()
    println("${kennel.log} ${kennel.tricks()}")
}
