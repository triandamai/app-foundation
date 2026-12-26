package app.foundation.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.notes.Note
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NotesState(
    /** Null while loading. */
    val notes: List<Note>? = null,
    val refused: Refused? = null,
)

/** The list of notes. It outlives an open note, so it can offer to undo a deletion. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesModel(private val driver: Driver, private val workspace: CurrentWorkspace) : ViewModel() {
    val status = driver.status

    private val typed = MutableStateFlow("")
    val search: StateFlow<String> = typed.asStateFlow()

    private val attempts = MutableStateFlow(0)
    val state: StateFlow<NotesState> = combine(workspace.current, typed, attempts) { workspace, search, _ -> workspace?.id to search }
        .flatMapLatest { (workspaceId, search) -> if (workspaceId == null) flowOf(NotesState()) else read(workspaceId, search) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NotesState())

    private val lastDeleted = MutableStateFlow<Note?>(null)
    val deleted: StateFlow<Note?> = lastDeleted.asStateFlow()

    private val failed = MutableStateFlow<Refused?>(null)
    val refused: StateFlow<Refused?> = failed.asStateFlow()

    fun search(text: String) {
        typed.value = text
    }

    fun tryAgain() {
        attempts.value++
    }

    fun delete(note: Note) = attempt {
        driver.notes.delete(note.id)
        lastDeleted.value = note
    }

    fun undoDelete() {
        val note = lastDeleted.value ?: return
        attempt { driver.notes.restore(note.id) }
    }

    fun forgetMessage() {
        lastDeleted.value = null
        failed.value = null
    }

    private fun read(workspaceId: String, search: String): Flow<NotesState> = driver.changes("notes").map {
        try {
            val notes = driver.notes.list(search.ifBlank { null }, workspaceId).items
            NotesState(notes.sortedWith(compareByDescending<Note> { it.pinned }.thenByDescending { it.updated_at_ms }))
        } catch (refused: Refused) {
            NotesState(refused = refused)
        }
    }

    private fun attempt(work: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                work()
            } catch (refused: Refused) {
                failed.value = refused
            }
        }
    }
}
