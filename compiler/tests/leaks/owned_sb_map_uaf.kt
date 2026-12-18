class Box(val v: Int)

fun makeObjMap(): HashMap<String, Box> {
    val m = HashMap<String, Box>()
    m.put("a", Box(42))
    return m
}

fun makeStrMap(): HashMap<String, String> {
    val m = HashMap<String, String>()
    m.put("k", StringBuilder().append("val").append("ue").toString())
    return m
}

fun main() {
    println(StringBuilder().append("hello ").append("world").toString())
    println(StringBuilder().appendLine("L1").append("L2").toString())
    println(StringBuilder().append("drop").clear().append("ok").toString())
    println("[" + StringBuilder().clear().toString() + "]")
    StringBuilder().append("discarded")
    val sb = StringBuilder()
    val sb2 = sb.append("shared")
    sb2.append("!")
    println(sb.toString())
    val b = makeObjMap().get("a")
    println(b.v)
    val s = makeStrMap().get("k")
    println(s)
    val m = makeObjMap()
    println(m.get("a").v)
}
