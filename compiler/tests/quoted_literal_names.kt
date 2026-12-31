fun main() {
    val `true` = "yes"
    val `false` = "no"
    val `null` = "empty"
    println("${`true`}/$`false`/${`null`}")
    println(`false` == "no" && `true` != "no")
    println(true && !false)
    println(`null` == "empty")
}
