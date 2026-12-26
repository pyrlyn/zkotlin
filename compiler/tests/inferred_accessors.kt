interface Sized { val size: Int }
class S : Sized {
    override var size = 0
        private set
    var name = "a"; private set
    var level = 1
        set(v) { println("level $field -> $v"); field = v }
    var ratio = 0.5
        get() = field * 2
    var tags = listOf("x")
        private set(v) { field = v + "end" }
    protected var hidden = 1L; private set
    fun inc() { size++; name += "b"; level += 2; ratio = 1.5; tags = listOf("y"); hidden++; println(hidden) }
}
var top = 1
    private set
var shout = "a"; set(v) { field = v.uppercase() }
val String.half get() = take(length / 2); val x = 5
fun main() {
    val s = S(); s.inc(); s.inc()
    println("${s.size} ${s.name} ${s.level} ${s.ratio} ${s.tags}")
    val z: Sized = s; println(z.size)
    top++; shout = "loud"; println("$top $shout ${"abcd".half} $x")
}
