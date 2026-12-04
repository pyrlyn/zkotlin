external fun rt_alloc(size: Long): CPointer
external fun rt_free(p: CPointer, size: Long): Unit
val shared: CPointer = rt_alloc(16L)
fun getShared(): CPointer { return shared }
fun main() {
    if (getShared() != null) println(1) else println(0)
    rt_free(shared, 16L)
}
