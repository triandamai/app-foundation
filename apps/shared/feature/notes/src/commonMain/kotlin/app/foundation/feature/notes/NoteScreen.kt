package app.foundation.feature.notes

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
import app.foundation.files.FilesModel
import app.foundation.files.FilesToast
import org.jetbrains.compose.resources.stringResource

@Composable
fun NoteScreen(
    model: NoteModel,
    files: FilesModel,
    onDelete: () -> Unit,
    onOpen: (String) -> Unit,
    /** Null where the list is beside it. */
    onBack: (() -> Unit)?,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val draft = state.draft
    UiScreen(
        title = "",
        onBack = onBack,
        actions = {
            if (!state.loading && !draft.gone) {
                UiIconButton(Icons.Pin, stringResource(Res.string.pin), model::pin, selected = draft.pinned)
            }
            if (draft.exists) {
                AddFilesButton(files)
                UiIconButton(Icons.Trash, stringResource(Res.string.delete), onDelete)
            }
        },
    ) {
        when {
            state.loading -> UiPage(gap = 16.dp) {
                UiSkeleton(Modifier.width(200.dp).height(24.dp))
                UiSkeleton(Modifier.height(120.dp).width(320.dp))
            }
            draft.gone && !draft.unsaved -> UiEmpty(Icons.Notes, stringResource(Res.string.gone), stringResource(Res.string.gone_text))
            else -> UiPage(gap = 16.dp) {
                if (draft.gone) {
                    UiNotice(stringResource(Res.string.gone_text), tone = Tone.Warn) {
                        UiButton(stringResource(Res.string.save_copy), { model.saveCopy(onOpen) }, kind = ButtonKind.Secondary)
                    }
                }
                if (draft.conflict) {
                    UiNotice(stringResource(Res.string.conflict), tone = Tone.Warn) {
                        UiButton(stringResource(Res.string.use_theirs), model::useTheirs, kind = ButtonKind.Secondary)
                        UiButton(stringResource(Res.string.keep_mine), model::keepMine, kind = ButtonKind.Secondary)
                    }
                }
                (state.problem ?: draft.problem.ifEmpty { null })?.let { UiNotice(reasonText(it)) }
                UiWriting(stringResource(Res.string.title), draft.title, model::title, large = true)
                UiWriting(stringResource(Res.string.write), draft.body, model::body, Modifier.heightIn(min = 240.dp))
                // Those of a note that is gone went with it.
                if (!draft.gone) FileList(files)
            }
        }
        FilesToast(files)
    }
}
