// `x::class` of a value whose static type is an interface or a class with subclasses: the class it has at run time.
interface Shape { val area: Double }
data class Square(val side: Double) : Shape { override val area get() = side * side }
data class Rect(val a: Double, val b: Double) : Shape { override val area get() = a * b }

open class Animal
open class Dog : Animal()
class Puppy : Dog()

sealed class Result2 {
    class Ok(val v: Int) : Result2()
    object Failed : Result2()
}

class Box<T>(val v: T) : Shape { override val area get() = 0.0 }

fun next(log: MutableList<String>): Animal { log.add("next"); return Puppy() }

fun main() {
    val shapes: List<Shape> = listOf(Square(2.0), Rect(1.0, 3.0), Square(1.0), Box("x"))
    println(shapes.map { it::class.simpleName })
    println(shapes.groupBy { it::class.simpleName }.mapValues { it.value.size })
    println(shapes[0]::class == shapes[2]::class)
    println(shapes[0]::class == Square::class)
    val pets: List<Animal> = listOf(Animal(), Dog(), Puppy())
    for (p in pets) println(p::class.simpleName)
    val results: List<Result2> = listOf(Result2.Ok(1), Result2.Failed)
    for (r in results) println("${r::class.simpleName} ${r::class.qualifiedName}")
    val log = mutableListOf<String>()
    println("${next(log)::class.simpleName} $log")
}
