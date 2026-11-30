//@zk fun main() {
//@zk     println(ok())
//@zk }
//@zk
//@zk fun ok(): Int {
//@zk     return 42
//@zk }
// kx:kn-begin
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
import kotlinx.cinterop.COpaquePointer
fun knOnly(): COpaquePointer? = null
fun thisShouldNotBeCompiled() {
    val x: COpaquePointer? = knOnly()
    println(x)
}
// kx:kn-end
