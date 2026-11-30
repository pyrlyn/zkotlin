// Calls the bindings kxbindgen generates from combined.h (prepended by the test).
// The same main is compiled by zkotlinc (default and --combined) and by kotlinc-native
// (--kn and --combined): both generators emit comb_add / comb_mul under those modes.
fun main() {
    println(comb_add(40, 2))
    println(comb_mul(6, 7))
}
