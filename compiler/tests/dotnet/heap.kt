external fun rt_alloc(size: Long): CPointer
external fun rt_free(p: CPointer, size: Long): Unit
fun identity(p: CPointer): CPointer { return p }
fun main() {
    val p = rt_alloc(16L)
    val q = rt_alloc(16L)
    if (identity(p) != null) println(1) else println(0)
    if (q != null) println(2) else println(0)
    rt_free(q, 16L)
    rt_free(p, 16L)
}
