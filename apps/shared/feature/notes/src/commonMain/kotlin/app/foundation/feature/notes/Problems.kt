package app.foundation.feature.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.foundation.designsystem.ButtonKind
import app.foundation.designsystem.Icons
import app.foundation.designsystem.Ui
import app.foundation.designsystem.UiActions
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiCard
import app.foundation.designsystem.UiDivider
import app.foundation.designsystem.UiEmpty
import app.foundation.designsystem.UiNotice
import app.foundation.designsystem.UiPage
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiText
import app.foundation.designsystem.reasonText
import app.foundation.driver.Driver
import app.foundation.driver.Refused
import app.foundation.feature.notes.resources.*
import app.foundation.proto.notes.Note
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * A change the server refused, with the note as this person left it. Null if they deleted it.
 *
 * Changes of other features are here as well, so that none stays unseen. Add their texts when they need more.
 */
class NoteProblem(val id: Long, val key: String, val workspaceId: String, val note: Note?, val ofNotes: Boolean)

class ProblemsModel(private val driver: Driver) : ViewModel() {
    val problems: StateFlow<List<NoteProblem>?> = driver.status.map { it.problems }.distinctUntilChanged()
        .map {
            driver.sync.problems().items.map { problem ->
                val ofNotes = problem.feature == "notes"
                val note = problem.record.takeIf { ofNotes && it.size > 0 }?.let(Note.ADAPTER::decode)
                NoteProblem(problem.id, problem.key, problem.workspace_id, note, ofNotes)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val failed = MutableStateFlow<Refused?>(null)
    val refused: StateFlow<Refused?> = failed.asStateFlow()

    fun discard(problem: NoteProblem) = attempt { driver.sync.dismiss(problem.id) }

    @OptIn(ExperimentalUuidApi::class)
    fun saveCopy(problem: NoteProblem) = attempt {
        val note = checkNotNull(problem.note)
        driver.notes.create(Uuid.generateV7().toString(), note.title, note.body, note.pinned, problem.workspaceId)
        driver.sync.dismiss(problem.id)
    }

    private fun attempt(work: suspend () -> Unit) {
        failed.value = null
        viewModelScope.launch {
            try {
                work()
            } catch (refused: Refused) {
                failed.value = refused
            }
        }
    }
}

@Composable
fun ProblemsScreen(model: ProblemsModel, onBack: () -> Unit) {
    val problems by model.problems.collectAsStateWithLifecycle()
    val refused by model.refused.collectAsStateWithLifecycle()
    UiScreen(stringResource(Res.string.problems_title), onBack = onBack) {
        val shown = problems ?: return@UiScreen
        if (shown.isEmpty()) {
            UiEmpty(Icons.Check, stringResource(Res.string.no_problems), null)
            return@UiScreen
        }
        UiPage(gap = 16.dp) {
            refused?.let { UiNotice(reasonText(it.key)) }
            shown.forEach { problem ->
                UiCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        UiText(reasonText(problem.key), color = Ui.colors.warn)
                        if (!problem.ofNotes) UiText(stringResource(Res.string.not_a_note), color = Ui.colors.text2)
                        problem.note?.let { note ->
                            UiText(note.title, style = Ui.title)
                            note.body?.let { UiText(it, color = Ui.colors.text2, maxLines = 8) }
                        }
                    }
                    UiDivider()
                    UiActions(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        UiButton(stringResource(Res.string.discard), { model.discard(problem) }, kind = ButtonKind.Secondary)
                        if (problem.note != null) UiButton(stringResource(Res.string.save_copy), { model.saveCopy(problem) })
                    }
                }
            }
        }
    }
}
