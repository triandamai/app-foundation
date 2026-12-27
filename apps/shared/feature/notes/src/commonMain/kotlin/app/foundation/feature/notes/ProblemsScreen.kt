package app.foundation.feature.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import app.foundation.feature.notes.resources.*
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun ProblemsRoute(onBack: () -> Unit, viewModel: ProblemsViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ProblemsScreen(state, viewModel::discard, viewModel::saveCopy, onBack)
}

@Composable
fun ProblemsScreen(state: ProblemsUiState, onDiscard: (Long) -> Unit, onSaveCopy: (Long) -> Unit, onBack: () -> Unit) {
    UiScreen(stringResource(Res.string.problems_title), onBack = onBack) {
        val shown = state.changes ?: return@UiScreen
        if (shown.isEmpty()) {
            UiEmpty(Icons.Check, stringResource(Res.string.no_problems), null)
            return@UiScreen
        }
        UiPage(gap = 16.dp) {
            state.failed?.let { UiNotice(reasonText(it)) }
            shown.forEach { problem ->
                UiCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        UiText(reasonText(problem.key), color = Ui.colors.warn)
                        if (!problem.ofNotes) UiText(stringResource(Res.string.not_a_note), color = Ui.colors.text2)
                        problem.title?.let { UiText(it, style = Ui.title) }
                        problem.body?.let { UiText(it, color = Ui.colors.text2, maxLines = 8) }
                    }
                    UiDivider()
                    UiActions(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        UiButton(stringResource(Res.string.discard), { onDiscard(problem.id) }, kind = ButtonKind.Secondary)
                        if (problem.title != null) UiButton(stringResource(Res.string.save_copy), { onSaveCopy(problem.id) })
                    }
                }
            }
        }
    }
}
