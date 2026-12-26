package app.foundation.feature.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import app.foundation.designsystem.Ui
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiEmpty
import app.foundation.designsystem.UiIconButton
import app.foundation.designsystem.UiNotice
import app.foundation.designsystem.UiPage
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiSkeleton
import app.foundation.designsystem.UiText
import app.foundation.designsystem.UiWriting
import app.foundation.designsystem.reasonText
import app.foundation.feature.notes.resources.*
import app.foundation.proto.notes.Note
import org.jetbrains.compose.resources.stringResource

@Composable
fun NoteScreen(
    model: NoteModel,
    onDelete: (Note) -> Unit,
    onOpen: (String) -> Unit,
    /** Null where the list is beside it. */
    onBack: (() -> Unit)?,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val saved = state.saved
    UiScreen(
        title = "",
        onBack = onBack,
        actions = {
            if (!state.loading && !state.gone) {
                UiIconButton(Icons.Pin, stringResource(Res.string.pin), model::pin, selected = state.pinned)
            }
            if (saved != null && !state.gone) {
                UiIconButton(Icons.Trash, stringResource(Res.string.delete), {
                    model.deleting()
                    onDelete(saved)
                })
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
                        UiButton(stringResource(Res.string.save_copy), { model.saveCopy(onOpen) }, kind = ButtonKind.Secondary)
                    }
                }
                if (state.theirs != null) {
                    UiNotice(stringResource(Res.string.conflict), tone = Tone.Warn) {
                        UiButton(stringResource(Res.string.use_theirs), model::useTheirs, kind = ButtonKind.Secondary)
                        UiButton(stringResource(Res.string.keep_mine), model::keepMine, kind = ButtonKind.Secondary)
                    }
                }
                state.refused?.let { UiNotice(reasonText(it.key)) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    UiWriting(stringResource(Res.string.title), state.title, model::title, large = true)
                    if (saved == null && state.title.isBlank() && state.body.isNotBlank()) {
                        UiText(stringResource(Res.string.needs_title), style = Ui.small, color = Ui.colors.warn)
                    }
                }
                UiWriting(stringResource(Res.string.write), state.body, model::body, Modifier.heightIn(min = 240.dp))
            }
        }
    }
}
