package app.foundation.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.proto.notes.Note
import app.foundation.proto.sync.Problem
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A change the server refused, with the note as this person left it.
 *
 * Changes of other features are here as well, so that none stays unseen. Add their texts when they need more.
 */
data class RefusedChange(
    val id: Long,
    /** The key of why. */
    val key: String,
    /** Null if they deleted it, or it's not a note. */
    val title: String?,
    val body: String?,
    val ofNotes: Boolean,
)

data class ProblemsUiState(
    /** Null while loading. */
    val changes: List<RefusedChange>? = null,
    /** The key of why something couldn't be done. */
    val failed: String? = null,
)

class ProblemsViewModel(private val driver: Driver) : ViewModel() {
    private val mutable = MutableStateFlow(ProblemsUiState())
    val state: StateFlow<ProblemsUiState> = mutable.asStateFlow()

    private var problems = emptyList<Problem>()

    init {
        viewModelScope.launch {
            driver.sync.watchProblems().collect { report ->
                problems = report.answer?.items.orEmpty()
                mutable.update { it.copy(changes = report.answer?.items?.map(Problem::shown)) }
            }
        }
    }

    fun discard(id: Long) = attempt { driver.sync.dismiss(id) }

    @OptIn(ExperimentalUuidApi::class)
    fun saveCopy(id: Long) = attempt {
        val problem = problems.find { it.id == id } ?: return@attempt
        val note = checkNotNull(problem.note())
        driver.notes.create(Uuid.generateV7().toString(), note.title, note.body, note.pinned, problem.workspace_id)
        driver.sync.dismiss(id)
    }

    private fun attempt(work: suspend () -> Unit) {
        mutable.update { it.copy(failed = null) }
        viewModelScope.launch {
            try {
                work()
            } catch (refused: Refused) {
                mutable.update { it.copy(failed = refused.key) }
            }
        }
    }
}

private val Problem.ofNotes get() = feature == "notes"

private fun Problem.note() = record.takeIf { ofNotes && it.size > 0 }?.let(Note.ADAPTER::decode)

private fun Problem.shown(): RefusedChange {
    val note = note()
    return RefusedChange(id, key, note?.title, note?.body, ofNotes)
}
