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
import kotlinx.coroutines.launch

data class NoteUiState(
    val loading: Boolean = true,
    val title: String = "",
    val body: String = "",
    val pinned: Boolean = false,
    /** It has been saved before. */
    val exists: Boolean = false,
    /** Deleted elsewhere. */
    val gone: Boolean = false,
    val unsaved: Boolean = false,
    /** Someone else changed it in the meantime. */
    val conflict: Boolean = false,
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
class NoteViewModel(
    private val driver: Driver,
    private val workspace: CurrentWorkspace,
    private val appScope: CoroutineScope,
    private val noteId: String,
    isNew: Boolean,
) : ViewModel() {
    private val mutable = MutableStateFlow(NoteUiState(loading = !isNew))
    val state: StateFlow<NoteUiState> = mutable.asStateFlow()

    /** What the SDK reported, with what was typed since. */
    private var draft = NoteDraft()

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

    private fun show(report: Watched<NoteDraft>) {
        val reported = report.answer
        when {
            reported == null -> mutable.update { it.copy(loading = false, problem = report.problem) }
            // It doesn't know the last letters yet. Another report follows.
            reported.number < last -> Unit
            else -> {
                draft = reported
                mutable.value = reported.shown()
            }
        }
    }

    private fun edit(change: NoteDraft.() -> NoteDraft) {
        val edited = draft.change()
        draft = edited
        mutable.update { edited.shown().copy(loading = it.loading) }
        last = maxOf(last, edited.number) + 1
        val number = last
        appScope.launch {
            attempt { driver.noteDrafts.edit(workspaceId(), noteId, number, edited.title, edited.body, edited.pinned, edited.version) }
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

private fun NoteDraft.shown() = NoteUiState(
    loading = false,
    title = title,
    body = body,
    pinned = pinned,
    exists = exists,
    gone = gone,
    unsaved = unsaved,
    conflict = conflict,
    problem = problem.ifEmpty { null },
)
