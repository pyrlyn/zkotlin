// Calls the bindings kxbindgen generates from edge.h (prepended by the test).
// Keyword function names are declared in the bindings; zkotlinc treats `fun` in expression
// position as an anonymous function, so those symbols are not called here.
fun main() {
    println(edge_id(41))
    println(EDGE_NEG)
    println(EDGE_A)
    println(EDGE_B)
    println(EDGE_C)
    println(EDGE_HEX)
    println(EDGE_PAREN)
    println(EDGE_ULL)
    println(edge_flag(true))
    println(edge_flag(false))
    println(edge_noname(3, 4L))
    println(`val`)
}
