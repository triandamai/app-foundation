package app.foundation.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.Watched
import app.foundation.proto.note_drafts.NoteDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

data class NoteState(
    val loading: Boolean = true,
    val draft: NoteDraft = NoteDraft(),
    /** The key of what went wrong. */
    val problem: String? = null,
)

/**
 * A note being read or written. The SDK saves it and says what became of it. All that happens here
 * is showing each letter right away.
 *
 * @param isNew starts with an empty page instead of loading.
 * @param appScope outlives the screen, so the last words are handed over when it closes.
 */
class NoteModel(
    private val driver: Driver,
    private val workspace: CurrentWorkspace,
    private val appScope: CoroutineScope,
    private val noteId: String,
    isNew: Boolean,
) : ViewModel() {
    private val mutable = MutableStateFlow(NoteState(loading = !isNew))
    val state: StateFlow<NoteState> = mutable.asStateFlow()

    /** The number of the last change made here. */
    private var last = 0L

    init {
        viewModelScope.launch { driver.noteDrafts.watchGet(workspaceId(), noteId).collect(::show) }
    }

    fun title(text: String) = edit { copy(title = text) }
    fun body(text: String) = edit { copy(body = text) }
    fun pin() = edit { copy(pinned = !pinned) }

    fun useTheirs() = ask { driver.noteDrafts.useTheirs(workspaceId(), noteId) }
    fun keepMine() = ask { driver.noteDrafts.keepMine(workspaceId(), noteId) }

    /** For text that was being written when the note was deleted elsewhere. */
    fun saveCopy(open: (String) -> Unit) = ask { open(driver.noteDrafts.saveCopy(workspaceId(), noteId).id) }

    override fun onCleared() {
        appScope.launch { attempt { driver.noteDrafts.close(workspaceId(), noteId) } }
    }

    private suspend fun workspaceId() = workspace.current.filterNotNull().first().id

    private fun show(report: Watched<NoteDraft>) = mutable.update { now ->
        val draft = report.answer
        when {
            draft == null -> now.copy(loading = false, problem = report.problem)
            // It doesn't know the last letters yet. Another report follows.
            draft.number < last -> now
            else -> NoteState(loading = false, draft = draft)
        }
    }

    private fun edit(change: NoteDraft.() -> NoteDraft) {
        val draft = mutable.updateAndGet { it.copy(draft = it.draft.change(), problem = null) }.draft
        last = maxOf(last, draft.number) + 1
        val number = last
        appScope.launch {
            attempt { driver.noteDrafts.edit(workspaceId(), noteId, number, draft.title, draft.body, draft.pinned, draft.version) }
        }
    }

    private fun ask(work: suspend () -> Unit) {
        viewModelScope.launch { attempt(work) }
    }

    private suspend fun attempt(work: suspend () -> Unit) = try {
        work()
    } catch (refused: Refused) {
        mutable.update { it.copy(problem = refused.key) }
    }
}
