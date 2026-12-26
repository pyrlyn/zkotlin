// `a?.x` with `x: Int?` borrows the box of the field: it was released with the result
class User(val age: Int?, var long: Long?) { fun next(): Int? = age }
class Req(val user: User?) { val half: Double? = 0.5 }
fun has(u: User?): String = if (u?.age != null) "has" else "none"
fun twice(r: Req): Int { val a = r.user?.age; val b = r.user?.age; return (a ?: 0) + (b ?: 0) + (r.user?.next() ?: 0) }
fun sum(us: List<User?>): Long { var s = 0L; for (u in us) { s += u?.long ?: 0L; s += (u?.age ?: 0) }; return s }
fun make(n: Int): User? = if (n > 0) User(n * 1000, n * 100000L) else null
fun main() {
    val u = User(1234, 5_000_000_000L)
    repeat(3) { println(has(u)) }; println(has(User(null, null))); println(has(null))
    val r = Req(u); println(twice(r)); println(twice(r)); println(twice(Req(null)))
    println(sum(listOf(u, null, User(null, 7L), u))); println(u.age); println(u.long)
    val list = ArrayList<Int?>(); for (i in 0..3) { list.add(make(i)?.age); list.add(u?.age); println(make(i)?.long) }; println(list)
    u.long = u?.long?.plus(1); println(u.long); val x: Any? = r.user?.age; println(x); println("${r?.half} ${r.user?.long}")
    println(listOf(u, null).map { it?.age }); println(u?.age?.let { it + 1 }); println(u.age)
}
