open class Animal(val tag: Int) {
    open fun sound(): Int = tag
}

class Dog(tag: Int) : Animal(tag) {
    override fun sound(): Int = tag + 1
}

interface Greeter {
    fun hi(): Int = 3
}

class Quiet : Greeter

fun speak(g: Greeter): Int = g.hi()

class Box(val n: Int)

object Counter {
    var n: Int = 1
    fun inc(): Int {
        n = n + 1
        return n
    }
}

class Host(val n: Int) {
    companion object {
        fun id(): Int = 7
    }
}

data class Pt(val x: Int, val y: Int)

enum class Color { RED, BLUE }

class Boot {
    val n: Int
    init { n = 4 }
}

value class Id(val n: Int)

fun main() {
    val dog = Dog(10)
    val animal: Animal = dog
    println(animal.sound())
    println(Animal(3).sound())
    println(speak(Quiet()))
    val box = Box(5)
    val same = box
    val other = Box(5)
    println(box === same)
    println(box === other)
    println(box.n)
    println(Counter.inc())
    println(Host.id())
    println(Host(8).n)
    val p = Pt(1, 2)
    println(p.x)
    println(p == Pt(1, 2))
    println(p == Pt(1, 3))
    println(if (Color.RED == Color.BLUE) 0 else 1)
    println(Boot().n)
    println(Id(9).n)
    val a: Any = 1
    val b: Any = 1
    println(a is Int)
    println(b is Int)
    println(a as Int)
    println(b as Int)
}
