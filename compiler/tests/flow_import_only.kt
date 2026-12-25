// Only the flow package is imported: that alone brings in the coroutine library.
import kotlinx.coroutines.flow.*

fun main() {
    val state = MutableStateFlow(1)
    state.value = 2
    val shared = MutableSharedFlow<Int>(replay = 2)
    println("${state.value} ${shared.tryEmit(7)} ${shared.replayCache}")
}
