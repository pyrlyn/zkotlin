fun main() {
    println(buildList<Int>(3) { add(1) }); println(buildString(10) { append("x") }); println("a" to buildSet(2) { add("a") }); println(buildMap<String, List<Int>>(1) { put("k", buildList(1) { add(2) }) }); val n = -1
    println(runCatching { buildList<Int>(n) { add(1) } }.exceptionOrNull())
}
