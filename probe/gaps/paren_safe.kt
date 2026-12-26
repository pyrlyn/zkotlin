class Foo { var alias: Foo = this; operator fun get(i: Int): Foo { println("member"); return this } }
operator fun Foo?.get(i: Int): Foo? { println("extension"); return this }
fun f(a: Foo?) { a?.alias[42]; (a?.alias)[42] }
fun main() { f(Foo()) }
