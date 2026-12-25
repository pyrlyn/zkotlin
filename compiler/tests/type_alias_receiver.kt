// Extensions of a type alias that stands for a generic type.
data class Row(val dept: String, val pay: Int)
typealias Report = Map<String, List<Row>>

fun Report.doubled() = this.size * 2
fun Report.table() = buildString { for ((d, rs) in this@table) { append(d); append(rs.sumOf { it.pay }) } }
val Report.first get() = keys.first()

fun main() {
    val r: Report = listOf(Row("a", 1), Row("b", 2)).groupBy { it.dept }
    println(r.doubled())
    println(r.table())
    println(r.first)
}
