fun main() {
    println(str_len("héllo €"))
    println(str_td_len("ab"))
    println(str_greet())
    println(str_maybe(0) == null)
    println(str_maybe(1))
    println(str_echo("ünïcødé ✓"))
    println(str_count("banana", 97.toByte()))
    println(str_join_len("ab", "cde"))
    str_free(str_dup_upper("owned by C"))
    println(str_live())
}
