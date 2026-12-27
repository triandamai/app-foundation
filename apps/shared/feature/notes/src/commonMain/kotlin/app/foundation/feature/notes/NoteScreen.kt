package app.foundation.feature.notes

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.foundation.designsystem.ButtonKind
import app.foundation.designsystem.Icons
import app.foundation.designsystem.Tone
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiEmpty
import app.foundation.designsystem.UiIconButton
import app.foundation.designsystem.UiNotice
import app.foundation.designsystem.UiPage
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiSkeleton
import app.foundation.designsystem.UiWriting
import app.foundation.designsystem.reasonText
import app.foundation.feature.notes.resources.*
import app.foundation.files.AddFilesButton
import app.foundation.files.FileList
import app.foundation.files.FilesToast
import app.foundation.files.FilesViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** @param onOpen opens another note. */
@Composable
fun NoteRoute(
    id: String,
    isNew: Boolean,
    onDelete: () -> Unit,
    onOpen: (String) -> Unit,
    onBack: (() -> Unit)?,
    viewModel: NoteViewModel = koinViewModel { parametersOf(id, isNew) },
    files: FilesViewModel = koinViewModel { parametersOf("notes", id) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    NoteScreen(
        state,
        onTitle = viewModel::title,
        onBody = viewModel::body,
        onPin = viewModel::pin,
        onDelete = onDelete,
        onUseTheirs = viewModel::useTheirs,
        onKeepMine = viewModel::keepMine,
        onSaveCopy = { viewModel.saveCopy(onOpen) },
        onBack = onBack,
        attach = { AddFilesButton(files) },
        files = { FileList(files) },
        toast = { FilesToast(files) },
    )
}

@Composable
fun NoteScreen(
    state: NoteUiState,
    onTitle: (String) -> Unit,
    onBody: (String) -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
    onUseTheirs: () -> Unit,
    onKeepMine: () -> Unit,
    onSaveCopy: () -> Unit,
    /** Null where the list is beside it. */
    onBack: (() -> Unit)?,
    attach: @Composable () -> Unit,
    files: @Composable () -> Unit,
    toast: @Composable BoxScope.() -> Unit,
) {
    UiScreen(
        title = "",
        onBack = onBack,
        actions = {
            if (!state.loading && !state.gone) {
                UiIconButton(Icons.Pin, stringResource(Res.string.pin), onPin, selected = state.pinned)
            }
            if (state.exists) {
                attach()
                UiIconButton(Icons.Trash, stringResource(Res.string.delete), onDelete)
            }
        },
    ) {
        when {
            state.loading -> UiPage(gap = 16.dp) {
                UiSkeleton(Modifier.width(200.dp).height(24.dp))
                UiSkeleton(Modifier.height(120.dp).width(320.dp))
            }
            state.gone && !state.unsaved -> UiEmpty(Icons.Notes, stringResource(Res.string.gone), stringResource(Res.string.gone_text))
            else -> UiPage(gap = 16.dp) {
                if (state.gone) {
                    UiNotice(stringResource(Res.string.gone_text), tone = Tone.Warn) {
                        UiButton(stringResource(Res.string.save_copy), onSaveCopy, kind = ButtonKind.Secondary)
                    }
                }
                if (state.conflict) {
                    UiNotice(stringResource(Res.string.conflict), tone = Tone.Warn) {
                        UiButton(stringResource(Res.string.use_theirs), onUseTheirs, kind = ButtonKind.Secondary)
                        UiButton(stringResource(Res.string.keep_mine), onKeepMine, kind = ButtonKind.Secondary)
                    }
                }
                state.problem?.let { UiNotice(reasonText(it)) }
                UiWriting(stringResource(Res.string.title), state.title, onTitle, large = true)
                UiWriting(stringResource(Res.string.write), state.body, onBody, Modifier.heightIn(min = 240.dp))
                // Those of a note that is gone went with it.
                if (!state.gone) files()
            }
        }
        toast()
    }
}
