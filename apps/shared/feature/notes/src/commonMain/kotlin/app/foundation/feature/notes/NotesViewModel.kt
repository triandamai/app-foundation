package app.foundation.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.Watched
import app.foundation.proto.notes.Note
import app.foundation.proto.notes.NoteList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A note in the list. */
data class NoteItem(val id: String, val title: String, val firstLine: String?, val pinned: Boolean)

data class NotesUiState(
    /** Null while loading. */
    val notes: List<NoteItem>? = null,
    val search: String = "",
    /** The key of what went wrong with the list. */
    val problem: String? = null,
    val online: Boolean = false,
    /** How many changes the server refused. */
    val refusedChanges: Int = 0,
    /** The id of a note that was just deleted. */
    val deleted: String? = null,
    /** The key of why something couldn't be done. */
    val failed: String? = null,
)

/** The list of notes. It outlives an open note, so it can offer to undo a deletion. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModel(private val driver: Driver, workspace: CurrentWorkspace) : ViewModel() {
    private val mutable = MutableStateFlow(NotesUiState())
    val state: StateFlow<NotesUiState> = mutable.asStateFlow()

    private val search = MutableStateFlow("")
    private val attempts = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            driver.status.collect { status -> mutable.update { it.copy(online = status.online, refusedChanges = status.problems) } }
        }
        viewModelScope.launch {
            combine(workspace.current, search, attempts) { current, search, _ -> current?.id to search.ifBlank { null } }
                .flatMapLatest { (workspaceId, search) ->
                    if (workspaceId == null) flowOf(Watched()) else driver.notes.watchList(search, workspaceId)
                }
                .collect(::show)
        }
    }

    fun search(text: String) {
        // At once, or letters get lost while typing.
        mutable.update { it.copy(search = text) }
        search.value = text
    }

    fun tryAgain() {
        attempts.value++
    }

    fun delete(id: String) = attempt {
        driver.notes.delete(id)
        mutable.update { it.copy(deleted = id) }
    }

    fun undoDelete(id: String) = attempt { driver.notes.restore(id) }

    fun forgetMessage() = mutable.update { it.copy(deleted = null, failed = null) }

    private fun show(report: Watched<NoteList>) =
        mutable.update { it.copy(notes = report.answer?.items?.map(Note::shown), problem = report.problem) }

    private fun attempt(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                work()
            } catch (refused: Refused) {
                mutable.update { it.copy(failed = refused.key) }
            }
        }
    }
}

private fun Note.shown() = NoteItem(id, title, body?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim(), pinned)
