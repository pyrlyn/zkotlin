class Dog(val name: String)

class Kennel(var dogs: List<Dog>)

data class Pt(val x: Int)

enum class Color { RED, GREEN, BLUE }

fun names(xs: List<Dog>): String {
    var s = ""
    for (d in xs) s += d.name
    return s
}

fun main() {
    val nums = mutableListOf(1, 2, 3)
    println(nums.size)
    println(nums[0])
    var sum = 0
    for (n in nums) sum += n
    println(sum)
    println(nums.removeAt(1))
    println(nums.size)
    println(listOf(1, 2).contentEquals(listOf(1, 2)))
    println(listOf(1, 2).contentEquals(listOf(2, 1)))

    val words = listOf("a", null, "b")
    println(words.size)
    println(words[0])
    println(words[1])
    println(words[2])
    val any = listOf<Any>(1, "a", null)
    println(any.size)
    println(any[0])
    println(any[1])
    println(any[2])

    val nested = listOf(listOf(1), listOf(2, 3))
    println(nested.size)
    println(nested[1][0])

    val dogs = listOf(Dog("a"), Dog("b"))
    println(names(dogs))
    println(dogs[1].name)
    val kennel = Kennel(dogs)
    println(kennel.dogs[0].name)
    kennel.dogs = listOf(Dog("r"))
    println(kennel.dogs[0].name)

    println(Color.values().size)
    for (c in Color.entries) println("${c.ordinal}${c.name}")
    println(Color.RED.name)

    val points = setOf(Pt(1), Pt(1), Pt(2))
    println(points.size)
    println(points.contains(Pt(2)))
    println(points.contains(Pt(3)))
    var ps = ""
    for (p in points) ps += p.x
    println(ps)

    val ints = setOf(1, 2, 1, 3)
    println(ints.size)
    var ss = ""
    for (x in ints) ss += x
    println(ss)

    val m = mutableMapOf(1 to "a", 2 to "b")
    println(m.size)
    println(m[1])
    println(m.containsKey(3))
    var ms = ""
    for ((k, v) in m) ms += "$k$v"
    println(ms)
    println(m.remove(1))
    println(m.size)
    println(m[2])

    val sm = mutableMapOf("x" to 1, "y" to 2, "z" to 3)
    sm.remove("y")
    var sk = ""
    for ((k, v) in sm) sk += "$k$v"
    println(sk)

    val om = mutableMapOf(1 to Dog("z"))
    om[1] = Dog("y")
    println(om[1].name)
    println(m.getOrDefault(2, "unused"))
    println(m.getOrDefault(3, "fallback"))
    println(om.getOrDefault(1, Dog("unused")).name)
    println(om.getOrDefault(2, Dog("missing")).name)

    var r = 0
    for (i in 1..3) r += i
    println(r)
    var u = 0
    for (i in 1 until 3) u += i
    println(u)
    var d = 0
    for (i in 3 downTo 1) d += i
    println(d)
}
