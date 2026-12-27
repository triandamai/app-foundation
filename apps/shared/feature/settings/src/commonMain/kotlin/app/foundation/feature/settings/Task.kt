package app.foundation.feature.settings

import app.foundation.driver.Refused
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class TaskState(val busy: Boolean = false, val refused: Refused? = null)

/** Something a person asked for that takes a moment. One at a time. */
class Task(private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(TaskState())
    val state: StateFlow<TaskState> = mutable.asStateFlow()

    fun run(work: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.value = TaskState(busy = true)
        scope.launch {
            mutable.value = try {
                work()
                TaskState()
            } catch (refused: Refused) {
                TaskState(refused = refused)
            }
        }
    }

    fun forget() {
        mutable.value = mutable.value.copy(refused = null)
    }
}
