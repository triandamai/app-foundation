package app.foundation.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.CurrentWorkspace
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.notes.Note
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class NoteState(
    val loading: Boolean = true,
    /** As last read or saved. Null for a note that isn't saved yet. */
    val saved: Note? = null,
    val title: String = "",
    val body: String = "",
    val pinned: Boolean = false,
    /** Deleted elsewhere. */
    val gone: Boolean = false,
    /** Someone else's version, while this one has text that isn't saved. */
    val theirs: Note? = null,
    val refused: Refused? = null,
) {
    val unsaved: Boolean
        get() = if (saved == null) title.isNotBlank() else title != saved.title || body != saved.body.orEmpty() || pinned != saved.pinned
}

/**
 * A note being read or written. It saves by itself, a moment after the last change.
 *
 * @param isNew it is created once it has a title.
 * @param appScope outlives the screen, so the last words are saved when it closes.
 */
@OptIn(ExperimentalUuidApi::class)
class NoteModel(
    private val driver: Driver,
    private val workspace: CurrentWorkspace,
    private val appScope: CoroutineScope,
    private val noteId: String,
    isNew: Boolean,
) : ViewModel() {
    private val mutable = MutableStateFlow(NoteState(loading = !isNew))
    val state: StateFlow<NoteState> = mutable.asStateFlow()

    private val saving = Mutex()
    private var timer: Job? = null
    private var deleted = false

    init {
        viewModelScope.launch {
            val workspaceId = workspace.current.filterNotNull().first().id
            driver.changes("notes").collect { saving.withLock { read(workspaceId) } }
        }
    }

    fun title(text: String) = edit { copy(title = text) }
    fun body(text: String) = edit { copy(body = text) }
    fun pin() = edit { copy(pinned = !pinned) }

    fun useTheirs() {
        mutable.update { it.showing(it.theirs ?: return) }
    }

    fun keepMine() {
        // Now based on their version, so it replaces it.
        mutable.update { it.copy(saved = it.theirs ?: return, theirs = null) }
        saveSoon()
    }

    /** For text that was being written when the note was deleted elsewhere. */
    fun saveCopy(open: (String) -> Unit) {
        val now = state.value
        deleting()
        viewModelScope.launch {
            try {
                val copy = driver.notes.create(
                    Uuid.generateV7().toString(), now.title, now.body.ifEmpty { null }, now.pinned, workspace.current.value?.id ?: return@launch,
                )
                open(copy.id)
            } catch (refused: Refused) {
                mutable.update { it.copy(refused = refused) }
            }
        }
    }

    /** The list deletes it. Nothing is saved after this. */
    fun deleting() {
        deleted = true
        timer?.cancel()
    }

    override fun onCleared() {
        timer?.cancel()
        if (state.value.unsaved && !deleted) appScope.launch { save() }
    }

    private fun edit(change: NoteState.() -> NoteState) {
        mutable.update { it.change().copy(refused = null) }
        saveSoon()
    }

    private fun saveSoon() {
        timer?.cancel()
        timer = viewModelScope.launch {
            delay(SAVE_AFTER_MS)
            // Typing on doesn't stop a save halfway.
            appScope.launch { save() }
        }
    }

    private suspend fun save() = saving.withLock { saveNow() }

    private suspend fun saveNow() {
        val now = state.value
        val saved = now.saved
        if (!now.unsaved || now.theirs != null || now.gone || deleted) return
        try {
            val note = if (saved == null) {
                val workspaceId = workspace.current.value?.id ?: return
                driver.notes.create(noteId, now.title, now.body.ifEmpty { null }, now.pinned, workspaceId)
            } else {
                driver.notes.update(
                    id = noteId,
                    baseVersion = saved.version,
                    title = now.title.takeIf { it != saved.title },
                    body = now.body.takeIf { it != saved.body.orEmpty() },
                    pinned = now.pinned.takeIf { it != saved.pinned },
                )
            }
            // The server trims the title. Taking that over would jump while someone types.
            mutable.update { it.copy(saved = note.copy(title = now.title, body = now.body), refused = null) }
        } catch (refused: Refused) {
            when (refused.key) {
                "version_conflict" -> {
                    read(saved?.workspace_id ?: return)
                    // Only the version was new, not the text. Then there is nothing to choose.
                    if (state.value.theirs == null) saveSoon()
                }
                "deleted", "not_found" -> mutable.update { it.copy(gone = true) }
                else -> mutable.update { it.copy(refused = refused) }
            }
        }
    }

    private suspend fun read(workspaceId: String) {
        val note = try {
            driver.notes.get(workspaceId, listOf(noteId)).items.firstOrNull()
        } catch (refused: Refused) {
            mutable.update { it.copy(loading = false, refused = refused) }
            return
        }
        mutable.update { now ->
            when {
                note == null -> now.copy(loading = false, gone = now.saved != null || now.loading)
                !now.unsaved || now.saved == null -> now.showing(note)
                note.version <= now.saved.version -> now.copy(gone = false)
                note.sameTextAs(now.saved) -> now.copy(saved = now.saved.copy(version = note.version), gone = false)
                else -> now.copy(theirs = note)
            }
        }
    }

    private fun NoteState.showing(note: Note): NoteState = if (saved != null && !unsaved && note.sameTextAs(saved)) {
        copy(saved = saved.copy(version = note.version), loading = false, gone = false, theirs = null)
    } else {
        NoteState(loading = false, saved = note, title = note.title, body = note.body.orEmpty(), pinned = note.pinned)
    }

    private fun Note.sameTextAs(other: Note) =
        title == other.title.trim() && body.orEmpty() == other.body.orEmpty() && pinned == other.pinned

    private companion object {
        const val SAVE_AFTER_MS = 500L
    }
}
