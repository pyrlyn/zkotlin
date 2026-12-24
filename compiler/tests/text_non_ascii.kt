// Text outside ASCII stays intact when functions cut it, copy it char by char or put it together again.
fun main() {
    println("é,ü,日本".split(",")); println("naïve café".uppercase().lowercase() == "naïve café"); println("  où  ".trim()); println("a-é-b".replace("-", "é")); println("ключ=значение".substringAfter("=")); println("ключ=значение".substringBefore("="))
    println("añb日c".reversed()); println(StringBuilder("ab©").reverse()); println("été".filter { it != 't' }); println("x→y".replaceFirst("→", "->")); val b = StringBuilder(); for (c in "über") b.append(c); println(b); println("ñandú".toCharArray().concatToString())
    println("«q»".removePrefix("«").removeSuffix("»")); println("é1é2".filterNot { it.isDigit() }); println("a€b".toList().joinToString("")); println("ä b ö".split(" ").joinToString("|") { it.trim() })
    println("naïve".replaceFirstChar { it.uppercase() }); println("one\ntwö\n".lines()); println("a" + 'é'); println("é".padStart(4, '.').endsWith("é")); println("日本".hashCode() == ("日" + "本").hashCode()); println("%s!".format("é")); println("é" == "xéy".substring(1, "xéy".length - 1))
}
