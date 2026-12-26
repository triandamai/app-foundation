package app.foundation.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.foundation.designsystem.ButtonKind
import app.foundation.designsystem.FieldKind
import app.foundation.designsystem.Icons
import app.foundation.designsystem.ThemeChoice
import app.foundation.designsystem.Tone
import app.foundation.designsystem.Ui
import app.foundation.designsystem.UiBadge
import app.foundation.designsystem.UiButton
import app.foundation.designsystem.UiCard
import app.foundation.designsystem.UiChoice
import app.foundation.designsystem.UiDialog
import app.foundation.designsystem.UiDivider
import app.foundation.designsystem.UiField
import app.foundation.designsystem.UiIcon
import app.foundation.designsystem.UiIconButton
import app.foundation.designsystem.UiNotice
import app.foundation.designsystem.UiPage
import app.foundation.designsystem.UiRow
import app.foundation.designsystem.UiScreen
import app.foundation.designsystem.UiSkeleton
import app.foundation.designsystem.UiText
import app.foundation.designsystem.reasonText
import app.foundation.designsystem.resources.Res as Shared
import app.foundation.designsystem.resources.cancel
import app.foundation.designsystem.resources.try_again
import app.foundation.feature.settings.resources.*
import app.foundation.proto.workspaces.Workspace
import org.jetbrains.compose.resources.stringResource

private enum class Open { Nothing, Name, Workspaces, NewWorkspace, SignOut }

@Composable
fun SettingsScreen(model: SettingsModel, onMembers: (Workspace) -> Unit, modifier: Modifier = Modifier) {
    val state by model.state.collectAsStateWithLifecycle()
    val task by model.task.state.collectAsStateWithLifecycle()
    val current by model.workspace.current.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(Open.Nothing) }
    val show = { what: Open ->
        model.task.forget()
        open = what
    }

    UiScreen(stringResource(Res.string.settings), modifier) {
        UiPage {
            val refused = state.refused ?: task.refused.takeIf { open == Open.Nothing }
            refused?.let {
                UiNotice(reasonText(it.key), tone = if (it.key == "offline") Tone.Neutral else Tone.Danger) {
                    UiButton(stringResource(Shared.string.try_again), {
                        model.task.forget()
                        model.tryAgain()
                    }, kind = ButtonKind.Secondary)
                }
            }
            state.invitations.forEach { invitation ->
                UiNotice(stringResource(Res.string.invited_you, invitation.workspace_name), tone = Tone.Accent, icon = Icons.Mail) {
                    UiButton(stringResource(Res.string.join), { model.join(invitation) }, busy = task.busy)
                }
            }
            UiCard(title = stringResource(Res.string.workspace)) {
                val now = current
                if (now == null) {
                    LoadingRow()
                } else {
                    UiRow(now.name, detail = now.kind(), onClick = { show(Open.Workspaces) }) { UiIcon(Icons.ChevronsUpDown) }
                    if (!now.personal) {
                        UiDivider()
                        UiRow(stringResource(Res.string.members), onClick = { onMembers(now) }) { UiIcon(Icons.ChevronRight) }
                    }
                }
            }
            UiCard(title = stringResource(Res.string.you)) {
                val user = state.user
                if (user == null) {
                    if (state.refused == null) LoadingRow() else UiRow(stringResource(Res.string.unknown))
                } else {
                    UiRow(user.name, detail = user.email, onClick = { show(Open.Name) }) { UiIcon(Icons.ChevronRight) }
                }
            }
            Look(model.appearance)
            state.devices?.let { devices ->
                UiCard(title = stringResource(Res.string.devices)) {
                    devices.forEachIndexed { index, device ->
                        if (index > 0) UiDivider()
                        val phone = device.platform == "android" || device.platform == "ios"
                        UiRow(device.name, icon = if (phone) Icons.Phone else Icons.Computer) {
                            if (device.current) {
                                UiBadge(stringResource(Res.string.this_device), tone = Tone.Accent)
                            } else {
                                val label = stringResource(Res.string.sign_out_device, device.name)
                                UiIconButton(Icons.Close, label, { model.signOutDevice(device) }, Modifier.offset(x = 8.dp), enabled = !task.busy)
                            }
                        }
                    }
                }
            }
            UiButton(stringResource(Res.string.sign_out), { show(Open.SignOut) }, Modifier.fillMaxWidth(), ButtonKind.Secondary)
        }
    }

    val close = { open = Open.Nothing }
    when (open) {
        Open.Nothing -> Unit
        Open.Name -> NameDialog(
            stringResource(Res.string.name), stringResource(Res.string.name), stringResource(Res.string.save),
            state.user?.name.orEmpty(), task, close,
        ) { model.rename(it, close) }
        Open.NewWorkspace -> NameDialog(
            stringResource(Res.string.new_workspace), stringResource(Res.string.workspace_name), stringResource(Res.string.create),
            "", task, close,
        ) { model.createWorkspace(it, close) }
        Open.Workspaces -> Workspaces(model, close) { show(Open.NewWorkspace) }
        Open.SignOut -> SignOut(model, task, close)
    }
}

