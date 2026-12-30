import kotlin.test.*

fun main() {
    assertEquals(Double.NaN, Double.fromBits(-1L))
    assertEquals(Float.NaN, Float.fromBits(-1))
    assertNotEquals(-0.0, 0.0)
    assertNotEquals(-0f, 0f)
    println("OK")
}
