import kotlinx.coroutines.*

// `suspend fun main` after `;` on the same line was not renamed, so it was rejected.
fun other(): Int = 1; suspend fun main() { println(other() + 1) }