@Composable
internal fun Workspace.kind() = stringResource(if (personal) Res.string.personal else Res.string.shared)

@Composable
internal fun LoadingRow() {
    UiSkeleton(Modifier.padding(16.dp).fillMaxWidth().height(24.dp))
}

@Composable
private fun Look(appearance: Appearance) {
    val theme by appearance.theme.collectAsStateWithLifecycle()
    val language by appearance.language.collectAsStateWithLifecycle()
    UiCard(title = stringResource(Res.string.look)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Setting(stringResource(Res.string.theme)) {
                UiChoice(
                    listOf(
                        ThemeChoice.System to stringResource(Res.string.theme_system),
                        ThemeChoice.Light to stringResource(Res.string.theme_light),
                        ThemeChoice.Dark to stringResource(Res.string.theme_dark),
                    ),
                    theme, appearance::theme, Modifier.fillMaxWidth(),
                )
            }
            Setting(stringResource(Res.string.language)) {
                UiChoice(
                    // Each in its own words, so anyone can find theirs.
                    listOf(null to stringResource(Res.string.language_system), "en" to "English", "id" to "Indonesia"),
                    language, appearance::language, Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun Setting(label: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UiText(label, style = Ui.smallTitle, color = Ui.colors.text2)
        content()
    }
}

@Composable
private fun NameDialog(
    title: String,
    label: String,
    button: String,
    start: String,
    task: TaskState,
    onClose: () -> Unit,
    onDone: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(start) }
    UiDialog(title, onClose, actions = {
        UiButton(stringResource(Shared.string.cancel), onClose, kind = ButtonKind.Secondary)
        UiButton(button, { onDone(name) }, busy = task.busy)
    }) {
        UiField(label, name, { name = it }, kind = FieldKind.Name, error = task.refused?.let { reasonText(it.key) }, onDone = { onDone(name) })
    }
}

@Composable
private fun Workspaces(model: SettingsModel, onClose: () -> Unit, onNew: () -> Unit) {
    val all by model.workspace.all.collectAsStateWithLifecycle()
    val current by model.workspace.current.collectAsStateWithLifecycle()
    UiDialog(stringResource(Res.string.workspace), onClose, actions = {
        UiButton(stringResource(Res.string.new_workspace), onNew, kind = ButtonKind.Secondary, icon = Icons.Plus)
    }) {
        UiCard {
            all.orEmpty().forEachIndexed { index, workspace ->
                if (index > 0) UiDivider()
                val on = workspace.id == current?.id
                UiRow(workspace.name, detail = workspace.kind(), chosen = on, onClick = {
                    model.workspace.choose(workspace.id)
                    onClose()
                }) { if (on) UiIcon(Icons.Check, color = Ui.colors.accentText) }
            }
        }
    }
}

@Composable
private fun SignOut(model: SettingsModel, task: TaskState, onClose: () -> Unit) {
    val status by model.status.collectAsStateWithLifecycle()
    UiDialog(stringResource(Res.string.sign_out_title), onClose, actions = {
        UiButton(stringResource(Shared.string.cancel), onClose, kind = ButtonKind.Secondary)
        UiButton(stringResource(Res.string.sign_out), model::signOut, kind = ButtonKind.Danger, busy = task.busy)
    }) {
        UiText(stringResource(Res.string.sign_out_text), color = Ui.colors.text2)
        if (status.unsent > 0) UiNotice(stringResource(Res.string.sign_out_unsent), tone = Tone.Warn)
        task.refused?.let { UiNotice(reasonText(it.key)) }
    }
}
