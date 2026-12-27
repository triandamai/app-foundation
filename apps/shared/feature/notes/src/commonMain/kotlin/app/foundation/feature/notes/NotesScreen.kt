package app.foundation.feature.notes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.foundation.designsystem.ButtonKind
import app.foundation.designsystem.Icons
import app.foundation.designsystem.Toast
import app.foundation.designsystem.Tone
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiDivider
import app.foundation.designsystem.UiEmpty
import app.foundation.designsystem.UiIcon
import app.foundation.designsystem.UiIconButton
import app.foundation.designsystem.UiNotice
import app.foundation.designsystem.UiRow
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiSearch
import app.foundation.designsystem.UiSkeleton
import app.foundation.designsystem.UiToast
import app.foundation.designsystem.reasonText
import app.foundation.designsystem.resources.Res as Shared
import app.foundation.designsystem.resources.try_again
import app.foundation.feature.notes.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

@Composable
fun NotesRoute(
    viewModel: NotesViewModel,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onProblems: () -> Unit,
    openId: String? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    NotesScreen(state, viewModel::search, viewModel::tryAgain, onOpen, onNew, onProblems, openId = openId)
}

@Composable
fun NotesScreen(
    state: NotesUiState,
    onSearch: (String) -> Unit,
    onTryAgain: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onProblems: () -> Unit,
    modifier: Modifier = Modifier,
    openId: String? = null,
    list: LazyListState = rememberLazyListState(),
) {
    UiScreen(
        title = stringResource(Res.string.notes),
        modifier = modifier,
        actions = { UiIconButton(Icons.Plus, stringResource(Res.string.new_note), onNew) },
    ) {
        Column {
            UiSearch(stringResource(Res.string.search), state.search, onSearch, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            Offline(!state.online)
            if (state.refusedChanges > 0) {
                UiNotice(
                    stringResource(Res.string.problems_count),
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    Tone.Warn,
                ) { UiButton(stringResource(Res.string.review), onProblems, kind = ButtonKind.Secondary) }
            }
            UiDivider()
            val notes = state.notes
            val problem = state.problem
            when {
                problem != null -> UiEmpty(Icons.Alert, reasonText(problem), null) {
                    UiButton(stringResource(Shared.string.try_again), onTryAgain, kind = ButtonKind.Secondary)
                }
                notes == null -> Loading()
                notes.isEmpty() && state.search.isBlank() -> UiEmpty(
                    Icons.Notes, stringResource(Res.string.no_notes), stringResource(Res.string.no_notes_text),
                ) { UiButton(stringResource(Res.string.new_note), onNew, icon = Icons.Plus) }
                notes.isEmpty() -> UiEmpty(
                    Icons.Search, stringResource(Res.string.nothing_found), stringResource(Res.string.nothing_found_text),
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    list,
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom).asPaddingValues(),
                ) {
                    items(notes, { it.id }) { note ->
                        Column(Modifier.animateItem()) {
                            NoteRow(note, note.id == openId) { onOpen(note.id) }
                            UiDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoteRow(note: NoteItem, chosen: Boolean, onClick: () -> Unit) {
    UiRow(note.title, detail = note.firstLine, chosen = chosen, onClick = onClick) {
        if (note.pinned) UiIcon(Icons.Pin)
    }
}

/** Not right away: going online takes a moment when the app opens. */
@Composable
private fun Offline(offline: Boolean) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(offline) {
        if (offline) delay(3_000)
        shown = offline
    }
    AnimatedVisibility(shown) {
        UiNotice(
            stringResource(Res.string.offline),
            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            Tone.Neutral,
            Icons.Offline,
        )
    }
}

@Composable
private fun Loading() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(5) { UiSkeleton(Modifier.fillMaxWidth().height(40.dp)) }
    }
}

/** What fills the place of a note when none is open, on a wide screen. */
@Composable
fun NoNoteScreen() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        UiEmpty(Icons.Notes, stringResource(Res.string.choose_note), null)
    }
}

/** "Note deleted", with undo. Put it above everything, since the note itself has closed. */
@Composable
fun BoxScope.NotesToast(viewModel: NotesViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val deleted = state.deleted
    val failed = state.failed?.let { reasonText(it) }
    val (text, undo) = stringResource(Res.string.deleted) to stringResource(Res.string.undo)
    val toast = remember(deleted, failed) {
        when {
            failed != null -> Toast(failed)
            deleted != null -> Toast(text, undo) { viewModel.undoDelete(deleted) }
            else -> null
        }
    }
    UiToast(toast, viewModel::forgetMessage)
}
